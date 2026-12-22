package org.fossify.gallery.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoLayoutTest {
    @Test
    fun landscapeStorageCanDisplayAsPortraitAcrossScreenRotations() {
        val ratio = requireNotNull(videoAspectRatio(1920, 1080, 81f / 256))
        assertEquals(9f / 16, ratio, 0.00001f)
        assertEquals(VideoBounds(900, 1600), fitVideo(ratio, 2560, 1600))
        assertEquals(VideoBounds(1440, 2560), fitVideo(ratio, 1600, 2560))
    }

    @Test
    fun widePixelsCanTurnPortraitStorageIntoLandscape() {
        val ratio = requireNotNull(videoAspectRatio(1080, 1440, 16f / 9))
        assertEquals(VideoBounds(1600, 1200), fitVideo(ratio, 1600, 2560))
    }

    @Test
    fun squarePixelsKeepTheReportedOrientation() {
        assertEquals(9f / 16, videoAspectRatio(1080, 1920, 1f))
        assertEquals(16f / 9, videoAspectRatio(1920, 1080, 1f))
        assertEquals(1f, videoAspectRatio(720, 720, 1f))
    }

    @Test
    fun unknownDimensionsDoNotReplaceAnExistingLayout() {
        assertNull(videoAspectRatio(0, 1080, 1f))
        assertNull(videoAspectRatio(1920, 0, 1f))
    }

    @Test
    fun invalidPixelRatiosFallBackToSquarePixels() {
        for (ratio in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(9f / 16, videoAspectRatio(1080, 1920, ratio))
        }
    }
}
