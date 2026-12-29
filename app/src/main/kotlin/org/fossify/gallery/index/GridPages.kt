package org.fossify.gallery.index

import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem

// The grid and its adapter keep their absolute positions and section headers.
// Evicted media share one marker. Selection keys remain valid across page swaps.
internal object UnloadedMedium : ThumbnailItem()

// 网格比例变化会重新创建适配器。首次布局前没有可见行，仍须加载到原位置。
internal fun gridLoadMinimum(initial: Boolean, lastVisible: Int, restorePosition: Int): Int {
    val end = if (lastVisible >= 0) lastVisible else restorePosition
    return if (initial || end < 0) MEDIA_PAGE_SIZE else end + 1 + MEDIA_PAGE_SIZE
}

internal class GridPages(private val source: SeekablePages) {
    private class Slot(val start: Int, val size: Int, val cursor: SeekablePages)
    private val slots = ArrayList<Slot>()
    private val resident = mutableSetOf<Int>()
    val items = ArrayList<ThumbnailItem>()
    private var more = true
    val complete get() = !more && resident.size == slots.size

    private fun append(cursor: SeekablePages, page: MediaPage) {
        check(!page.more || page.items.isNotEmpty())
        resident.add(slots.size)
        slots.add(Slot(items.size, page.items.size, cursor))
        items.addAll(page.items)
        more = page.more
    }

    // Returning from the viewer may require walking many cursors. Trim as we go.
    fun open(minimum: Int, target: String? = null, cancelled: () -> Boolean): Boolean {
        // Inspect only the new page. Older pages may already contain eviction markers.
        var seeking = target != null
        var required = minimum
        while (more && (seeking || items.size < required)) {
            if (cancelled()) return false
            val checkpoint = source.fork()
            val page = source.next() ?: return false
            if (seeking && page.items.any { it is Medium && it.path == target }) {
                seeking = false
                // Leave room to center even the last item of a page.
                required = items.size + page.items.size + MEDIA_PAGE_SIZE
            }
            append(checkpoint, page)
            trim(items.lastIndex, items.lastIndex, { false }) { _, _ -> }
        }
        return true
    }

    private fun pageAt(position: Int): Int {
        val index = slots.binarySearchBy(position) { it.start }
        return if (index >= 0) index else (-index - 2).coerceAtLeast(0)
    }

    // Return a worker operation. It may advance the tail or reread an old cursor,
    // but changes to published lists are always applied on the UI thread.
    fun request(first: Int, last: Int, margin: Int): (() -> Update?)? {
        if (first < 0 || last < first || items.isEmpty()) return null
        val low = pageAt(first)
        val high = pageAt(last)
        val missing = (low..high).firstOrNull { it !in resident }
            ?: (low - 1).takeIf { it >= 0 && it !in resident && first - slots[low].start <= margin }
            ?: (high + 1).takeIf { it < slots.size && it !in resident && slots[it].start - last <= margin }
        if (missing != null) {
            val slot = slots[missing]
            return {
                slot.cursor.fork().next()?.takeIf { it.items.size == slot.size }?.let {
                    Update(missing, slot.cursor, it)
                }
            }
        }
        if (!more || items.size - last > margin) return null
        val checkpoint = source.fork()
        return { source.next()?.let { Update(null, checkpoint, it) } }
    }

    class Update(val index: Int?, val cursor: SeekablePages, val page: MediaPage)

    fun publish(update: Update): Int {
        val index = update.index
        if (index == null) {
            val start = items.size
            append(update.cursor, update.page)
            return start
        }
        val start = slots[index].start
        update.page.items.forEachIndexed { i, item -> items[start + i] = item }
        resident.add(index)
        return start
    }

    // Keep two whole pages on either side. Never evict a page containing a selection.
    fun trim(first: Int, last: Int, pinned: (IntRange) -> Boolean, changed: (Int, Int) -> Unit) {
        if (first < 0 || last < first || resident.size <= 5) return
        val keep = pageAt(first) - 2..pageAt(last) + 2
        val iter = resident.iterator()
        while (iter.hasNext()) {
            val index = iter.next()
            if (index in keep) continue
            val slot = slots[index]
            val range = slot.start until slot.start + slot.size
            if (pinned(range)) continue
            for (i in range) if (items[i] is Medium) items[i] = UnloadedMedium
            iter.remove()
            changed(slot.start, slot.size)
        }
    }

    fun readAll(cancelled: () -> Boolean): MediaPage? =
        slots.first().cursor.fork().readAtLeast(Int.MAX_VALUE, cancelled)
}
