package org.fossify.gallery.helpers

import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem
import org.fossify.gallery.models.ThumbnailSection
import org.junit.Assert.*
import org.junit.Test

class GridSelectionKeysTest {
    @Test
    fun collidingPathsOnDifferentPagesCanBeSelectedSeparately() {
        val a = Medium().apply { path = "/a/Aa.jpg" }
        val b = Medium().apply { path = "/a/BB.jpg" }
        assertEquals(a.path.hashCode(), b.path.hashCode())
        val items = arrayListOf<ThumbnailItem>(ThumbnailSection("today"), a)
        val keys = GridSelectionKeys()
        assertNull(keys.key(items, 0))
        val first = keys.key(items, 1)!!
        items.add(b)
        val second = keys.key(items, 2)!!
        assertNotEquals(first, second)
        assertSame(a, items[keys.position(items, first)])
        assertSame(b, items[keys.position(items, second)])
        keys.retire(items.size)
        items.reverse()
        assertEquals(-1, keys.position(items, first))
        assertEquals(-1, keys.position(items, second))
        assertNotEquals(first, keys.key(items, 1))
    }
}
