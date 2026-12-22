package org.fossify.gallery.index

import org.fossify.commons.helpers.SORT_BY_SIZE
import org.fossify.gallery.helpers.GROUP_BY_FOLDER
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class GridOrderCacheTest {
    private val key = OrderKey("scope", "v1", true, listOf("/a", "/b"), SORT_BY_SIZE, GROUP_BY_FOLDER, Locale.US, "UTC")
    private val small = GridSequence(longArrayOf(1, 2), emptyMap())

    @Test fun repeatedOpenSkipsProjectionAndGroupingAcrossLibrarySizes() {
        for (count in listOf(10_000, 100_000, 500_000)) {
            val cache = GridOrderCache()
            val input = key.copy(favorites = false)
            val first = cache.resolve(0, input) {
                val rows = MutableList(count) {
                    OrderRow(it.toLong(), null, (it % 37).toLong(), if (it % 2 == 0) "/a" else "/b", 0)
                }
                GridOrder(input.sorting, input.grouping).arrange(rows)
            }!!
            assertEquals(count, first.ids.size)
            assertEquals(GridSection("/b", count / 2), first.sections[count / 2])
            assertSame(first, cache.resolve(0, input.copy(paths = listOf("/a", "/b"))) { error("sorted twice") })
        }
    }

    @Test fun scopeMembershipAndPresentationMustMatchExactly() {
        val cache = GridOrderCache()
        cache.resolve(0, key) { small }
        for (different in listOf(key.copy(scope = "restricted"), key.copy(generation = "v2"),
            key.copy(favorites = false), key.copy(paths = key.paths.reversed()), key.copy(paths = listOf("/b", "/c")),
            key.copy(sorting = 0), key.copy(grouping = 0), key.copy(zone = "Asia/Shanghai"), key.copy(locale = Locale.CHINA))) {
            assertNull(cache.resolve(0, different) { null })
        }
        assertSame(small, cache.resolve(0, key) { null })
    }

    @Test fun writingDuringSortDiscardsTheResultAndOldRequests() {
        val cache = GridOrderCache()
        assertNull(cache.resolve(0, key) { cache.invalidate(); small })
        assertNull(cache.resolve(0, key) { error("stale request") })
        assertNull(cache.resolve(1, key) { null })
        cache.resolve(1, key) { small }
        cache.invalidate()
        assertNull(cache.resolve(2, key) { null })
    }

    @Test fun onlyOneEntryIsRetainedAndOversizePlansBypassRetention() {
        val cache = GridOrderCache()
        cache.resolve(0, key) { small }
        val other = key.copy(favorites = false)
        cache.resolve(0, other) { small }
        assertNull(cache.resolve(0, key) { null })
        val large = GridSequence(LongArray(500_001), emptyMap())
        assertSame(large, cache.resolve(0, key) { large })
        assertNull(cache.resolve(0, key) { null })
        val many = key.copy(paths = List(32_001) { "/$it" })
        assertSame(small, cache.resolve(0, many) { small })
        assertNull(cache.resolve(0, many) { null })
    }
}
