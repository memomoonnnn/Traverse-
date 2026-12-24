package org.fossify.gallery.index

import org.fossify.gallery.helpers.TYPE_VIDEOS

internal class Usage {
    var count = 0
        private set
    var bytes = 0L
        private set

    fun add(size: Long) {
        count++
        bytes += size
    }

    fun share(total: Usage) = if (total.bytes == 0L) 0.0 else bytes.toDouble() / total.bytes
}

// Each physical index row contributes to exactly one media kind and one leaf folder.
// Never add the virtual favorites album or roll child totals into parent directories.
internal class StorageStats {
    val total = Usage()
    val images = Usage()
    val videos = Usage()
    private val folders = hashMapOf<String, Usage>()

    fun add(folder: String, type: Int, size: Long) {
        if (size <= 0) return
        total.add(size)
        (if (type == TYPE_VIDEOS) videos else images).add(size)
        folders.getOrPut(folder) { Usage() }.add(size)
    }

    fun bySize() = folders.entries.sortedWith(
        compareByDescending<Map.Entry<String, Usage>> { it.value.bytes }.thenBy { it.key }
    )
}
