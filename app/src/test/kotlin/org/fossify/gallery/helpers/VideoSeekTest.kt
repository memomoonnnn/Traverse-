package org.fossify.gallery.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoSeekTest {
    private fun gesture(start: Long = 1_800_000, duration: Long = 3_600_000, width: Int = 1000) =
        VideoSeekGesture(start, duration, width, 0f, 0)

    @Test
    fun nearbyMovesInTheSamePercentGiveDifferentTargets() {
        val drag = gesture()
        assertEquals(1_800_780L, drag.move(26f, 260))
        assertEquals(1_800_900L, drag.move(30f, 300))
    }

    @Test
    fun fractionalPixelsAndReverseDragsKeepMillisecondPrecision() {
        val drag = gesture(30_000, 60_000)
        assertEquals(30_615L, drag.move(20.5f, 205))
        assertEquals(29_385L, drag.move(-20.5f, 615))
        assertEquals(30_000L, drag.move(0f, 820))
        val short = gesture(0, 1000)
        for (i in 1..100) short.move(i / 10f, i * 10L)
        assertEquals(5L, short.move(10f, 1010))
    }

    @Test
    fun sameDistanceScalesWithSpeedAndScreenWidth() {
        assertEquals(1_803_000L, gesture().move(100f, 1000))
        assertEquals(1_830_000L, gesture().move(100f, 200))
        assertEquals(1_890_000L, gesture().move(100f, 50))
        assertEquals(1_830_000L, gesture(width = 2560).move(256f, 200))
    }

    @Test
    fun slowingDownAndReversingNeverRescalesEarlierMotion() {
        val drag = gesture()
        assertEquals(1_980_000L, drag.move(200f, 100))
        assertEquals(1_980_030L, drag.move(201f, 116))
        assertEquals(1_980_000L, drag.move(200f, 132))
        assertEquals(1_980_000L, drag.move(200f, 500))
    }

    @Test
    fun liftAtTheSameTimestampKeepsFineControl() {
        val drag = gesture()
        assertEquals(1_800_900L, drag.move(30f, 300))
        assertEquals(1_800_960L, drag.move(32f, 300))
    }

    @Test
    fun clampingDoesNotDelayMovementAwayFromTheEnds() {
        val drag = gesture(500, 60_000)
        assertEquals(0L, drag.move(-120f, 60))
        assertEquals(30L, drag.move(-119f, 76))
        val end = gesture(59_500, 60_000)
        assertEquals(60_000L, end.move(120f, 60))
        assertEquals(59_970L, end.move(119f, 76))
    }

    @Test
    fun normalSpeedSpansAreBoundedForLongVideos() {
        for ((duration, span) in listOf(30 to 30, 60 to 60, 300 to 120, 600 to 180, 1800 to 300, 7200 to 300)) {
            assertEquals(span * 1000L, gesture(0, duration * 1000L).move(1000f, 2000))
        }
    }

    @Test
    fun ignoresUnpreparedVideoOrMissingGeometry() {
        assertNull(gesture(0, Long.MIN_VALUE + 1).move(100f, 50))
        assertNull(gesture(0, 0).move(100f, 50))
        assertNull(gesture(width = 0).move(100f, 50))
        assertNull(gesture().move(Float.NaN, 50))
    }
}
