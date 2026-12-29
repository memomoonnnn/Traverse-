package org.fossify.gallery.helpers

import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem

// Compare the complete parent, including case. Sibling prefixes and nested albums are independent.
internal fun String.isDirectChildOf(album: String): Boolean =
    startsWith(album) && lastIndexOf('/') == album.length && length > album.length + 1

// Both index and filesystem reads have reconciled isFavorite with gallery.db before grouping.
internal fun ArrayList<Medium>.retainAlbumFavorites(album: String) {
    removeAll { !it.isFavorite || !it.path.isDirectChildOf(album) }
}

// A favorite can disappear while the viewer is open. Keep the surviving shuffle intact.
internal fun ArrayList<Medium>.preserveAlbumOrder(previous: List<ThumbnailItem>) {
    val positions = HashMap<String, Int>()
    previous.forEachIndexed { index, item -> if (item is Medium) positions[item.path] = index }
    sortBy { positions[it.path] ?: Int.MAX_VALUE }
}
