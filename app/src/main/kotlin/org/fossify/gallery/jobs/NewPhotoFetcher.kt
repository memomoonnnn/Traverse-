package org.fossify.gallery.jobs

import android.app.job.JobInfo
import android.app.job.JobInfo.TriggerContentUri
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore.Images
import android.provider.MediaStore.Video
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.gallery.helpers.MediaFetcher
import org.fossify.gallery.index.canReadIndex
import org.fossify.gallery.index.ScanTrigger
import org.fossify.gallery.index.libraryIndex

// based on https://developer.android.com/reference/android/app/job/JobInfo.Builder.html#addTriggerContentUri(android.app.job.JobInfo.TriggerContentUri)
class NewPhotoFetcher : JobService() {
    companion object {
        const val PHOTO_VIDEO_CONTENT_JOB = 1
        fun scheduleJob(context: Context) {
            val componentName = ComponentName(context, NewPhotoFetcher::class.java)
            val photoUri = Images.Media.EXTERNAL_CONTENT_URI
            val videoUri = Video.Media.EXTERNAL_CONTENT_URI
            JobInfo.Builder(PHOTO_VIDEO_CONTENT_JOB, componentName).apply {
                addTriggerContentUri(TriggerContentUri(photoUri, TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                addTriggerContentUri(TriggerContentUri(videoUri, TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))

                try {
                    context.getSystemService(JobScheduler::class.java)?.schedule(build())
                } catch (ignored: Exception) {
                }
            }
        }

        fun isScheduled(context: Context): Boolean {
            val jobScheduler = context.getSystemService(JobScheduler::class.java)
            val jobs = jobScheduler.allPendingJobs
            return jobs.any { it.id == PHOTO_VIDEO_CONTENT_JOB }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var running: MediaFetcher? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        val fetcher = MediaFetcher(app)
        running = fetcher
        ensureBackgroundThread {
            try {
                if (app.canReadIndex()) app.libraryIndex.sync(fetcher, ScanTrigger.JOB)
            } finally {
                handler.post {
                    if (running === fetcher) {
                        running = null
                        jobFinished(params, false)
                        scheduleJob(app)
                    }
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.shouldStop = true
        running = null
        return true
    }
}
