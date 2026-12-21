package org.fossify.gallery.helpers

import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem

// Commons requires Int keys. Positions are stable while appending pages, but a
// replacement or removal must retire the entire range before positions are reused.
internal class GridSelectionKeys {
    private var base = 0

    fun key(items: List<ThumbnailItem>, position: Int): Int? =
        if (items.getOrNull(position) is Medium) base + position else null

    fun position(items: List<ThumbnailItem>, key: Int): Int {
        val position = key - base
        return if (items.getOrNull(position) is Medium) position else -1
    }

    fun retire(size: Int) {
        base += size
    }
}
