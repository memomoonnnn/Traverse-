package org.fossify.gallery.helpers

import kotlin.math.roundToLong

internal fun videoSeekTarget(startMs: Long, durationMs: Long, deltaX: Float, dragWidth: Int): Long? {
    if (durationMs <= 0 || dragWidth <= 0 || !deltaX.isFinite()) return null
    // 始终从按下时的位置计算，只在得到目标毫秒数后取整。
    val fraction = deltaX.toDouble() / dragWidth
    return (startMs + durationMs * fraction).roundToLong().coerceIn(0, durationMs)
}
