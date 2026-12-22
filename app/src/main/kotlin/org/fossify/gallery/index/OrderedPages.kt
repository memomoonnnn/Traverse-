package org.fossify.gallery.index

import androidx.sqlite.db.SimpleSQLiteQuery
import org.fossify.commons.extensions.normalizeString
import org.fossify.commons.helpers.*
import org.fossify.gallery.helpers.*
import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem
import org.fossify.gallery.models.ThumbnailSection
import java.util.Locale

// Only the fields required by the current sort, group and membership check are read.
// A page plan retains row IDs and section boundaries, never the full projection.
data class OrderRow(
    val fileKey: Long, var textValue: String?, val numberValue: Long,
    val groupText: String?, val groupNumber: Long
)

internal class GridOrder(val sorting: Int, val grouping: Int) {
    private val text = when {
        sorting and SORT_BY_NAME != 0 -> "filename"
        sorting and SORT_BY_PATH != 0 -> "full_path"
        else -> "NULL"
    }
    private val number = when {
        text != "NULL" -> "0"
        sorting and SORT_BY_SIZE != 0 -> "size"
        sorting and SORT_BY_DATE_MODIFIED != 0 -> "last_modified"
        else -> "date_taken"
    }
    private val groupText = when {
        grouping and GROUP_BY_EXTENSION != 0 -> "filename"
        grouping and GROUP_BY_FOLDER != 0 -> "parent_path"
        else -> "NULL"
    }
    private val groupNumber = when {
        grouping and (GROUP_BY_LAST_MODIFIED_DAILY or GROUP_BY_LAST_MODIFIED_MONTHLY) != 0 -> "last_modified"
        grouping and (GROUP_BY_DATE_TAKEN_DAILY or GROUP_BY_DATE_TAKEN_MONTHLY) != 0 -> "date_taken"
        grouping and GROUP_BY_FILE_TYPE != 0 -> "type"
        else -> "0"
    }

    fun query(paths: List<String>, favorites: Boolean): SimpleSQLiteQuery {
        val field = if (favorites) "full_path" else "folder"
        val slots = paths.joinToString(",") { "?" }
        // A stable sort preserves the legacy input sequence when primary keys tie.
        val order = if (favorites) "full_path" else "folder, date_taken, fileKey"
        return SimpleSQLiteQuery(
            "SELECT fileKey, $text AS textValue, $number AS numberValue, $groupText AS groupText, " +
                "$groupNumber AS groupNumber FROM files WHERE $field IN ($slots) ORDER BY $order",
            paths.toTypedArray()
        )
    }

    fun arrange(rows: MutableList<OrderRow>): GridSequence {
        val locale = Locale.getDefault()
        val numeric = AlphanumericComparator()
        val compare = Comparator<OrderRow> { a, b ->
            when {
                text == "NULL" -> a.numberValue.compareTo(b.numberValue)
                sorting and SORT_USE_NUMERIC_VALUE != 0 -> numeric.compare(a.textValue!!, b.textValue!!)
                else -> a.textValue!!.compareTo(b.textValue!!)
            }
        }
        val comparator = if (sorting and SORT_DESCENDING == 0) compare else compare.reversed()
        val groups = HashMap<String, MutableList<OrderRow>>()
        val scratch = Medium()
        rows.forEach { row ->
            row.textValue = row.textValue?.let {
                (if (sorting and SORT_BY_NAME != 0) it.normalizeString() else it).lowercase(locale)
            }
            if (grouping == GROUP_BY_NONE) return@forEach
            val key = with(scratch) {
                name = row.groupText.orEmpty()
                parentPath = name
                taken = row.groupNumber
                modified = row.groupNumber
                type = row.groupNumber.toInt()
                getGroupingKey(grouping)
            }
            groups.getOrPut(key) { arrayListOf() }.add(row)
        }
        if (grouping == GROUP_BY_NONE) {
            rows.sortWith(comparator)
            return GridSequence(LongArray(rows.size) { rows[it].fileKey }, emptyMap())
        }
        val ids = LongArray(rows.size)
        val sections = hashMapOf<Int, GridSection>()
        var position = 0
        for ((key, group) in groups.toSortedMap(groupComparator(grouping))) {
            group.sortWith(comparator)
            sections[position] = GridSection(key, group.size)
            group.forEach { ids[position++] = it.fileKey }
        }
        return GridSequence(ids, sections)
    }
}

internal data class GridSection(val key: String, val count: Int)
internal class GridSequence(val ids: LongArray, val sections: Map<Int, GridSection>)

internal class OrderedPages(
    private val sequence: GridSequence,
    private val title: (String, Int) -> String,
    private val query: (List<Long>) -> List<FileRow>?
) : SeekablePages {
    private var position = 0
    private var groupStart = 0

    override fun fork() = OrderedPages(sequence, title, query).also {
        it.position = position
        it.groupStart = groupStart
    }

    override fun next(): MediaPage? {
        val end = minOf(position + MEDIA_PAGE_SIZE, sequence.ids.size)
        val ids = sequence.ids.asList().subList(position, end)
        val rows = query(ids)?.associateBy { it.fileKey } ?: return null
        val items = arrayListOf<ThumbnailItem>()
        for (id in ids) {
            val medium = rows[id]?.medium ?: return null
            sequence.sections[position]?.let {
                items.add(ThumbnailSection(title(it.key, it.count)))
                groupStart = position
            }
            if (sequence.sections.isNotEmpty()) medium.gridPosition = position - groupStart
            items.add(medium)
            position++
        }
        return MediaPage(items, position < sequence.ids.size)
    }
}
