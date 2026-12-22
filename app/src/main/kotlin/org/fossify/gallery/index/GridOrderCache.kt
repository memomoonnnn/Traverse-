package org.fossify.gallery.index

import java.util.Locale
import java.util.TimeZone

// Membership is an ordered snapshot, since input order breaks ties. Never log this key.
internal data class OrderKey(
    val scope: String, val generation: String, val favorites: Boolean, val paths: List<String>,
    val sorting: Int, val grouping: Int, val locale: Locale = Locale.getDefault(),
    val zone: String = TimeZone.getDefault().id
)

// One sequence per open database. No cursor, view, activity or full media objects.
// File transactions invalidate even when a replacement preserves IDs and timestamps.
internal class GridOrderCache {
    private class Entry(val key: OrderKey, val sequence: GridSequence)
    @Volatile private var entry: Entry? = null
    @Volatile var revision = 0L
        private set

    @Synchronized fun invalidate() {
        entry = null
        revision++
    }

    fun resolve(expected: Long, key: OrderKey, build: () -> GridSequence?): GridSequence? {
        if (expected != revision) return null
        val hit = entry?.takeIf { it.key == key }
        if (hit != null) return hit.sequence.takeIf { expected == revision }
        val sequence = build() ?: return null
        // Bound idle retention for large favorites lists and highly fragmented groups.
        val retain = sequence.ids.size <= 500_000 && sequence.sections.size <= 10_000 &&
            key.paths.size <= 32_000 && key.paths.sumOf { it.length.toLong() } <= 2_000_000L
        synchronized(this) {
            if (expected != revision) return null
            entry = if (retain) Entry(key, sequence) else null
        }
        return sequence
    }
}
