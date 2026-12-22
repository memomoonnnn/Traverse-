package org.fossify.gallery.helpers

import android.graphics.*
import com.squareup.picasso.Transformation
import androidx.core.graphics.createBitmap

// taken from https://stackoverflow.com/a/35241525/1967672
class PicassoRoundedCornersTransformation(private val radius: Float) : Transformation {

    override fun transform(source: Bitmap): Bitmap {
        // Picasso has already scaled the image to the target bounds. Keep both dimensions.
        val bitmap = createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        val rect = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
        Canvas(bitmap).drawRoundRect(rect, radius, radius, paint)
        source.recycle()
        return bitmap
    }

    override fun key() = "rounded_corners_$radius"
}
