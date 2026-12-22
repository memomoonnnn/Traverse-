package org.fossify.gallery.helpers

import kotlin.math.roundToInt

internal object VideoHoldSpeed {
    const val MIN = 2f
    const val MAX = 5f
    const val STEP = 0.5f

    fun normalize(speed: Float): Float {
        if (!speed.isFinite()) return MIN
        return (speed.coerceIn(MIN, MAX) / STEP).roundToInt() * STEP
    }

    fun label(speed: Float) = speed.toString().removeSuffix(".0") + "×"
}
