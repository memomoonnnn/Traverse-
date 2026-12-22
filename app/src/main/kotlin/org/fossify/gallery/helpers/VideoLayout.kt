package org.fossify.gallery.helpers

import androidx.media3.common.VideoSize
import kotlin.math.roundToInt

// Media3 已处理旋转，显示比例还需计入非方形像素的宽高比。
internal fun VideoSize.displayAspectRatio() = videoAspectRatio(width, height, pixelWidthHeightRatio)

internal fun videoAspectRatio(width: Int, height: Int, pixelWidthHeightRatio: Float): Float? {
    if (width <= 0 || height <= 0) return null
    val pixelRatio = pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
    return (width * pixelRatio / height).takeIf { it.isFinite() && it > 0f }
}

internal data class VideoBounds(val width: Int, val height: Int)

internal fun fitVideo(aspectRatio: Float, screenWidth: Int, screenHeight: Int): VideoBounds {
    return if (aspectRatio > screenWidth.toFloat() / screenHeight) {
        VideoBounds(screenWidth, (screenWidth / aspectRatio).roundToInt().coerceAtLeast(1))
    } else {
        VideoBounds((screenHeight * aspectRatio).roundToInt().coerceAtLeast(1), screenHeight)
    }
}
