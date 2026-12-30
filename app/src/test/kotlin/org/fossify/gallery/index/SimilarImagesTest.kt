package org.fossify.gallery.index

import org.junit.Assert.*
import org.junit.Test

class SimilarImagesTest {
    private val options = SimilarOptions(setOf("/a", "/b"), AlbumComparison.BETWEEN, Detail.STANDARD, Similarity.NORMAL)
    private fun image(path: String, id: Long, color: Int = 32, aspect: Double = 1.0): SignedImage {
        val stamp = FileStamp(id, 1, 1, 1, id)
        return SignedImage(CleanupItem(path, stamp, 1, false),
            ImageSignature.from(aspect, IntArray(4096) { -0x1000000 or (color * 0x10101) }))
    }

    @Test fun neverDefaultsToWholeLibrary() {
        assertThrows(IllegalArgumentException::class.java) { options.copy(albums = emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { options.copy(albums = setOf("/a")) }
        val finder = SimilarFinder(options, {}) { _, _ -> 99 }
        finder.album("/c", sequence { error("unselected album") })
        finder.album("/a", sequenceOf(image("/a/1", 1), image("/a/2", 2), image("/a/sub/3", 3)))
        finder.album("/b", sequenceOf(image("/b/1", 4, 31)))
        assertEquals(2, finder.results().size)
        assertTrue(finder.results().all { it.first.album != it.second.album })
    }

    @Test fun comparisonModesAndThresholds() {
        fun count(mode: AlbumComparison, threshold: Similarity): Int {
            val finder = SimilarFinder(options.copy(comparison = mode, similarity = threshold), {}) { _, _ -> 95 }
            finder.album("/a", sequenceOf(image("/a/1", 1), image("/a/2", 2)))
            finder.album("/b", sequenceOf(image("/b/1", 3), image("/b/2", 4)))
            return finder.results().size
        }
        assertEquals(2, count(AlbumComparison.WITHIN, Similarity.NORMAL))
        assertEquals(4, count(AlbumComparison.BETWEEN, Similarity.NORMAL))
        assertEquals(6, count(AlbumComparison.BOTH, Similarity.NORMAL))
        assertEquals(0, count(AlbumComparison.BOTH, Similarity.STRICT))
    }

    @Test fun filtersAspectColorAndHardLinksBeforeDetailDecode() {
        val finder = SimilarFinder(options, {}) { _, _ -> error("unexpected decode") }
        finder.album("/a", sequenceOf(image("/a/1", 1)))
        finder.album("/b", sequenceOf(image("/b/1", 1), image("/b/2", 2, 200), image("/b/3", 3, aspect = 1.3)))
        assertTrue(finder.results().isEmpty())
    }

    @Test fun localDifferenceSurvivesFineVerification() {
        fun score(detail: Detail): Int {
            val side = detail.side
            val base = IntArray(side * side) { -1 }
            val changed = base.copyOf()
            for (y in 0 until side / 64) for (x in 0 until side / 64) changed[y * side + x] = -0x1000000
            assertEquals(100, similarityScore(base, base, detail))
            assertTrue(similarityScore(base, IntArray(base.size) { -0x40405 }, detail) >= 95)
            return similarityScore(base, changed, detail)
        }
        assertTrue(score(Detail.QUICK) >= 95)
        assertTrue(score(Detail.STANDARD) < 95)
        assertTrue(score(Detail.FINE) < 90)
    }

    @Test fun boundedDenseResults() {
        val finder = SimilarFinder(options, {}) { _, _ -> 100 }
        finder.album("/a", (1L..50L).asSequence().map { image("/a/$it", it) })
        finder.album("/b", (51L..100L).asSequence().map { image("/b/$it", it) })
        assertEquals(2000, finder.results().size)
        assertTrue(finder.limited)
    }

    @Test fun overlappingPairsStayIndependentAndSelectionsCannotRemoveBothSides() {
        val a = image("/a/a", 1).item
        val b = image("/b/b", 2).item
        val c = image("/a/c", 3).item
        val pairs = listOf(SimilarPair(a, b, 97), SimilarPair(b, c, 96))
        assertEquals(1, similarRequests(pairs, setOf(b.path)).size)
        assertTrue(similarRequests(pairs, setOf(a.path, b.path)).isEmpty())
        assertEquals(2, similarRequests(pairs, setOf(a.path, c.path)).size)
        val report = CleanupReport(similar = pairs, limited = true)
        val remaining = report.withoutMoved(setOf(a.path))
        assertEquals(0, remaining.skipped)
        assertEquals(pairs.last(), remaining.similar.single())
        assertTrue(report.withoutMoved(setOf(b.path)).similar.isEmpty())
        val live = report.refreshed(setOf(b.path)) { it != c }
        assertTrue(live.limited)
        assertEquals(1, live.similar.size)
        assertTrue(similarRequests(live.similar, setOf(b.path)).isEmpty())
    }
}
