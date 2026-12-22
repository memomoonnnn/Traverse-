package org.fossify.gallery.helpers

import org.fossify.gallery.index.UnloadedMedium
import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem

internal data class ThumbnailKey(
    val signature: String, val width: Int, val height: Int, val crop: Boolean, val corners: Int, val animate: Boolean
)

// Bound work by the viewport, not the number of files or sections in the album.
internal fun thumbnailWindow(
    items: List<ThumbnailItem>, first: Int, last: Int, forward: Boolean, span: Int
): List<Medium> {
    if (first < 0 || first > last || last >= items.size) return emptyList()
    val count = (span * 2).coerceIn(3, 12)
    val result = ArrayList<Medium>(count)
    val step = if (forward) 1 else -1
    var position = if (forward) last + 1 else first - 1
    while (position in items.indices && result.size < count) {
        if (items[position] === UnloadedMedium) break
        (items[position] as? Medium)?.let(result::add)
        position += step
    }
    return result
}
