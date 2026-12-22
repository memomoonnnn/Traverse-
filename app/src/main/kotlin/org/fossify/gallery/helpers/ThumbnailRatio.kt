package org.fossify.gallery.helpers

import androidx.annotation.StringRes
import org.fossify.gallery.R
import kotlin.math.roundToInt

internal enum class ThumbnailRatio(private val width: Int, private val height: Int, @get:StringRes val label: Int) {
    SQUARE(1, 1, R.string.thumbnail_square),
    PORTRAIT_3_4(3, 4, R.string.thumbnail_portrait),
    PORTRAIT_2_3(2, 3, R.string.thumbnail_portrait),
    LANDSCAPE_4_3(4, 3, R.string.thumbnail_landscape),
    LANDSCAPE_3_2(3, 2, R.string.thumbnail_landscape);

    val value = "$width:$height"

    // 网格固定列宽或行高，间距不计入图片的宽高比。
    fun scrollExtent(span: Int, horizontal: Boolean, padding: Int): Int {
        val content = (span - 2 * padding).coerceAtLeast(0)
        val scale = if (horizontal) width.toDouble() / height else height.toDouble() / width
        return (content * scale).roundToInt().coerceAtLeast(1) + 2 * padding
    }

    companion object {
        fun fromValue(value: String?) = entries.firstOrNull { it.value == value } ?: SQUARE
    }
}
