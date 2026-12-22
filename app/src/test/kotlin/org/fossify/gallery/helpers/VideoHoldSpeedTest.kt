package org.fossify.gallery.helpers

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoHoldSpeedTest {
    @Test
    fun sevenFixedSpeedsHaveMatchingLabels() {
        val levels = (0..6).map { VideoHoldSpeed.MIN + it * VideoHoldSpeed.STEP }
        assertEquals(VideoHoldSpeed.MAX, levels.last())
        assertEquals(levels, levels.map(VideoHoldSpeed::normalize))
        assertEquals(listOf("2×", "2.5×", "3×", "3.5×", "4×", "4.5×", "5×"), levels.map(VideoHoldSpeed::label))
    }

    @Test
    fun invalidOrOffStepSettingsCannotReachThePlayer() {
        assertEquals(2f, VideoHoldSpeed.normalize(Float.NaN))
        assertEquals(2f, VideoHoldSpeed.normalize(1f))
        assertEquals(3f, VideoHoldSpeed.normalize(3.24f))
        assertEquals(3.5f, VideoHoldSpeed.normalize(3.26f))
        assertEquals(5f, VideoHoldSpeed.normalize(10f))
    }
}
