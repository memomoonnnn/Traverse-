package org.fossify.gallery.helpers

import kotlin.math.abs
import kotlin.math.roundToLong

internal class VideoSeekGesture(
    val startMs: Long,
    private val durationMs: Long,
    private val width: Int,
    startX: Float,
    startTimeMs: Long
) {
    private var lastX = startX
    private var lastTimeMs = startTimeMs
    private var target = startMs.toDouble()
    private var speed: Double? = null

    // 按视频时长连续调整常速横滑一屏的跨度，长视频仍可用底部进度条直接定位。
    private val normalSpan = when {
        durationMs <= 60_000 -> durationMs.toDouble()
        durationMs <= 300_000 -> 60_000 + (durationMs - 60_000) / 4.0
        durationMs <= 600_000 -> 120_000 + (durationMs - 300_000) / 5.0
        durationMs <= 1_800_000 -> 180_000 + (durationMs - 600_000) / 10.0
        else -> 300_000.0
    }

    fun move(x: Float, timeMs: Long): Long? {
        if (durationMs <= 0 || width <= 0 || !x.isFinite() || !lastX.isFinite()) return null
        val delta = (x.toDouble() - lastX) / width
        val elapsed = timeMs - lastTimeMs
        val previous = speed
        val instant = abs(delta) * 1000 / elapsed.coerceAtLeast(1)
        // 以每秒滑过的屏宽数衡量速度。加速时平滑采样，减速时立即允许微调。
        val current = when {
            elapsed <= 0 && previous != null -> previous
            previous == null || instant <= previous || elapsed >= 150 -> instant
            else -> previous + (instant - previous) * elapsed / (elapsed + 24.0)
        }
        speed = current
        lastX = x
        lastTimeMs = timeMs
        val fineSpan = minOf(durationMs / 2.0, 30_000.0)
        val fastSpan = minOf(durationMs.toDouble(), normalSpan * 3)
        val span = if (current <= 0.5) {
            fineSpan + (normalSpan - fineSpan) * ((current - 0.1) / 0.4).coerceIn(0.0, 1.0)
        } else {
            normalSpan + (fastSpan - normalSpan) * (current - 0.5).coerceAtMost(1.0)
        }
        // 仅对新增位移应用当前速度，保留不足一毫秒的余量，触及边界后可直接反向。
        target = (target + delta * span).coerceIn(0.0, durationMs.toDouble())
        return target.roundToLong()
    }
}
