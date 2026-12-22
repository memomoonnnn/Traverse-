package org.fossify.gallery.helpers

import com.bumptech.glide.load.MultiTransformation
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.FitCenter
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import org.fossify.gallery.extensions.thumbnailTransform
import org.junit.Assert.assertEquals
import org.junit.Test

class ThumbnailTransformTest {
    @Test
    fun roundingPreservesTheSelectedScaleMode() {
        assertEquals(FitCenter(), thumbnailTransform(crop = false, radius = 0))
        assertEquals(CenterCrop(), thumbnailTransform(crop = true, radius = 0))
        assertEquals(MultiTransformation(FitCenter(), RoundedCorners(12)), thumbnailTransform(crop = false, radius = 12))
        assertEquals(MultiTransformation(CenterCrop(), RoundedCorners(12)), thumbnailTransform(crop = true, radius = 12))
    }
}
