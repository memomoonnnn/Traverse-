package org.fossify.gallery.helpers

import org.fossify.commons.extensions.normalizeString
import org.fossify.commons.helpers.*
import org.fossify.gallery.models.Directory
import java.util.Locale

// The legacy sortValue column may have been populated under a different sort mode.
internal fun sortDirectories(dirs: MutableList<Directory>, sorting: Int) {
    val locale = Locale.getDefault()
    val numeric = AlphanumericComparator()
    fun compareText(a: String, b: String): Int {
        val left = a.lowercase(locale)
        val right = b.lowercase(locale)
        return if (sorting and SORT_USE_NUMERIC_VALUE != 0) numeric.compare(left, right) else left.compareTo(right)
    }

    fun displayedCount(dir: Directory) = dir.subfoldersMediaCount.takeIf { it > 0 } ?: dir.mediaCnt
    val comparator = Comparator<Directory> { a, b ->
        val order = when {
            sorting and SORT_BY_NAME != 0 -> compareText(a.name.normalizeString(), b.name.normalizeString())
            sorting and SORT_BY_PATH != 0 -> compareText(a.path, b.path)
            sorting and SORT_BY_COUNT != 0 -> displayedCount(a).compareTo(displayedCount(b))
            sorting and SORT_BY_SIZE != 0 -> a.size.compareTo(b.size)
            sorting and SORT_BY_DATE_TAKEN != 0 -> a.taken.compareTo(b.taken)
            else -> a.modified.compareTo(b.modified)
        }
        if (order != 0) order else a.path.compareTo(b.path)
    }
    dirs.sortWith(if (sorting and SORT_DESCENDING == 0) comparator else comparator.reversed())
}
