package org.fossify.gallery.index

import android.content.Context

internal val Context.duplicatePrefs get() = getSharedPreferences("duplicate_review", Context.MODE_PRIVATE)
internal var Context.protectedAlbums: Set<String>
    get() = duplicatePrefs.getStringSet("protected_albums", null).orEmpty()
    set(value) { duplicatePrefs.edit().putStringSet("protected_albums", value.toSet()).apply() }

internal val CleanupItem.album get() = path.substringBeforeLast('/', "").ifEmpty { "/" }

// Internal and cross-album membership must be recomputed after exclusions, even for old results.
internal fun List<DuplicateGroup>.excluding(protected: Set<String>): List<DuplicateGroup> {
    if (protected.isEmpty()) return this
    return mapNotNull { group ->
        val files = group.files.filterNot { it.album in protected }
        if (files.size > 1) group.copy(files = files) else null
    }
}

internal fun TrashRequest.protectedBy(albums: Set<String>) =
    reference?.let { item.album in albums || it.album in albums } == true
