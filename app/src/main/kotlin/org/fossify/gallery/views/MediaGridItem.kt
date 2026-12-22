package org.fossify.gallery.views

import android.content.Context
import android.util.AttributeSet
import android.widget.RelativeLayout
import org.fossify.gallery.helpers.ThumbnailRatio

class MediaGridItem(context: Context, attrs: AttributeSet) : RelativeLayout(context, attrs) {
    internal var ratio = ThumbnailRatio.SQUARE
    internal var horizontal = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // 先确定整个单元格的尺寸，避免文件名、时长或占位图改变行高或列宽。
        val span = MeasureSpec.getSize(if (horizontal) heightMeasureSpec else widthMeasureSpec)
        val extent = ratio.scrollExtent(span, horizontal, paddingLeft)
        val width = if (horizontal) resolveSize(extent, widthMeasureSpec) else span
        val height = if (horizontal) span else resolveSize(extent, heightMeasureSpec)
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }
}
