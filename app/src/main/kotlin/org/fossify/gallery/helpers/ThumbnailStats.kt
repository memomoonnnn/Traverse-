package org.fossify.gallery.helpers

import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import org.fossify.gallery.index.Diagnostics

// Counters only. A non-memory delivery may be shared by several Glide targets.
internal class ThumbnailStats : RequestListener<Drawable>, Window.OnFrameMetricsAvailableListener {
    private var frames = 0
    private var slow = 0
    private var heapPeak = 0L
    private var memory = 0
    private var decoded = 0
    private var misses = 0
    var preloads = 0
    var cancelled = 0

    fun start(window: Window) {
        window.addOnFrameMetricsAvailableListener(this, Handler(Looper.getMainLooper()))
    }

    override fun onFrameMetricsAvailable(window: Window, metrics: FrameMetrics, dropped: Int) {
        if (metrics.getMetric(FrameMetrics.TOTAL_DURATION) > 32_000_000L) slow++
        if (frames++ % 15 == 0) {
            val runtime = Runtime.getRuntime()
            heapPeak = maxOf(heapPeak, runtime.totalMemory() - runtime.freeMemory())
        }
    }

    override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean): Boolean {
        misses++
        return false
    }

    override fun onResourceReady(
        resource: Drawable, model: Any, target: Target<Drawable>, dataSource: DataSource, isFirstResource: Boolean
    ): Boolean {
        if (dataSource == DataSource.MEMORY_CACHE) memory++ else decoded++
        return false
    }

    fun stop(window: Window) {
        window.removeOnFrameMetricsAvailableListener(this)
        Diagnostics.event("grid thumbnails frames=$frames over32ms=$slow sampledHeapPeak=$heapPeak " +
            "memoryHits=$memory nonMemoryLoads=$decoded failures=$misses preloads=$preloads cleared=$cancelled")
    }
}
