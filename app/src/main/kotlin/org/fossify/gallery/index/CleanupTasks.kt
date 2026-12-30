package org.fossify.gallery.index

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.os.Process
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

internal data class CleanupState(
    val id: Long = 0,
    val phase: CleanupPhase = CleanupPhase.IDLE,
    val mode: CleanupMode = CleanupMode.STATS,
    val filter: LargeFilter = LargeFilter(),
    val scope: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val report: CleanupReport? = null,
    val similar: SimilarOptions? = null
)

// Commands and publication run on Main. No Activity, View or callback into an old screen is retained.
internal object CleanupTasks : DefaultLifecycleObserver {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val worker = Executors.newSingleThreadExecutor { work ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            work.run()
        }, "Gallery cleanup")
    }.asCoroutineDispatcher()
    private val mutable = MutableStateFlow(CleanupState())
    val state = mutable.asStateFlow()
    private var control: CleanupControl? = null
    private var job: Job? = null
    private var foreground = false
    private var sequence = SystemClock.elapsedRealtimeNanos()
    private var browsingDelay = 3

    fun install(app: Context) {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        lifecycle.addObserver(this)
        main.launch { state.collect { CleanupNotifications.show(app, it) } }
        // Locking the display can leave an activity started even though it is no longer interactive.
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) visibility(false)
                if (intent.action == Intent.ACTION_USER_PRESENT &&
                    lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) visibility(true)
            }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_USER_PRESENT) },
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStart(owner: LifecycleOwner) = visibility(true)
    override fun onResume(owner: LifecycleOwner) = visibility(true)
    override fun onStop(owner: LifecycleOwner) = visibility(false)

    private fun visibility(visible: Boolean) {
        foreground = visible
        control?.let {
            it.foreground(visible)
            publish(it)
        }
    }

    fun browsing(delayMillis: Int) {
        browsingDelay = delayMillis
        control?.delayMillis = delayMillis
    }

    private fun publish(current: CleanupControl) {
        mutable.value = mutable.value.copy(phase = current.phase)
    }

    fun pause(paused: Boolean) {
        control?.let {
            it.pause(paused)
            publish(it)
        }
    }

    fun cancel(): Job? {
        control?.let {
            it.cancel()
            publish(it)
        }
        return job
    }

    fun clear() {
        if (control == null) mutable.value = CleanupState()
    }

    fun removeSimilarResults(task: CleanupState, moved: Set<String>) {
        if (mutable.value !== task || task.similar == null || moved.isEmpty()) return
        val report = task.report ?: return
        mutable.value = task.copy(report = report.withoutMoved(moved))
    }

    fun start(context: Context, mode: CleanupMode, filter: LargeFilter, similar: SimilarOptions? = null): Boolean {
        require((mode == CleanupMode.SIMILAR) == (similar != null))
        val app = context.applicationContext
        val index = app.libraryIndex
        if (control != null || !app.canReadIndex()) return false
        val current = CleanupControl(foreground).apply { delayMillis = browsingDelay }
        val request = CleanupState(++sequence, current.phase, mode, filter, app.indexScope(true), similar = similar)
        if (similar == null && !index.beginCleanup()) return false
        control = current
        mutable.value = request
        job = main.launch {
            var result = request.copy(phase = CleanupPhase.FAILED)
            try {
                val report = withContext(worker) { runScan(app, request, current) }
                result = request.copy(phase = CleanupPhase.COMPLETE, report = report)
            } catch (_: Exception) {
                // Never include a media path or URI in diagnostics.
                if (current.phase != CleanupPhase.STOPPING) Diagnostics.event("cleanup interrupted")
            } finally {
                control = null
                job = null
                if (similar == null) index.endCleanup()
                mutable.value = if (current.phase == CleanupPhase.STOPPING) {
                    request.copy(phase = CleanupPhase.CANCELLED)
                } else result
            }
        }
        return true
    }

    private fun runScan(app: Context, request: CleanupState, current: CleanupControl): CleanupReport {
        var last = 0L
        val progress = { done: Int, total: Int ->
            val now = SystemClock.elapsedRealtime()
            if (now - last >= 350 || done == total) {
                last = now
                main.launch {
                    if (control === current) mutable.value = mutable.value.copy(done = done, total = total)
                }
            }
        }
        val checkpoint = { if (current.cancelled()) throw CancellationException() }
        request.similar?.let { options ->
            return SimilarScan(app, options, request.scope, checkpoint, progress).run()
                .checked(app, request.scope, checkpoint)
        }
        val scan = StorageScan(app, current::cancelled, progress)
        scan.prepare()
        val report = when (request.mode) {
            CleanupMode.SIMILAR -> error("Missing album scope")
            CleanupMode.STATS -> CleanupReport(stats = scan.statistics(), skipped = scan.skipped)
            CleanupMode.DUPLICATES -> CleanupReport(groups = scan.duplicates(), skipped = scan.skipped)
            CleanupMode.LARGE -> CleanupReport(large = scan.large(request.filter), skipped = scan.skipped)
        }
        scan.validate()
        val checked = report.checked(app, request.scope) { if (current.cancelled()) throw CancellationException() }
        if (request.mode == CleanupMode.DUPLICATES) {
            if (current.cancelled()) throw CancellationException()
            return app.saveDuplicates(request.scope, checked, scan.albumTotals) { current.phase == CleanupPhase.STOPPING }
        }
        return checked
    }
}
