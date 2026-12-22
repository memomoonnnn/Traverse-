package org.fossify.gallery.helpers

import org.junit.Assert.*
import org.junit.Test

class ThumbnailDeliveryTest {
    @Test fun onlyFixedLabelsLeaveTheFormatClassifier() {
        val names = listOf("abc.AviF", ".hidden.GIF", "sample.WeBp", "x.JPEG", "x.PNG", "private.avif.tmp")
        assertEquals(ThumbnailFormat.entries, names.map { ThumbnailFormat.of(it) })
        assertEquals(ThumbnailFormat.JPEG, ThumbnailFormat.of("abc.jpg"))
        val delivery = ThumbnailDelivery(5)
        names.forEach { delivery.failed(ThumbnailFormat.of(it)) }
        assertNull(delivery.firstReadyMs)
        assertEquals(6, delivery.report().size)
        assertTrue(delivery.report().none { line -> names.any { it in line } })
    }

    @Test fun firstSuccessIncludesTimeBeforeBindingAndExcludesFailures() {
        val delivery = ThumbnailDelivery(100)
        assertTrue(delivery.report().isEmpty())
        delivery.failed(ThumbnailFormat.GIF)
        delivery.ready(ThumbnailFormat.AVIF, 170, 171, true)
        delivery.ready(ThumbnailFormat.GIF, 160, 250, false)
        assertEquals(71L, delivery.firstReadyMs)
        assertEquals(listOf(
            "grid delivery format=AVIF memory=1 nonMemory=0 failed=0 nonMemoryP95BucketMs=none",
            "grid delivery format=GIF memory=0 nonMemory=1 failed=1 nonMemoryP95BucketMs=125"
        ), delivery.report())
    }

    @Test fun nonMemoryPercentileUsesNearestRankWithInclusiveBoundariesAndOverflow() {
        val delivery = ThumbnailDelivery(0)
        repeat(100) { delivery.ready(ThumbnailFormat.WEBP, 0, 1, true) }
        repeat(18) { delivery.ready(ThumbnailFormat.WEBP, 0, 17, false) }
        delivery.ready(ThumbnailFormat.WEBP, 0, 64, false)
        delivery.ready(ThumbnailFormat.WEBP, 0, 2001, false)
        assertTrue(delivery.report().single().endsWith("BucketMs=64"))
        delivery.ready(ThumbnailFormat.WEBP, 0, 3000, false)
        assertTrue(delivery.report().single().endsWith("BucketMs=over2000"))
    }
}
