package org.fossify.gallery.helpers

import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem
import org.fossify.gallery.models.ThumbnailSection
import org.junit.Assert.*
import org.junit.Test

class ThumbnailWindowTest {
    private fun photo(i: Int) = Medium().apply { path = "/a/$i.avif"; modified = 300; size = 10 }

    @Test
    fun reversalReplacesTheWholeWindowAndSkipsHeaders() {
        val items = (0..30).mapTo(ArrayList<ThumbnailItem>()) { photo(it) }
        items.add(9, ThumbnailSection("A"))
        items.add(17, ThumbnailSection("B"))
        val forward = thumbnailWindow(items, 10, 16, true, 2)
        val backward = thumbnailWindow(items, 10, 16, false, 2)
        assertEquals((16..19).map { photo(it) }, forward)
        assertEquals((8 downTo 5).map { photo(it) }, backward)
        assertTrue(forward.intersect(backward.toSet()).isEmpty())
    }

    @Test
    fun limitsSpeculationAcrossLayoutAndPageBoundaries() {
        val items = (0..99).map { photo(it) }
        assertTrue(thumbnailWindow(items, -1, -1, true, 8).isEmpty())
        assertTrue(thumbnailWindow(items, 0, 8, false, 8).isEmpty())
        assertTrue(thumbnailWindow(items, 96, 99, true, 8).isEmpty())
        assertEquals(12, thumbnailWindow(items, 0, 19, true, 50).size)
        assertEquals(listOf(photo(99)), thumbnailWindow(items, 80, 98, true, 8))
    }

    @Test
    fun editsAndGeometryInvalidateRequestsButFavoriteChangesDoNot() {
        val medium = photo(1)
        val key = ThumbnailKey(medium.getSignature(), 180, 180, true, 0, false)
        assertEquals(key.signature, medium.copy(isFavorite = true).getSignature())
        assertNotEquals(key.signature, medium.copy(size = 11).getSignature())
        assertNotEquals(key.signature, medium.copy(modified = 301).getSignature())
        assertNotEquals(key.signature, photo(2).getSignature())
        assertNotEquals(key, key.copy(width = 240))
        assertNotEquals(key, key.copy(crop = false))
        assertNotEquals(key, key.copy(corners = 1))
        assertNotEquals(key, key.copy(animate = true))
    }
}
