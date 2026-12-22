package org.fossify.gallery.helpers

import org.fossify.gallery.index.UnloadedMedium
import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem
import java.util.UUID

// Never put a large album into Binder extras. One pending launch owns a private
// snapshot. A lost ticket (including process death) falls back to a fresh query.
internal object ViewerHandoff {
    const val EXTRA = "viewer_handoff"
    private var ticket: String? = null
    private var pending: ArrayList<Medium>? = null

    @Synchronized
    fun prepare(items: List<ThumbnailItem>, path: String? = null): String {
        // Do not join unrelated islands across an evicted page while the viewer loads.
        val current = if (path == null) -1 else items.indexOfFirst { it is Medium && it.path == path }
        var start = if (current < 0) 0 else current
        var end = start
        while (start > 0 && items[start - 1] !== UnloadedMedium) start--
        while (end < items.size && items[end] !== UnloadedMedium) end++
        pending = items.subList(start, end).mapNotNullTo(ArrayList()) { (it as? Medium)?.copy() }
        return UUID.randomUUID().toString().also { ticket = it }
    }

    @Synchronized
    fun take(id: String?): ArrayList<Medium>? {
        if (id == null || id != ticket) return null
        ticket = null
        return pending.also { pending = null }
    }
}
