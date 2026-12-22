package org.fossify.gallery.index

import androidx.sqlite.db.SimpleSQLiteQuery
import org.fossify.gallery.models.ThumbnailItem

internal const val MEDIA_PAGE_SIZE = 192

internal data class MediaPage(val items: ArrayList<ThumbnailItem>, val more: Boolean)

// Owned by one grid request. Only one worker advances the cursor at a time.
internal fun interface MediaPages {
    fun next(): MediaPage?
}

internal interface SeekablePages : MediaPages {
    // A checkpoint owns the next cursor, never the previous page of media.
    fun fork(): SeekablePages
}

internal fun MediaPages.readAtLeast(count: Int, cancelled: () -> Boolean): MediaPage? {
    val result = arrayListOf<ThumbnailItem>()
    while (!cancelled()) {
        val page = next() ?: return null
        result.addAll(page.items)
        if (!page.more || result.size >= count) return MediaPage(result, page.more)
        check(page.items.isNotEmpty())
    }
    return null
}

// A stable sort on the previous (date_taken, fileKey) input keeps those ties
// ascending even when the primary field is descending. Seek each disjoint
// range directly, including the tail of a large set of identical timestamps.
internal enum class DateOrder(val first: String, val next: String) {
    TAKEN(
        "SELECT * FROM files INDEXED BY index_files_folder_date_taken WHERE folder = ? ORDER BY date_taken, fileKey LIMIT ?",
        """SELECT * FROM files INDEXED BY index_files_folder_date_taken WHERE folder = ? AND date_taken = ? AND fileKey > ?
            UNION ALL SELECT * FROM files INDEXED BY index_files_folder_date_taken WHERE folder = ? AND date_taken > ?
            ORDER BY date_taken, fileKey LIMIT ?"""
    ),
    TAKEN_DESC(
        "SELECT * FROM files INDEXED BY taken_desc WHERE folder = ? ORDER BY date_taken DESC, fileKey LIMIT ?",
        """SELECT * FROM files INDEXED BY taken_desc WHERE folder = ? AND date_taken = ? AND fileKey > ?
            UNION ALL SELECT * FROM files INDEXED BY taken_desc WHERE folder = ? AND date_taken < ?
            ORDER BY date_taken DESC, fileKey LIMIT ?"""
    ),
    MODIFIED(
        "SELECT * FROM files INDEXED BY modified_asc WHERE folder = ? ORDER BY last_modified, date_taken, fileKey LIMIT ?",
        """SELECT * FROM files INDEXED BY modified_asc WHERE folder = ? AND last_modified = ? AND date_taken = ? AND fileKey > ?
            UNION ALL SELECT * FROM files INDEXED BY modified_asc WHERE folder = ? AND last_modified = ? AND date_taken > ?
            UNION ALL SELECT * FROM files INDEXED BY modified_asc WHERE folder = ? AND last_modified > ?
            ORDER BY last_modified, date_taken, fileKey LIMIT ?"""
    ),
    MODIFIED_DESC(
        "SELECT * FROM files INDEXED BY modified_desc WHERE folder = ? ORDER BY last_modified DESC, date_taken, fileKey LIMIT ?",
        """SELECT * FROM files INDEXED BY modified_desc WHERE folder = ? AND last_modified = ? AND date_taken = ? AND fileKey > ?
            UNION ALL SELECT * FROM files INDEXED BY modified_desc WHERE folder = ? AND last_modified = ? AND date_taken > ?
            UNION ALL SELECT * FROM files INDEXED BY modified_desc WHERE folder = ? AND last_modified < ?
            ORDER BY last_modified DESC, date_taken, fileKey LIMIT ?"""
    )
}

// Never resume this cursor on a different database or after a scan checkpoint changes.
internal class DatePages(
    private val folder: String,
    private val order: DateOrder,
    private val query: (SimpleSQLiteQuery) -> List<FileRow>?
) : SeekablePages {
    private var statement = SimpleSQLiteQuery(order.first, arrayOf<Any>(folder, MEDIA_PAGE_SIZE + 1))

    override fun fork() = DatePages(folder, order, query).also { it.statement = statement }

    override fun next(): MediaPage? {
        val rows = query(statement) ?: return null
        val shown = rows.take(MEDIA_PAGE_SIZE)
        val more = rows.size > shown.size
        if (more) {
            val last = shown.last()
            val modified = last.medium.modified
            val taken = last.medium.taken
            val id = last.fileKey
            val limit = MEDIA_PAGE_SIZE + 1
            val args = when (order) {
                DateOrder.TAKEN, DateOrder.TAKEN_DESC ->
                    arrayOf<Any>(folder, taken, id, folder, taken, limit)
                DateOrder.MODIFIED, DateOrder.MODIFIED_DESC ->
                    arrayOf<Any>(folder, modified, taken, id, folder, modified, taken, folder, modified, limit)
            }
            statement = SimpleSQLiteQuery(order.next, args)
        }
        return MediaPage(shown.mapTo(ArrayList()) { it.medium }, more)
    }
}
