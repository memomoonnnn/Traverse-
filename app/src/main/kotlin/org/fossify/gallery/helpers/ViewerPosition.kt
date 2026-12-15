package org.fossify.gallery.helpers

import org.fossify.gallery.models.Medium

// If the selected file was removed, keep its successor or the last remaining item.
internal fun viewerPosition(
    media: List<Medium>,
    path: String,
    previousPosition: Int,
    portraitNames: Set<String>? = null
): Int {
    if (media.isEmpty()) return -1
    if (media.getOrNull(previousPosition)?.path == path) return previousPosition
    val position = if (portraitNames != null) {
        media.indexOfFirst { it.name in portraitNames }
    } else {
        media.indexOfFirst { it.path == path }.takeIf { it >= 0 }
            ?: media.indexOfFirst { it.path.equals(path, ignoreCase = true) }
    }
    return if (position >= 0) position else previousPosition.coerceIn(media.indices)
}
