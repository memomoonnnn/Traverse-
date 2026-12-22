package org.fossify.gallery.helpers

import org.junit.Assert.assertEquals
import org.junit.Test

class ThumbnailRatioTest {
    @Test
    fun settingsRoundTripByWidthAndHeight() {
        val ratios = ThumbnailRatio.entries
        assertEquals(listOf("1:1", "3:4", "2:3", "4:3", "3:2"), ratios.map { it.value })
        for (ratio in ratios) assertEquals(ratio, ThumbnailRatio.fromValue(ratio.value))
        for (invalid in listOf(null, "", "0:0", "16:9")) {
            assertEquals(ThumbnailRatio.SQUARE, ThumbnailRatio.fromValue(invalid))
        }
    }

    @Test
    fun verticalScrollingUsesTheColumnWidth() {
        val heights = ThumbnailRatio.entries.map { it.scrollExtent(120, horizontal = false, padding = 0) }
        assertEquals(listOf(120, 160, 180, 90, 80), heights)
    }

    @Test
    fun horizontalScrollingUsesTheRowHeightWithoutRotatingTheImage() {
        val widths = ThumbnailRatio.entries.map { it.scrollExtent(120, horizontal = true, padding = 0) }
        assertEquals(listOf(120, 90, 80, 160, 180), widths)
    }

    @Test
    fun spacingIsExcludedBeforeRoundingToPixels() {
        assertEquals(182, ThumbnailRatio.PORTRAIT_2_3.scrollExtent(122, horizontal = false, padding = 1))
        assertEquals(182, ThumbnailRatio.LANDSCAPE_3_2.scrollExtent(122, horizontal = true, padding = 1))
        assertEquals(135, ThumbnailRatio.PORTRAIT_3_4.scrollExtent(101, horizontal = false, padding = 0))
        assertEquals(1, ThumbnailRatio.LANDSCAPE_3_2.scrollExtent(0, horizontal = false, padding = 0))
    }
}
