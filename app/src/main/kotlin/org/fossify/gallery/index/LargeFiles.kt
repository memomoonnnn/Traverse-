package org.fossify.gallery.index

import org.fossify.gallery.helpers.TYPE_VIDEOS

internal enum class MediaKind { ALL, IMAGES, VIDEOS }

internal data class LargeFilter(val mib: Int = 50, val kind: MediaKind = MediaKind.ALL) {
    init { require(mib > 0) }
    val minimum = mib * 1024L * 1024L

    fun accepts(row: StorageRow) = row.size >= minimum && when (kind) {
        MediaKind.ALL -> true
        MediaKind.IMAGES -> row.type != TYPE_VIDEOS
        MediaKind.VIDEOS -> row.type == TYPE_VIDEOS
    }
}

internal fun largeRequests(files: List<CleanupItem>, selected: Set<String>) =
    files.filter { !it.favorite && it.path in selected }.map { TrashRequest(it) }
