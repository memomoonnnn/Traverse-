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
        val exit = round.exitToBrowse(browse, 0, tapped = false)
        assertNull(exit.shuffle)
        assertEquals(order[19], browse[exit.position].path)
    }

    @Test
    fun tapKeepsTheRandomRoundForManualSwipingWithoutChangingTheAlbum() {
        val album = (1..20).map { item(it) } + item(21, TYPE_VIDEOS)
        for (backwards in listOf(false, true)) {
            val round = SlideshowRound.create(album, "", false, false, true, backwards, Random(7))!!
            round.position = 8
            val order = round.items.map { it.path }
            round.pause()
            val exit = round.exitToBrowse(album, 0, tapped = true)
            assertSame(round.items, exit.shuffle)
            assertEquals(8, exit.position)
            assertEquals(order, exit.shuffle!!.map { it.path })
            assertEquals((1..21).map { "/a/$it" }, album.map { it.path })
            assertFalse(round.playing)
        }
    }

    @Test
    fun refreshAfterTapKeepsNeighboursAndUsesFreshMetadata() {
        val previous = listOf(item(7), item(3), item(1), item(5))
        val updated = (1..8).map { item(it) }
        val visible = refreshShuffle(previous, updated)
        assertEquals(previous.map { it.path }, visible.map { it.path })
        assertSame(updated[2], visible[1])
        assertEquals(1, refreshedPosition(previous, 1, visible))

        val remaining = refreshShuffle(previous, updated.filterNot { it.path == "/a/3" })
        assertEquals(listOf("/a/7", "/a/1", "/a/5"), remaining.map { it.path })
        assertEquals("/a/1", remaining[refreshedPosition(previous, 1, remaining)].path)
        assertTrue(refreshShuffle(previous, listOf(item(6))).isEmpty())
    }

    @Test
    fun filteredPlaybackReturnsToTheSameImageInTheUnfilteredAlbum() {
        val browse = listOf(item(1, TYPE_VIDEOS), item(2), item(3, TYPE_GIFS), item(4))
        val round = SlideshowRound.create(browse, "/a/4", false, false, false, false)!!
        assertEquals(1, round.position)
        val exit = round.exitToBrowse(browse, 0, tapped = true)
        assertNull(exit.shuffle)
        assertEquals(3, exit.position)
        round.position = 0
        assertEquals(1, round.exitToBrowse(browse, 3, tapped = false).position)
        assertEquals(4, SlideshowRound.create(browse, "/a/2", true, true, false, false)!!.items.size)
    }

    @Test
    fun emptySelectionLeavesBrowserAloneAndReverseShuffleStartsAtLastItem() {
        assertNull(SlideshowRound.create(listOf(item(1, TYPE_GIFS)), "", false, false, true, false))
        val reverse = SlideshowRound.create((1..9).map { item(it) }, "", false, false, true, true)!!
        assertEquals(8, reverse.position)
    }
}
