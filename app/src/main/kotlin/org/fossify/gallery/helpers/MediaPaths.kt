package org.fossify.gallery.helpers

import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem

internal fun List<ThumbnailItem>.mediaPaths(): Set<String> =
    mapNotNullTo(HashSet()) { (it as? Medium)?.path }

// Absence from a filtered result alone is not evidence of deletion.
internal fun missingMediaPaths(cached: Sequence<String>, current: Set<String>, exists: (String) -> Boolean): List<String> =
    cached.filterNot { it in current || exists(it) }.toList()
