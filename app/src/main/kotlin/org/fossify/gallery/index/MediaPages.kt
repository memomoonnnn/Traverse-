package org.fossify.gallery.index

import androidx.sqlite.db.SimpleSQLiteQuery
import org.fossify.gallery.models.ThumbnailItem

internal const val MEDIA_PAGE_SIZE = 192

internal data class MediaPage(val items: ArrayList<ThumbnailItem>, val more: Boolean)

// Owned by one grid request. Only one worker advances the cursor at a time.
internal fun interface MediaPages {
    fun next(): MediaPage?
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

// fileKey is the SQLite rowid suffix of the (folder, date_taken) index. Never
// resume this cursor on a different database or after a scan checkpoint changes.
internal class TakenPages(
    private val folder: String,
    private val query: (SimpleSQLiteQuery) -> List<FileRow>?
) : MediaPages {
    private data class Cursor(val taken: Long, val fileKey: Long)
    private var last: Cursor? = null

    override fun next(): MediaPage? {
        val limit = MEDIA_PAGE_SIZE + 1
        val after = last
        val statement = if (after == null) {
            SimpleSQLiteQuery("SELECT * FROM files WHERE folder = ? ORDER BY date_taken, fileKey LIMIT ?", arrayOf(folder, limit))
        } else {
            SimpleSQLiteQuery(
                "SELECT * FROM files WHERE folder = ? AND (date_taken, fileKey) > (?, ?) ORDER BY date_taken, fileKey LIMIT ?",
                arrayOf(folder, after.taken, after.fileKey, limit)
            )
        }
        val rows = query(statement) ?: return null
        val shown = rows.take(MEDIA_PAGE_SIZE)
        last = shown.lastOrNull()?.let { Cursor(it.medium.taken, it.fileKey) }
        return MediaPage(shown.mapTo(ArrayList()) { it.medium }, rows.size > shown.size)
    }
}
