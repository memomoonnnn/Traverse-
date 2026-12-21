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

// IDs can be reassigned after an index reset. Resolve the exact path first, then
// surviving neighbours in the old sequence, even if the new list was reordered.
internal fun refreshedPosition(
    previous: List<Medium>, current: Int, updated: List<Medium>, movedTo: String? = null
): Int {
    if (updated.isEmpty()) return -1
    val old = previous.getOrNull(current) ?: return current.coerceIn(updated.indices)
    val path = movedTo ?: old.path
    if (updated.getOrNull(current)?.path == path) return current
    val match = updated.indexOfFirst { it.path == path }
    if (match >= 0) return match
    val positions = HashMap<String, Int>(updated.size)
    updated.forEachIndexed { index, medium -> positions[medium.path] = index }
    for (index in current + 1..previous.lastIndex) positions[previous[index].path]?.let { return it }
    for (index in current - 1 downTo 0) positions[previous[index].path]?.let { return it }
    return current.coerceIn(updated.indices)
}
