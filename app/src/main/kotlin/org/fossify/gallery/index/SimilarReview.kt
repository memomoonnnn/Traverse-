package org.fossify.gallery.index

private val modifiedOrder = compareBy<CleanupItem> { it.stamp.modified }.thenBy { it.path }
private val nameOrder = compareBy<CleanupItem, String>(String.CASE_INSENSITIVE_ORDER) { it.path.substringAfterLast('/') }
    .thenBy { it.path }

// The same comparison drives both the displayed first file and the corresponding keep preset.
internal enum class SimilarOrder(val files: Comparator<CleanupItem>? = null) {
    SCORE_DESC, SCORE_ASC, OLDEST(modifiedOrder), NEWEST(modifiedOrder.reversed()),
    NAME_ASC(nameOrder), NAME_DESC(nameOrder.reversed())
}

internal class SimilarReview(
    private val pairs: List<SimilarPair>,
    val scores: Set<Int> = emptySet(),
    val order: SimilarOrder = SimilarOrder.SCORE_DESC
) {
    val counts = pairs.groupingBy { it.score }.eachCount().toSortedMap(reverseOrder())

    // Empty means all. An explicit score that disappears after a move must not expand to all.
    private val matching = if (scores.isEmpty()) pairs else pairs.filter { it.score in scores }

    val visible: List<SimilarPair> by lazy {
        val comparator = order.files
        if (comparator == null) {
            if (order == SimilarOrder.SCORE_DESC) matching.sortedByDescending { it.score } else matching.sortedBy { it.score }
        } else {
            matching.map { pair ->
                if (comparator.compare(pair.first, pair.second) <= 0) pair
                else SimilarPair(pair.second, pair.first, pair.score)
            }.sortedWith(compareBy(comparator, SimilarPair::first).thenBy(comparator, SimilarPair::second))
        }
    }

    val albums: List<String> by lazy {
        matching.asSequence().filter { it.first.album != it.second.album }
            .flatMap { sequenceOf(it.first.album, it.second.album) }.distinct().sorted().toList()
    }

    fun keepBy(comparator: Comparator<CleanupItem>) = select { a, b ->
        when {
            a.favorite -> a
            b.favorite -> b
            comparator.compare(a, b) <= 0 -> a
            else -> b
        }
    }

    fun keepAlbum(folder: String) = select { a, b ->
        when {
            a.album == folder && b.album != folder -> a
            b.album == folder && a.album != folder -> b
            else -> null
        }
    }

    private fun select(keeper: (CleanupItem, CleanupItem) -> CleanupItem?): Map<String, Long> {
        val candidates = linkedMapOf<String, Long>()
        val retained = hashSetOf<String>()
        for ((a, b) in matching) {
            val keep = keeper(a, b) ?: continue
            retained.add(keep.path)
            val other = if (keep.path == a.path) b else a
            if (!other.favorite) candidates[other.path] = other.stamp.size
        }
        // A-B and B-C do not establish A-C. Keep a file if any visible pair needs it.
        candidates.keys.removeAll(retained)
        // A hidden pair may connect two candidates. Do not resolve it by scan order.
        val conflicts = hashSetOf<String>()
        for ((a, b) in pairs) {
            if (a.path in candidates && b.path in candidates) {
                conflicts.add(a.path)
                conflicts.add(b.path)
            }
        }
        candidates.keys.removeAll(conflicts)
        return candidates
    }
}
