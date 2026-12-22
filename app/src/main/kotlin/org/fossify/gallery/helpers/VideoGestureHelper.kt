package org.fossify.gallery.helpers

import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import org.fossify.commons.extensions.fadeIn
import org.fossify.commons.extensions.fadeOut
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config
import kotlin.math.abs

internal class VideoGestureHelper(
    private val host: View,
    private val pill: TextView,
    private val isPlaying: () -> Boolean,
    private val getCurrentSpeed: () -> Float,
    private val setPlaybackSpeed: (Float) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(host.context).scaledTouchSlop / 3
    private var initialX = 0f
    private var initialY = 0f
    private var originalSpeed: Float? = null
    private var handled = false
    val isLongPressActive get() = originalSpeed != null

    private val touchHoldRunnable = Runnable {
        if (!isPlaying() || isLongPressActive) return@Runnable
        host.parent?.requestDisallowInterceptTouchEvent(true)
        originalSpeed = getCurrentSpeed()
        host.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        // 长按使用固定目标倍速，不叠加普通倍速，也不覆盖普通播放设置。
        val speed = host.context.config.videoHoldSpeed
        setPlaybackSpeed(speed)
        pill.text = host.context.getString(R.string.playback_speed_display_text, VideoHoldSpeed.label(speed))
        pill.fadeIn()
    }

    fun onTouchEvent(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                handled = false
                if (isPlaying() && event.pointerCount == 1) {
                    initialX = event.x
                    initialY = event.y
                    handler.postDelayed(touchHoldRunnable, 500L)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - initialX) > touchSlop || abs(event.y - initialY) > touchSlop) {
                    cancelPending()
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> cancelPending()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> stop()
        }
    }

    fun cancelPending() {
        handler.removeCallbacks(touchHoldRunnable)
    }

    fun consumeLongPress(): Boolean {
        val result = handled
        handled = false
        return result
    }

    fun stop() {
        cancelPending()
        val speed = originalSpeed ?: return
        originalSpeed = null
        handled = true
        setPlaybackSpeed(speed)
        pill.fadeOut()
    }
}
