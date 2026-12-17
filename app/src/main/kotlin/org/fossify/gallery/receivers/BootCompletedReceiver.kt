package org.fossify.gallery.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.fossify.gallery.jobs.NewPhotoFetcher

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Re-register the content trigger. Reconcile missed changes on the next gallery open.
        if (!NewPhotoFetcher.isScheduled(context)) NewPhotoFetcher.scheduleJob(context)
    }
}
