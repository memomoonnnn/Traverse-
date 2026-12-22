package org.fossify.gallery.index

import org.fossify.commons.helpers.*
import org.fossify.gallery.helpers.*
import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailSection
import org.junit.Assert.*
import org.junit.Test

class OrderedPagesTest {
    private fun row(id: Long, text: String? = null, number: Long = 0, group: String? = null, time: Long = 0) =
        OrderRow(id, text, number, group, time)

    @Test
    fun numericNameAndPathOrderAreIndependentOfGroupDirection() {
        for (by in listOf(SORT_BY_NAME, SORT_BY_PATH)) {
            val order = GridOrder(by or SORT_USE_NUMERIC_VALUE, GROUP_BY_FOLDER or GROUP_DESCENDING)
            val rows = listOf(row(1, "a2", group = "/a"), row(2, "A20", group = "/b"), row(3, "a3", group = "/b"))
            val result = order.arrange(rows.toMutableList())
            assertArrayEquals(longArrayOf(3, 2, 1), result.ids)
            assertEquals(GridSection("/b", 2), result.sections[0])
            assertEquals(GridSection("/a", 1), result.sections[2])
        }
    }

    @Test
    fun equalValuesStayInSourceOrderForBothDirections() {
        for (by in listOf(SORT_BY_DATE_MODIFIED, SORT_BY_DATE_TAKEN, SORT_BY_SIZE)) {
            val rows = listOf(row(7, number = 8), row(1, number = 2), row(3, number = 8))
            assertArrayEquals(longArrayOf(1, 7, 3), GridOrder(by, GROUP_BY_NONE).arrange(rows.toMutableList()).ids)
            val descending = GridOrder(by or SORT_DESCENDING, GROUP_BY_NONE).arrange(rows.toMutableList())
            assertArrayEquals(longArrayOf(7, 3, 1), descending.ids)
            assertTrue(descending.sections.isEmpty())
        }
    }

    @Test
    fun dailyAndMonthlyGroupingUseLocalCalendarBoundaries() {
        for (group in listOf(GROUP_BY_LAST_MODIFIED_DAILY, GROUP_BY_LAST_MODIFIED_MONTHLY,
                GROUP_BY_DATE_TAKEN_DAILY, GROUP_BY_DATE_TAKEN_MONTHLY)) {
            val rows = listOf(row(1, time = 1700000000000), row(2, time = 1000000000000))
            assertArrayEquals(longArrayOf(2, 1), GridOrder(SORT_BY_SIZE, group).arrange(rows.toMutableList()).ids)
            assertArrayEquals(longArrayOf(1, 2), GridOrder(SORT_BY_SIZE, group or GROUP_DESCENDING).arrange(rows.toMutableList()).ids)
        }
    }

    @Test
    fun sectionsSpanPagesWithoutSplittingCountsOrResettingGridPositions() {
        val size = MEDIA_PAGE_SIZE + 5
        val rows = (1..size).map { row(it.toLong(), number = it.toLong(), group = if (it == 1) "a.png" else "b.JPG") }
        val order = GridOrder(SORT_BY_SIZE or SORT_DESCENDING, GROUP_BY_EXTENSION or GROUP_SHOW_FILE_COUNT)
        val pages = OrderedPages(order.arrange(rows.toMutableList()), { key, count -> "$key/$count" }) { ids ->
            ids.reversed().map { FileRow(it, "/a", Medium().apply { path = "/a/$it" }) }
        }
        val first = pages.next()!!
        val second = pages.next()!!
        assertTrue(first.more)
        assertFalse(second.more)
        assertEquals(ThumbnailSection("jpg/${size - 1}"), first.items.first())
        assertEquals(MEDIA_PAGE_SIZE, (second.items.first() as Medium).gridPosition)
        assertEquals(ThumbnailSection("png/1"), second.items[second.items.lastIndex - 1])
        assertEquals(0, (second.items.last() as Medium).gridPosition)
        val all = first.items + second.items
        assertEquals(2, all.count { it is ThumbnailSection })
        assertEquals((size downTo 1).map { "/a/$it" }, all.filterIsInstance<Medium>().map { it.path })
    }

    @Test
    fun disappearedKeyInvalidatesThePageAndPathsAreAlwaysBound() {
        val order = GridOrder(SORT_BY_SIZE, GROUP_BY_NONE)
        val query = order.query(listOf("/a'b", "/b"), true)
        assertFalse(query.sql.contains("/a'b"))
        assertEquals(2, query.argCount)
        val pages = OrderedPages(order.arrange(mutableListOf(row(1))), { key, _ -> key }) { emptyList() }
        assertNull(pages.next())
    }
}
