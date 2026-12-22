package org.fossify.gallery.helpers

internal enum class ThumbnailFormat {
    AVIF, GIF, WEBP, JPEG, PNG, OTHER;

    companion object {
        fun of(name: String) = when {
            name.endsWith(".avif", true) -> AVIF
            name.endsWith(".gif", true) -> GIF
            name.endsWith(".webp", true) -> WEBP
            name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> JPEG
            name.endsWith(".png", true) -> PNG
            else -> OTHER
        }
    }
}

// Only completed image-view requests contribute. Fixed buckets bound storage
// independently of scroll distance. Includes waiting, disk I/O and transformations.
internal class ThumbnailDelivery(private val started: Long) {
    private class Counts {
        var memory = 0
        var other = 0
        var failed = 0
        private val limits = longArrayOf(16, 32, 64, 125, 250, 500, 1000, 2000)
        private val times = IntArray(limits.size + 1)

        fun record(ms: Long, fromMemory: Boolean) {
            if (fromMemory) {
                memory++
                return
            }
            other++
            var i = 0
            while (i < limits.size && ms > limits[i]) i++
            times[i]++
        }

        private fun percentile(): String {
            if (other == 0) return "none"
            var target = other - other / 20
            for (i in limits.indices) {
                target -= times[i]
                if (target <= 0) return limits[i].toString()
            }
            return "over2000"
        }

        fun summary() = "memory=$memory nonMemory=$other failed=$failed nonMemoryP95BucketMs=${percentile()}"
    }

    private val counts = Array(ThumbnailFormat.entries.size) { Counts() }
    var firstReadyMs: Long? = null
        private set

    fun ready(format: ThumbnailFormat, bound: Long, now: Long, fromMemory: Boolean) {
        if (firstReadyMs == null) firstReadyMs = now - started
        counts[format.ordinal].record(now - bound, fromMemory)
    }

    fun failed(format: ThumbnailFormat) {
        counts[format.ordinal].failed++
    }

    fun report() = ThumbnailFormat.entries.mapNotNull { format ->
        val count = counts[format.ordinal]
        if (count.memory + count.other + count.failed == 0) null
        else "grid delivery format=$format ${count.summary()}"
    }
}
