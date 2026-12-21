package org.fossify.gallery.helpers

import org.fossify.gallery.models.Medium
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class SlideshowRoundTest {
    private fun item(number: Int, kind: Int = TYPE_IMAGES) = Medium().apply {
        path = "/a/$number"
        type = kind
    }

    @Test
    fun pausedRandomRoundKeepsPositionAndOrderAfterBrowseChanges() {
        val browse = (0..99).map { item(it) }.toMutableList()
        val round = SlideshowRound.create(browse, browse.first().path, false, false, true, false, Random(7))!!
        val order = round.items.map { it.path }
        assertTrue(round.randomOrder)
        assertNotEquals(browse.map { it.path }, order)
        assertEquals(100, order.toSet().size)
        round.position = 19
        round.pause()
        assertFalse(round.playing)
        browse.reverse()
        browse.add(0, item(100))
        round.resume()
        assertTrue(round.playing)
        assertEquals(19, round.position)
        assertEquals(order, round.items.map { it.path })
        assertEquals(order[19], browse[round.browsePosition(browse, 0)].path)
    }

    @Test
    fun filteredPlaybackReturnsToTheSameImageInTheUnfilteredAlbum() {
        val browse = listOf(item(1, TYPE_VIDEOS), item(2), item(3, TYPE_GIFS), item(4))
        val round = SlideshowRound.create(browse, "/a/4", false, false, false, false)!!
        assertEquals(1, round.position)
        assertEquals(3, round.browsePosition(browse, 0))
        round.position = 0
        assertEquals(1, round.browsePosition(browse, 3))
        assertEquals(4, SlideshowRound.create(browse, "/a/2", true, true, false, false)!!.items.size)
    }

    @Test
    fun emptySelectionLeavesBrowserAloneAndReverseShuffleStartsAtLastItem() {
        assertNull(SlideshowRound.create(listOf(item(1, TYPE_GIFS)), "", false, false, true, false))
        val reverse = SlideshowRound.create((1..9).map { item(it) }, "", false, false, true, true)!!
        assertEquals(8, reverse.position)
    }
}
