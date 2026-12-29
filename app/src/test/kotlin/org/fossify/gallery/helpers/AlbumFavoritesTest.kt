package org.fossify.gallery.helpers

import org.fossify.gallery.models.Medium
import org.junit.Assert.*
import org.junit.Test

class AlbumFavoritesTest {
    private fun item(file: String, favorite: Boolean) = Medium().apply {
        path = file
        isFavorite = favorite
    }

    @Test fun keepsOnlyDirectFavoritesInAlbumOrder() {
        val rows = arrayListOf(
            item("/A/夏 2.avif", true), item("/A/other.jpg", false), item("/A/sub/夏 2.avif", true),
            item("/a/a.gif", true), item("/AB/a.gif", true), item("/A/a.gif", true)
        )
        rows.retainAlbumFavorites("/A")
        assertEquals(listOf("/A/夏 2.avif", "/A/a.gif"), rows.map { it.path })
    }

    @Test fun refreshKeepsShuffleAndAppendsNewFavorites() {
        val previous = listOf(item("/A/2", true), item("/A/1", true), item("/A/3", true))
        val rows = arrayListOf(item("/A/3", true), item("/A/4", true), item("/A/2", true))
        rows.preserveAlbumOrder(previous)
        assertEquals(listOf("/A/2", "/A/3", "/A/4"), rows.map { it.path })
    }

    @Test fun removingLastFavoriteLeavesAnEmptyResult() {
        val rows = arrayListOf(item("/A/video.mp4", true), item("/A/other.webp", false))
        rows.first().isFavorite = false
        rows.retainAlbumFavorites("/A")
        assertTrue(rows.isEmpty())
    }
}
