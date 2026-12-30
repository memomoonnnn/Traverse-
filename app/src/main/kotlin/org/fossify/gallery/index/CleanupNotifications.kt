package org.fossify.gallery.index

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import org.fossify.commons.extensions.formatSize
import org.fossify.gallery.R
import org.fossify.gallery.activities.GalleryCleanupActivity

internal enum class CleanupAction { PAUSE, RESUME, CANCEL }

internal fun CleanupState.accepts(task: Long, action: CleanupAction): Boolean = id == task && when (action) {
    CleanupAction.PAUSE -> phase == CleanupPhase.RUNNING
    CleanupAction.RESUME -> phase == CleanupPhase.PAUSED
    CleanupAction.CANCEL -> phase.active && phase != CleanupPhase.STOPPING
}

class CleanupActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = CleanupAction.entries.firstOrNull { it.name == intent.action } ?: return
        if (!CleanupTasks.state.value.accepts(intent.getLongExtra("task", 0), action)) return
        when (action) {
            CleanupAction.PAUSE -> CleanupTasks.pause(true)
            CleanupAction.RESUME -> CleanupTasks.pause(false)
            CleanupAction.CANCEL -> CleanupTasks.cancel()
        }
    }
}

internal object CleanupNotifications {
    private const val CHANNEL = "gallery_cleanup"
    private const val ID = 7302
    private var lastTask = 0L
    private var lastPhase = CleanupPhase.IDLE
    private var lastUpdate = 0L
    private var created = false

    fun show(app: Context, state: CleanupState, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && state.id == lastTask && state.phase == lastPhase && state.phase.active && now - lastUpdate < 1000) return
        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        try {
            if (state.phase == CleanupPhase.IDLE || state.phase == CleanupPhase.CANCELLED) {
                // A notification can outlive the process and its in-memory task.
                manager.cancel(ID)
                return
            }
            if (Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            if (!created) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.cleanup_title), NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                })
                created = true
            }
            manager.notify(ID, build(app, state))
            lastUpdate = now
            lastPhase = state.phase
            lastTask = state.id
        } catch (_: SecurityException) {
            // Revoking notification access must not interrupt the scan or its in-app controls.
        }
    }

    private fun build(app: Context, state: CleanupState): Notification {
        val open = PendingIntent.getActivity(app, ID, Intent(app, GalleryCleanupActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val mode = app.getString(when (state.mode) {
            CleanupMode.SIMILAR -> R.string.similar_title
            CleanupMode.DUPLICATES -> R.string.cleanup_duplicates
            CleanupMode.LARGE -> R.string.cleanup_large
            CleanupMode.STATS -> R.string.cleanup_stats
        })
        val title = if (state.phase == CleanupPhase.COMPLETE) app.getString(R.string.cleanup_notice_complete, mode) else mode
        val builder = Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_photo_filter_vector)
            .setContentTitle(title)
            .setContentText(description(app, state))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setShowWhen(false)
            .setOngoing(state.phase.active)
            .setAutoCancel(!state.phase.active)
        if (state.phase.active) {
            builder.setProgress(state.total, state.done, state.total == 0 && state.phase == CleanupPhase.RUNNING)
        }
        if (state.phase == CleanupPhase.BACKGROUND) {
            builder.addAction(Notification.Action.Builder(null, app.getString(R.string.cleanup_notice_open), open).build())
        }
        for (action in CleanupAction.entries) {
            if (!state.accepts(state.id, action)) continue
            val label = when (action) {
                CleanupAction.PAUSE -> R.string.cleanup_pause
                CleanupAction.RESUME -> R.string.cleanup_resume
                CleanupAction.CANCEL -> android.R.string.cancel
            }
            // Extras are ignored when Android compares PendingIntents. Keep tasks distinct.
            val intent = Intent(app, CleanupActionReceiver::class.java).setAction(action.name).putExtra("task", state.id)
            val command = PendingIntent.getBroadcast(app, state.id.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(Notification.Action.Builder(null, app.getString(label), command).build())
        }
        return builder.build()
    }

    private fun description(app: Context, state: CleanupState): String = when (state.phase) {
        CleanupPhase.PAUSED -> app.getString(R.string.cleanup_notice_paused)
        CleanupPhase.BACKGROUND -> app.getString(R.string.cleanup_auto_pause)
        CleanupPhase.STOPPING -> app.getString(R.string.cleanup_stopping)
        CleanupPhase.RUNNING -> if (state.total == 0) app.getString(R.string.cleanup_sync)
            else app.getString(R.string.cleanup_progress, state.done, state.total)
        CleanupPhase.COMPLETE -> {
            val report = requireNotNull(state.report)
            when (state.mode) {
                CleanupMode.STATS -> requireNotNull(report.stats).total.let { app.getString(R.string.cleanup_total, it.count, it.bytes.formatSize()) }
                CleanupMode.LARGE -> app.getString(R.string.cleanup_notice_files, report.large.size, report.bytes.formatSize())
                CleanupMode.SIMILAR -> app.getString(R.string.similar_found, report.similar.size) +
                    if (report.limited) " · " + app.getString(R.string.similar_partial) else ""
                CleanupMode.DUPLICATES -> if (report.groups.isEmpty()) app.getString(R.string.cleanup_empty)
                    else app.getString(R.string.cleanup_summary, report.groups.size, report.bytes.formatSize())
            }
        }
        else -> app.getString(R.string.cleanup_failed)
    }
}
