package org.fossify.gallery.helpers

import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import org.fossify.gallery.index.Diagnostics

// Counters only. A non-memory delivery may be shared by several Glide targets.
internal class ThumbnailStats : RequestListener<Drawable>, Window.OnFrameMetricsAvailableListener {
    private val delivery = ThumbnailDelivery(SystemClock.elapsedRealtime())
    var scrolling = false
    private var scrollFrames = 0
    private var slowScroll = 0
    private var droppedReports = 0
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
        droppedReports += dropped
        val over32 = metrics.getMetric(FrameMetrics.TOTAL_DURATION) > 32_000_000L
        if (over32) slow++
        if (scrolling) {
            scrollFrames++
            if (over32) slowScroll++
        }
        if (frames++ % 15 == 0) {
            val runtime = Runtime.getRuntime()
            heapPeak = maxOf(heapPeak, runtime.totalMemory() - runtime.freeMemory())
        }
    }

    // Preloads use the shared listener directly. Only adapter bindings have a start time.
    fun bind(name: String): RequestListener<Drawable> {
        val format = ThumbnailFormat.of(name)
        val bound = SystemClock.elapsedRealtime()
        return object : RequestListener<Drawable> {
            private var finished = false

            override fun onLoadFailed(
                e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean
            ): Boolean {
                if (!finished) {
                    finished = true
                    delivery.failed(format)
                    misses++
                }
                return false
            }

            override fun onResourceReady(
                resource: Drawable, model: Any, target: Target<Drawable>, dataSource: DataSource, isFirstResource: Boolean
            ): Boolean {
                if (!finished) {
                    finished = true
                    val hit = dataSource == DataSource.MEMORY_CACHE
                    delivery.ready(format, bound, SystemClock.elapsedRealtime(), hit)
                    if (hit) memory++ else decoded++
                }
                return false
            }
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
            "scrollFrames=$scrollFrames scrollOver32ms=$slowScroll droppedReports=$droppedReports " +
            "firstReadyMs=${delivery.firstReadyMs ?: "none"} " +
            "memoryHits=$memory nonMemoryLoads=$decoded failures=$misses preloads=$preloads cleared=$cancelled")
        delivery.report().forEach { Diagnostics.event(it) }
    }
}
