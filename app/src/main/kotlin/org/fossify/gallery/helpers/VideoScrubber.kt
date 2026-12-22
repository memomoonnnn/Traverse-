package org.fossify.gallery.helpers

/** 进度条按帧显示最新目标，视频预览单独限频。所有调用均在主线程。 */
internal class VideoScrubber(
    private val nowMs: () -> Long,
    private val postFrame: (Runnable) -> Unit,
    private val removeFrame: (Runnable) -> Unit,
    private val setScrubbing: (Boolean) -> Unit,
    private val display: (Long) -> Unit,
    private val seek: (Long) -> Unit
) : Runnable {
    private companion object {
        const val PREVIEW_INTERVAL_MS = 50L
    }

    var active = false
        private set
    private var framePending = false
    private var target: Long? = null
    private var displayed: Long? = null
    private var lastSeek: Long? = null
    private var nextPreviewMs = 0L

    fun begin() {
        if (active) return
        active = true
        target = null
        displayed = null
        lastSeek = null
        nextPreviewMs = 0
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
        show(position)
        if (position == lastSeek) return
        val now = nowMs()
        if (now < nextPreviewMs) {
            scheduleFrame()
            return
        }
        nextPreviewMs = now + PREVIEW_INTERVAL_MS
        lastSeek = position
        seek(position)
    }

    fun finish(position: Long? = null) {
        if (!active) return
        if (framePending) removeFrame(this)
        framePending = false
        val finalPosition = position ?: target
        if (finalPosition != null) {
            show(finalPosition)
            // 预览也使用 EXACT，已提交的相同位置无需重复定位。
            if (lastSeek != finalPosition) seek(finalPosition)
        }
        active = false
        setScrubbing(false)
    }

    private fun show(position: Long) {
        if (displayed != position) {
            displayed = position
            display(position)
        }
    }
}
