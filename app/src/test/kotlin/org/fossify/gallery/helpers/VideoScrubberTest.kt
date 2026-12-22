package org.fossify.gallery.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoScrubberTest {
    private var now = 0L
    private var frame: Runnable? = null
    private val modes = mutableListOf<Boolean>()
    private val displayed = mutableListOf<Long>()
    private val seeks = mutableListOf<Long>()
    private val keyframes = mutableListOf<Boolean>()
    private val scrubber = VideoScrubber(
        nowMs = { now },
        postFrame = { assertNull(frame); frame = it },
        removeFrame = { if (frame === it) frame = null },
        setScrubbing = { modes.add(it) },
        display = { displayed.add(it) },
        seek = { position, keyframe ->
            seeks.add(position)
            keyframes.add(keyframe)
        }
    )

    private fun draw(time: Long) {
        now = time
        val callback = checkNotNull(frame)
        frame = null
        callback.run()
    }

    @Test
    fun mergesMovesAndKeepsPlaybackSuppressedWhileHeld() {
        scrubber.begin(3000)
        listOf(3010L, 3020L, 3020L, 3030L).forEach(scrubber::move)
        draw(0)
        now = 500
        scrubber.move(3030)
        assertNull(frame)
        assertEquals(listOf(3030L), displayed)
        assertEquals(displayed, seeks)
        assertEquals(listOf(true), modes)
        assertTrue(scrubber.active)
        scrubber.finish()
        assertEquals(listOf(true, false), modes)
        assertEquals(listOf(3030L), seeks)
    }

    @Test
    fun showsEveryFrameButOnlyDecodesTheLatestPendingPreview() {
        scrubber.begin(0)
        scrubber.move(100)
        draw(0)
        scrubber.move(200)
        draw(16)
        scrubber.move(150)
        draw(32)
        assertEquals(listOf(100L, 200L, 150L), displayed)
        assertEquals(listOf(100L), seeks)
        draw(50)
        assertEquals(listOf(100L, 150L), seeks)
        assertNull(frame)
    }

    @Test
    fun releaseBypassesPreviewLimitAndInvalidatesTheQueuedFrame() {
        scrubber.begin(0)
        scrubber.move(100)
        draw(0)
        scrubber.move(200)
        draw(16)
        scrubber.finish(250)
        assertFalse(scrubber.active)
        assertNull(frame)
        assertEquals(listOf(100L, 250L), seeks)
        assertEquals(250L, displayed.last())
        scrubber.begin(0)
        scrubber.move(200)
        draw(32)
        assertEquals(200L, seeks.last())
    }

    @Test
    fun interruptionBeforeFirstFrameCommitsOnceAndClearsPendingWork() {
        scrubber.begin(0)
        scrubber.move(500)
        scrubber.finish()
        scrubber.finish()
        scrubber.move(800)
        assertNull(frame)
        assertEquals(listOf(500L), seeks)
        assertEquals(listOf(true, false), modes)
    }

    @Test
    fun fastReleaseUsesTheLiftPositionEvenBeforeTheFirstFrame() {
        scrubber.begin(0)
        scrubber.move(100)
        scrubber.finish(180)
        assertEquals(listOf(180L), displayed)
        assertEquals(displayed, seeks)
        assertNull(frame)
    }

    @Test
    fun finishingWithoutMovementDoesNotReplayThePreviousDrag() {
        scrubber.begin(0)
        scrubber.move(500)
        scrubber.finish(null)
        scrubber.begin(0)
        scrubber.finish()
        assertEquals(listOf(500L), seeks)
        assertEquals(listOf(true, false, true, false), modes)
    }

    @Test
    fun returningToLastPreviewDoesNotDecodeTwice() {
        scrubber.begin(0)
        scrubber.move(100)
        draw(0)
        scrubber.move(200)
        draw(16)
        scrubber.move(100)
        draw(32)
        scrubber.finish()
        assertEquals(listOf(100L, 200L, 100L), displayed)
        assertEquals(listOf(100L), seeks)
    }

    @Test
    fun fastStartThenSlowMotionWithoutLiftingReturnsToExactPreview() {
        scrubber.begin(5_000)
        scrubber.move(20_000)
        draw(16)
        scrubber.move(40_000)
        draw(66)
        scrubber.move(40_050)
        draw(82)
        scrubber.move(40_100)
        draw(116)
        assertEquals(listOf(true, true, false), keyframes)
        assertEquals(listOf(20_000L, 40_000L, 40_100L), seeks)
        assertTrue(scrubber.active)
    }

    @Test
    fun continuousSwipeCanSwitchFromFastScanningToFineControlAndBack() {
        val drag = VideoSeekGesture(1_800_000, 3_600_000, 1000, 0f, 0)
        scrubber.begin(drag.startMs)
        fun slide(x: Float, time: Long) {
            scrubber.move(requireNotNull(drag.move(x, time)))
            draw(time)
        }
        slide(100f, 50)
        slide(200f, 100)
        slide(201f, 116)
        slide(203f, 150)
        slide(303f, 200)
        scrubber.finish()
        assertEquals(listOf(true, true, false, true, false), keyframes)
        assertEquals(1_980_090L, seeks[2])
        assertEquals(displayed.last(), seeks.last())
        assertNull(frame)
    }

    @Test
    fun holdingStillAfterFastDragRefinesSameTargetOnceWithoutResuming() {
        scrubber.begin(0)
        scrubber.move(20_111)
        draw(16)
        draw(100)
        assertEquals(listOf(true), keyframes)
        draw(166)
        assertEquals(listOf(true, false), keyframes)
        assertEquals(listOf(20_111L, 20_111L), seeks)
        assertEquals(listOf(true), modes)
        assertNull(frame)
    }

    @Test
    fun releasingAtTheLastKeyframeTargetStillSeeksExactlyAndCancelsRefinement() {
        scrubber.begin(50_000)
        scrubber.move(20_123)
        draw(16)
        scrubber.finish(20_123)
        assertEquals(listOf(true, false), keyframes)
        assertEquals(listOf(20_123L, 20_123L), seeks)
        assertNull(frame)
        assertFalse(scrubber.active)
    }
}
