package org.fossify.gallery.index

import org.junit.Assert.*
import org.junit.Test

class SimilarReviewTest {
    private fun file(path: String, time: Long, favorite: Boolean = false) =
        CleanupItem(path, FileStamp(123, time, 1, 1, time), 1, favorite)
    private val a = file("/A/Z.jpg", 1)
    private val b = file("/B/a.jpg", 4)
    private val c = file("/A/c.jpg", 3)
    private val d = file("/B/b.jpg", 2)
    private val high = SimilarPair(a, b, 100)
    private val low = SimilarPair(c, d, 96)
    private val pairs = listOf(low, high)

    @Test fun filterByObservedScoresAndNeverWidenAnEmptyFilter() {
        val all = SimilarReview(pairs)
        assertEquals(listOf(100, 96), all.counts.keys.toList())
        assertEquals(listOf(high, low), all.visible)
        assertEquals(listOf(low, high), SimilarReview(pairs, order = SimilarOrder.SCORE_ASC).visible)
        assertEquals(listOf(high), SimilarReview(pairs, setOf(100)).visible)
        assertEquals(all.visible, SimilarReview(pairs, setOf(100, 96)).visible)
        val empty = SimilarReview(listOf(low), setOf(100))
        assertTrue(empty.visible.isEmpty())
        assertTrue(empty.keepAlbum("/A").isEmpty())
    }

    @Test fun fileOrderSortsPairsAndMatchesPresetInBothDirections() {
        for ((order, expected) in listOf(
            SimilarOrder.OLDEST to listOf(a, d), SimilarOrder.NEWEST to listOf(b, c),
            SimilarOrder.NAME_ASC to listOf(b, d), SimilarOrder.NAME_DESC to listOf(a, c)
        )) {
            val review = SimilarReview(pairs, order = order)
            assertEquals(expected, review.visible.map { it.first })
            assertEquals(review.visible.map { it.second.path }.toSet(), review.keepBy(order.files!!).keys)
        }
    }

    @Test fun tiesUsePathsAndFavoritesAreNeverSelected() {
        val same = file("/Z/Z.jpg", 1)
        val both = listOf(SimilarPair(same, a, 100))
        for (order in listOf(SimilarOrder.OLDEST, SimilarOrder.NAME_ASC)) {
            assertEquals(setOf(same.path), SimilarReview(both).keepBy(order.files!!).keys)
        }
        val favorite = high.copy(second = b.copy(favorite = true))
        assertEquals(setOf(a.path), SimilarReview(listOf(favorite)).keepBy(modified()).keys)
        assertTrue(SimilarReview(listOf(favorite)).keepAlbum(a.album).isEmpty())
        assertTrue(SimilarReview(listOf(favorite.copy(first = a.copy(favorite = true)))).keepBy(modified()).isEmpty())
    }

    @Test fun albumPresetUsesOnlyVisibleCrossAlbumPairsAndDeduplicatesTargets() {
        val review = SimilarReview(pairs + SimilarPair(c, b, 100) + SimilarPair(c, a, 100), setOf(100))
        assertEquals(listOf("/A", "/B"), review.albums)
        assertEquals(mapOf(b.path to 123L), review.keepAlbum("/A"))
        assertTrue(review.keepAlbum("/B").isEmpty())
        assertTrue(review.keepAlbum("/unknown").isEmpty())
    }

    private fun modified() = requireNotNull(SimilarOrder.OLDEST.files)

    @Test fun overlappingKeepersWinRegardlessOfInputOrder() {
        val chain = listOf(SimilarPair(a, c, 100), SimilarPair(c, b, 100))
        for (rows in listOf(chain, chain.reversed())) {
            assertEquals(mapOf(b.path to 123L), SimilarReview(rows).keepBy(modified()))
        }
    }

    @Test fun hiddenPairPreventsConflictingDeletionAndCannotReplaceTheVisibleKeeper() {
        val conflict = SimilarPair(b, d, 95)
        val all = listOf(high, low.copy(score = 100), conflict)
        assertTrue(SimilarReview(all, setOf(100)).keepAlbum("/A").isEmpty())
        assertTrue(similarRequests(all, setOf(b.path, d.path), setOf(100)).isEmpty())
        assertEquals(a, similarRequests(all, setOf(b.path)).single().reference)
        assertEquals(d, similarRequests(all, setOf(b.path), setOf(95)).single().reference)
        assertTrue(similarRequests(listOf(conflict), setOf(b.path), setOf(100)).isEmpty())
    }
}
