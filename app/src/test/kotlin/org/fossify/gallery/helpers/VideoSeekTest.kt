package org.fossify.gallery.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoSeekTest {
    @Test
    fun nearbyMovesInTheSamePercentGiveDifferentTargets() {
        assertEquals(1_873_125L, videoSeekTarget(1_800_000, 3_600_000, 26f, 1280))
        assertEquals(1_884_375L, videoSeekTarget(1_800_000, 3_600_000, 30f, 1280))
    }

    @Test
    fun fractionalPixelsAndReverseDragsKeepMillisecondPrecision() {
        assertEquals(31_230L, videoSeekTarget(30_000, 60_000, 20.5f, 1000))
        assertEquals(28_770L, videoSeekTarget(30_000, 60_000, -20.5f, 1000))
        assertEquals(30_000L, videoSeekTarget(30_000, 60_000, 0f, 1000))
    }

    @Test
    fun retainsDragRangeAndClampsAtBothEnds() {
        assertEquals(420_000L, videoSeekTarget(300_000, 600_000, 256f, 1280))
        assertEquals(375_000L, videoSeekTarget(300_000, 600_000, 160f, 1280))
        assertEquals(0L, videoSeekTarget(500, 60_000, -120f, 1280))
        assertEquals(60_000L, videoSeekTarget(59_500, 60_000, 120f, 1280))
    }

    @Test
    fun ignoresUnpreparedVideoOrMissingGeometry() {
        assertNull(videoSeekTarget(0, Long.MIN_VALUE + 1, 100f, 1280))
        assertNull(videoSeekTarget(0, 0, 100f, 1280))
        assertNull(videoSeekTarget(0, 10_000, 100f, 0))
        assertNull(videoSeekTarget(0, 10_000, Float.NaN, 1280))
    }
}
