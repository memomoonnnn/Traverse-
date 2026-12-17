package org.fossify.gallery.index

import org.fossify.gallery.models.Medium
import java.io.File

internal data class FavoriteLookup(val items: ArrayList<Medium>, val remaining: Set<String>) {
    // Publish a separate snapshot: grouping updates gridPosition and the UI can edit rows.
    // If nothing was indexed yet, show the first readable batch before checking the rest.
    fun fill(
        cancelled: () -> Boolean,
        preview: ((ArrayList<Medium>) -> Unit)?,
        read: (Set<String>, Int) -> List<Medium>
    ) {
        if (remaining.isEmpty() || cancelled()) return
        var published = preview == null
        var offset = 0
        val batchSize = if (items.isEmpty() && !published) 96 else remaining.size
        for (batch in remaining.asSequence().chunked(batchSize)) {
            if (cancelled()) return
            if (!published && items.isNotEmpty()) {
                preview?.invoke(items.mapTo(ArrayList()) { it.copy() })
                published = true
            }
            if (cancelled()) return
            items.addAll(read(batch.toCollection(linkedSetOf()), offset))
            offset += batch.size
        }
    }
}

internal fun resolveFavorites(
    paths: Set<String>,
    cancelled: () -> Boolean,
    visible: (File) -> Boolean,
    reusable: (String) -> Boolean,
    lookup: (List<String>) -> List<FileRow>
): FavoriteLookup {
    val items = ArrayList<Medium>(paths.size)
    val remaining = linkedSetOf<String>()
    val parents = HashMap<String, Boolean>()
    // Membership comes exclusively from gallery.db, even when the indexed flag is stale.
    for (batch in paths.asSequence().chunked(500)) {
        if (cancelled()) break
        val rows = lookup(batch).associateBy { it.medium.path }
        for (path in batch) {
            if (cancelled()) break
            val file = File(path)
            if (!visible(file)) continue
            val row = rows[path]
            if (row == null || row.folder != file.parent || !parents.getOrPut(row.folder) { reusable(row.folder) }) {
                remaining.add(path)
            } else {
                items.add(row.medium.apply { isFavorite = true })
            }
        }
    }
    return FavoriteLookup(items, remaining)
}
