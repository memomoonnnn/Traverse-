package org.fossify.gallery.helpers

import kotlin.math.abs

/** 进度条按帧显示最新目标，视频预览单独限频。所有调用均在主线程。 */
internal class VideoScrubber(
    private val nowMs: () -> Long,
    private val postFrame: (Runnable) -> Unit,
    private val removeFrame: (Runnable) -> Unit,
    private val setScrubbing: (Boolean) -> Unit,
    private val display: (Long) -> Unit,
    private val seek: (Long, Boolean) -> Unit
) : Runnable {
    private companion object {
        const val PREVIEW_INTERVAL_MS = 50L
        const val REFINE_DELAY_MS = 150L
        const val FAST_RATE = 12
        const val SLOW_RATE = 6
    }

    var active = false
        private set
    private var framePending = false
    private var target: Long? = null
    private var displayed: Long? = null
    private var lastSeek: Long? = null
    private var nextPreviewMs = 0L
    private var previousTarget = 0L
    private var lastMotionMs = 0L
    private var fast = false
    private var lastSeekWasKeyframe = false

    fun begin(startMs: Long) {
        if (active) return
        active = true
        target = null
        displayed = null
        lastSeek = null
        nextPreviewMs = 0
        previousTarget = startMs
        lastMotionMs = nowMs()
        fast = false
        lastSeekWasKeyframe = false
        // Media3 暂停输出但保留 playWhenReady，不用计时器推断用户是否松手。
        setScrubbing(true)
    }

    fun move(position: Long) {
        if (!active || target == position) return
        target = position
        scheduleFrame()
    }

    private fun scheduleFrame() {
        if (!framePending) {
            framePending = true
            postFrame(this)
        }
    }

    override fun run() {
        framePending = false
        if (!active) return
        val position = target ?: return
        val now = nowMs()
        if (previousTarget != position) {
            // 按相邻画面间跨过的媒体时间判断速度。两个阈值避免临界速度下反复切换。
            val elapsed = (now - lastMotionMs).coerceIn(16L, PREVIEW_INTERVAL_MS)
            val rate = if (fast) SLOW_RATE else FAST_RATE
            fast = abs(position - previousTarget) > elapsed * rate
            previousTarget = position
            lastMotionMs = now
        } else if (now - lastMotionMs >= REFINE_DELAY_MS) {
            fast = false
        }
        show(position)
        if (position == lastSeek && (!lastSeekWasKeyframe || fast)) {
            if (lastSeekWasKeyframe) scheduleFrame()
            return
        }
        if (now < nextPreviewMs) {
            scheduleFrame()
            return
        }
        nextPreviewMs = now + PREVIEW_INTERVAL_MS
        lastSeek = position
        lastSeekWasKeyframe = fast
        seek(position, fast)
        if (fast) scheduleFrame()
    }

    fun finish(position: Long? = null) {
        if (!active) return
        if (framePending) removeFrame(this)
        framePending = false
        val finalPosition = position ?: target
        // 先退出拖动模式，避免最终定位与仍在等待渲染的关键帧请求合并。
        setScrubbing(false)
        if (finalPosition != null) {
            show(finalPosition)
            if (lastSeekWasKeyframe || lastSeek != finalPosition) seek(finalPosition, false)
        }
        active = false
    }

    private fun show(position: Long) {
        if (displayed != position) {
            displayed = position
            display(position)
        }
    }
}
