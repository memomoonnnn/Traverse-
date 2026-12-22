package org.fossify.gallery.index

import org.fossify.gallery.models.Medium
import org.junit.Assert.*
import org.junit.Test

class MediaPagesTest {
    @Test
    fun lookaheadIsNotConsumedAndExactMultipleNeedsNoEmptyRead() {
        val rows = (1..MEDIA_PAGE_SIZE * 2).map {
            FileRow(it.toLong(), "/a", Medium().apply { path = "/a/$it"; taken = 42L })
        }
        var reads = 0
        val pages = DatePages("/a", DateOrder.TAKEN) { query ->
            if (reads++ == 0) {
                assertEquals(2, query.argCount)
                rows.take(MEDIA_PAGE_SIZE + 1)
            } else {
                assertEquals(6, query.argCount)
                rows.drop(MEDIA_PAGE_SIZE)
            }
        }
        val first = pages.next()!!
        assertTrue(first.more)
        assertEquals(1, reads)
        val second = pages.next()!!
        assertFalse(second.more)
        assertEquals(rows.map { it.medium }, first.items + second.items)
    }

    @Test
    fun invalidationAndCancellationDiscardPartialSequences() {
        var count = 0
        val source = MediaPages {
            if (++count == 2) null else MediaPage(arrayListOf(Medium()), true)
        }
        assertNull(source.readAtLeast(3) { false })
        assertEquals(2, count)
        assertNull(source.readAtLeast(1) { true })
        assertEquals(2, count)
    }

    @Test
    fun returningToGridRestoresEnoughPagesAndBulkActionsReachTheEnd() {
        var count = 0
        val pages = MediaPages {
            MediaPage(arrayListOf(Medium(), Medium()), ++count < 5)
        }
        assertEquals(4, pages.readAtLeast(3) { false }!!.items.size)
        assertEquals(2, count)
        assertEquals(6, pages.readAtLeast(Int.MAX_VALUE) { false }!!.items.size)
        assertEquals(5, count)
    }
}
