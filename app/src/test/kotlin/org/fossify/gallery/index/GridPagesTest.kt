package org.fossify.gallery.index

import org.fossify.gallery.helpers.ViewerHandoff
import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailSection
import org.junit.Assert.*
import org.junit.Test

class GridPagesTest {
    private fun source(count: Int, grouped: Boolean = false, valid: () -> Boolean = { true }): OrderedPages {
        val headers = if (grouped) mapOf(0 to GridSection("all", count)) else emptyMap()
        val sequence = GridSequence(LongArray(count) { it + 1L }, headers)
        return OrderedPages(sequence, { label, size -> "$label/$size" }) { ids ->
            if (!valid()) null else ids.map { id -> FileRow(id, "/a", Medium().apply { path = "/a/$id" }) }
        }
    }

    @Test
    fun ratioChangeRetainsTheCurrentPageBeforeTheNewGridIsMeasured() {
        val anchor = 1579
        val grid = GridPages(source(3000))
        val minimum = gridLoadMinimum(initial = false, lastVisible = -1, restorePosition = anchor)
        assertTrue(grid.open(minimum) { false })
        assertEquals("/a/1580", (grid.items[anchor] as Medium).path)
        assertEquals(MEDIA_PAGE_SIZE, gridLoadMinimum(initial = true, lastVisible = -1, restorePosition = -1))
        assertEquals(40 + MEDIA_PAGE_SIZE, gridLoadMinimum(initial = false, lastVisible = 39, restorePosition = anchor))
    }

    @Test
    fun locatingAnAlbumItemWalksPastEvictedPagesAndCountsSectionHeaders() {
        val grid = GridPages(source(500_000, grouped = true))
        val target = MEDIA_PAGE_SIZE * 1000
        assertTrue(grid.open(MEDIA_PAGE_SIZE, "/a/$target") { false })
        assertSame(UnloadedMedium, grid.items[1])
        assertEquals("/a/$target", (grid.items[target] as Medium).path)
        assertEquals(target + MEDIA_PAGE_SIZE + 1, grid.items.size)
        assertTrue(grid.items.count { it is Medium } <= 5 * MEDIA_PAGE_SIZE)
        assertEquals("/a/1", (grid.request(1, 5, 48)!!.invoke()!!.page.items[1] as Medium).path)
    }

    @Test
    fun locatingIsExactAndStopsWhenCancelledOrInvalidated() {
        val missing = GridPages(source(1000))
        assertTrue(missing.open(MEDIA_PAGE_SIZE, "/A/1") { false })
        assertEquals(1000, missing.items.size)
        assertFalse(missing.items.any { it is Medium && it.path == "/A/1" })
        val cancelled = GridPages(source(1000))
        assertFalse(cancelled.open(MEDIA_PAGE_SIZE, "/a/999") { cancelled.items.isNotEmpty() })
        assertEquals(MEDIA_PAGE_SIZE, cancelled.items.size)
        var reads = 0
        val invalidated = GridPages(source(1000) { ++reads < 2 })
        assertFalse(invalidated.open(MEDIA_PAGE_SIZE, "/a/999") { false })
    }

    @Test
    fun halfMillionRowsCanBeRevisitedWithoutKeepingAllMedia() {
        val grid = GridPages(source(500_000))
        assertTrue(grid.open(500_000) { false })
        assertEquals(500_000, grid.items.size)
        assertFalse(grid.complete)
        assertSame(UnloadedMedium, grid.items.first())
        assertEquals("/a/500000", (grid.items.last() as Medium).path)
        for (i in listOf(0, 200_000, 100, 450_000, 499_990)) {
            grid.request(i, i, 48)?.invoke()?.let { grid.publish(it) }
            grid.trim(i, i, { false }) { _, _ -> }
            assertEquals("/a/${i + 1}", (grid.items[i] as Medium).path)
            assertTrue(grid.items.count { it is Medium } <= 5 * MEDIA_PAGE_SIZE)
        }
    }

    @Test
    fun pinnedRowsAndGroupOffsetsSurviveEvictionAndBulkRead() {
        val size = MEDIA_PAGE_SIZE * 9
        val grid = GridPages(source(size, grouped = true))
        assertTrue(grid.open(MEDIA_PAGE_SIZE) { false })
        val pinned = grid.items[1]
        repeat(8) {
            val end = grid.items.lastIndex
            grid.publish(grid.request(end, end, 48)!!.invoke()!!)
            grid.trim(end, end, { 1 in it }) { _, _ -> }
        }
        assertSame(pinned, grid.items[1])
        assertSame(UnloadedMedium, grid.items[400])
        grid.publish(grid.request(400, 403, 48)!!.invoke()!!)
        assertEquals(399, (grid.items[400] as Medium).gridPosition)
        val all = grid.readAll { false }!!.items
        assertEquals(ThumbnailSection("all/$size"), all.first())
        assertEquals((1..size).map { "/a/$it" }, all.filterIsInstance<Medium>().map { it.path })
        assertNull(grid.readAll { true })
    }

    @Test
    fun invalidatedRevisitDoesNotMutateTheGrid() {
        var valid = true
        val grid = GridPages(source(2000) { valid })
        assertTrue(grid.open(1800) { false })
        val read = grid.request(0, 5, 48)!!
        valid = false
        assertNull(read())
        assertSame(UnloadedMedium, grid.items[0])
        assertNull(grid.readAll { false })
    }

    @Test
    fun viewerDoesNotSkipFromOneLoadedPageToADistantPage() {
        val grid = GridPages(source(2000))
        grid.open(2000) { false }
        grid.publish(grid.request(0, 5, 48)!!.invoke()!!)
        val first = ViewerHandoff.prepare(grid.items, "/a/10")
        assertEquals("/a/192", ViewerHandoff.take(first)!!.last().path)
        val last = ViewerHandoff.prepare(grid.items, "/a/1999")
        val tail = ViewerHandoff.take(last)!!
        assertTrue(tail.first().path != "/a/1")
        assertEquals("/a/2000", tail.last().path)
    }

    @Test
    fun dateCheckpointDoesNotAdvanceTheOriginal() {
        val seen = mutableListOf<Int>()
        val source = DatePages("/a", DateOrder.MODIFIED_DESC) {
            seen.add(it.argCount)
            (1..MEDIA_PAGE_SIZE + 1).map { id -> FileRow(id.toLong(), "/a", Medium()) }
        }
        val first = source.fork()
        source.next()
        val next = source.fork()
        first.next()
        next.next()
        source.next()
        assertEquals(listOf(2, 2, 10, 10), seen)
    }
}
