package org.fossify.gallery.index

import org.fossify.gallery.helpers.*
import org.junit.Assert.*
import org.junit.Test

class StorageStatsTest {
    @Test fun emptyLibraryAndUnavailableSizesAreSafe() {
        val stats = StorageStats()
        stats.add("/a", TYPE_IMAGES, -1)
        stats.add("/b", TYPE_VIDEOS, 0)
        assertEquals(0, stats.total.count)
        assertEquals(0.0, stats.images.share(stats.total), 0.0)
        assertTrue(stats.bySize().isEmpty())
    }

    @Test fun nestedFoldersAndSameNamesRemainSeparateWithStableTies() {
        val stats = StorageStats()
        stats.add("/b/photo", TYPE_GIFS, 5)
        stats.add("/a/photo", TYPE_IMAGES, 5)
        stats.add("/a", TYPE_VIDEOS, 10)
        assertEquals(listOf("/a", "/a/photo", "/b/photo"), stats.bySize().map { it.key })
        assertEquals(listOf(10L, 5L, 5L), stats.bySize().map { it.value.bytes })
        assertEquals(0.5, stats.images.share(stats.total), 0.0)
        assertEquals(2, stats.images.count)
        assertEquals(1, stats.videos.count)
        assertEquals(20L, stats.total.bytes)
    }

    @Test fun largeLibraryTotalsMatchAcrossFoldersAndKinds() {
        val stats = StorageStats()
        repeat(500_000) { i ->
            stats.add("/album${i % 5000}", if (i % 10 == 0) TYPE_VIDEOS else TYPE_RAWS, 10_000_000L)
        }
        assertEquals(5_000_000_000_000L, stats.total.bytes)
        assertEquals(500_000, stats.total.count)
        assertEquals(5_000, stats.bySize().size)
        assertEquals(stats.total.bytes, stats.bySize().sumOf { it.value.bytes })
        assertEquals(stats.total.bytes, stats.images.bytes + stats.videos.bytes)
        assertEquals(50_000, stats.videos.count)
    }
}
