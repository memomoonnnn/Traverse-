package org.fossify.gallery.helpers

import org.fossify.gallery.models.Medium
import kotlin.random.Random

internal data class SlideshowExit(val position: Int, val shuffle: ArrayList<Medium>? = null)

// A refresh may replace metadata or remove files, but it must not change the
// neighbours of a stopped shuffle or insert items excluded from this round.
internal fun refreshShuffle(previous: List<Medium>, album: List<Medium>): ArrayList<Medium> {
    val byPath = album.associateByTo(HashMap(album.size)) { it.path }
    return previous.mapNotNullTo(ArrayList(previous.size)) { byPath[it.path] }
}

// Reordering or refreshing the gallery cannot reshuffle a round in progress.
internal class SlideshowRound private constructor(
    val items: ArrayList<Medium>,
    val randomOrder: Boolean,
    var position: Int
) {
    var playing = true
        private set

    fun pause() { playing = false }
    fun resume() { playing = true }

    fun exitToBrowse(browse: List<Medium>, previous: Int, tapped: Boolean): SlideshowExit {
        if (tapped && randomOrder) return SlideshowExit(position, items)
        val path = items[position].path
        val exact = browse.indexOfFirst { it.path == path }
        return SlideshowExit(if (exact >= 0) exact else previous.coerceIn(0, browse.lastIndex.coerceAtLeast(0)))
    }

    companion object {
        fun create(
            browse: List<Medium>, current: String, videos: Boolean, gifs: Boolean,
            shuffle: Boolean, backwards: Boolean, random: Random = Random.Default
        ): SlideshowRound? {
            val items = browse.filterTo(ArrayList()) {
                it.isImage() || it.isPortrait() || videos && it.isVideo() || gifs && it.isGIF()
            }
            if (items.isEmpty()) return null
            if (shuffle) items.shuffle(random)
            val edge = if (backwards) items.lastIndex else 0
            val position = if (shuffle) edge else viewerPosition(items, current, edge)
            return SlideshowRound(items, shuffle, position)
        }
    }
}
