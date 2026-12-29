package org.fossify.gallery.asynctasks

import android.content.Context
import android.os.AsyncTask
import android.os.SystemClock
import org.fossify.commons.helpers.FAVORITES
import org.fossify.commons.helpers.SORT_BY_DATE_MODIFIED
import org.fossify.commons.helpers.SORT_BY_DATE_TAKEN
import org.fossify.commons.helpers.SORT_BY_RANDOM
import org.fossify.commons.helpers.SORT_BY_SIZE
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.getFavoritePaths
import org.fossify.gallery.helpers.*
import org.fossify.gallery.index.libraryIndex
import org.fossify.gallery.index.ScanTrigger
import org.fossify.gallery.index.Diagnostics
import org.fossify.gallery.index.canReadIndex
import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem

class GetMediaAsynctask(
    val context: Context, val mPath: String, val isPickImage: Boolean = false, val isPickVideo: Boolean = false,
    val showAll: Boolean, val refreshIndex: Boolean = false,
    val fromNotification: Boolean = false, val manual: Boolean = false, val favoritesOnly: Boolean = false,
    val previousOrder: List<ThumbnailItem> = emptyList(),
    val callback: (media: ArrayList<ThumbnailItem>) -> Unit
) :
    AsyncTask<Void, Void, ArrayList<ThumbnailItem>>() {
    private val mediaFetcher = MediaFetcher(context)

    var onFavoritePreview: ((ArrayList<ThumbnailItem>) -> Unit)? = null

    var fromIndex = false
        private set

    var failed = false
        private set

    override fun doInBackground(vararg params: Void): ArrayList<ThumbnailItem> = try {
        loadMedia()
    } catch (e: Exception) {
        failed = true
        if (!isCancelled) Diagnostics.event("media load failed", e)
        arrayListOf()
    }

    private fun loadMedia(): ArrayList<ThumbnailItem> {
        val pathToUse = if (showAll) SHOW_ALL else mPath
        val folderGrouping = context.config.getFolderGrouping(pathToUse)
        val folderSorting = context.config.getFolderSorting(pathToUse)
        if (mPath != FAVORITES && !isPickImage && !isPickVideo && context.canReadIndex()) {
            if (refreshIndex && showAll) {
                val trigger = when {
                    manual -> ScanTrigger.PULL
                    fromNotification -> ScanTrigger.OBSERVER
                    else -> ScanTrigger.ALL_MEDIA
                }
                context.libraryIndex.sync(mediaFetcher, trigger)
            }
            if (isCancelled || mediaFetcher.shouldStop) {
                failed = true
                return arrayListOf()
            }
            context.libraryIndex.read(mPath, showAll, fresh = true)?.let { items ->
                fromIndex = true
                if (!favoritesOnly) mediaFetcher.sortMedia(items, folderSorting)
                return prepareMedia(items, pathToUse, folderSorting)
            }
        }
        val getProperDateTaken = folderSorting and SORT_BY_DATE_TAKEN != 0 ||
            folderGrouping and GROUP_BY_DATE_TAKEN_DAILY != 0 ||
            folderGrouping and GROUP_BY_DATE_TAKEN_MONTHLY != 0

        val getProperLastModified = folderSorting and SORT_BY_DATE_MODIFIED != 0 ||
            folderGrouping and GROUP_BY_LAST_MODIFIED_DAILY != 0 ||
            folderGrouping and GROUP_BY_LAST_MODIFIED_MONTHLY != 0

        val getProperFileSize = folderSorting and SORT_BY_SIZE != 0
        val favoritePaths = context.getFavoritePaths().toSet()
        if (!showAll && mPath == FAVORITES && !isPickImage && !isPickVideo) {
            val start = SystemClock.elapsedRealtime()
            Diagnostics.event("favorites album start total=${favoritePaths.size}")
            val indexed = mediaFetcher.indexedFavorites(
                favoritePaths, { isCancelled || mediaFetcher.shouldStop },
                preview = onFavoritePreview?.let { show -> { items -> show(mediaFetcher.groupMedia(items, FAVORITES)) } }
            ) {
                if (getProperDateTaken) mediaFetcher.getDateTakens() else mediaFetcher.getFolderDateTakens(FAVORITES)
            }
            if (isCancelled || mediaFetcher.shouldStop) return arrayListOf()
            if (indexed != null) {
                fromIndex = true
                val media = mediaFetcher.groupMedia(indexed, FAVORITES)
                Diagnostics.event("favorites album loaded files=${indexed.size} elapsedMs=${SystemClock.elapsedRealtime() - start}")
                return media
            }
        }
        val getVideoDurations = context.config.showThumbnailVideoDuration
        val lastModifieds = if (getProperLastModified) mediaFetcher.getLastModifieds() else HashMap()
        val dateTakens = if (getProperDateTaken) mediaFetcher.getDateTakens() else HashMap()

        val media = if (showAll) {
            val foldersToScan = mediaFetcher.getFoldersToScan().filter { it != RECYCLE_BIN && it != FAVORITES && !context.config.isFolderProtected(it) }
            val media = ArrayList<Medium>()
            val android11Files = mediaFetcher.getAndroid11FolderMedia(
                isPickImage, isPickVideo, favoritePaths, false, getProperDateTaken, dateTakens
            )
            foldersToScan.forEach {
                val newMedia = mediaFetcher.getFilesFrom(
                    it, isPickImage, isPickVideo, getProperDateTaken, getProperLastModified, getProperFileSize,
                    favoritePaths, getVideoDurations, lastModifieds, dateTakens, android11Files
                )
                media.addAll(newMedia)
            }

            mediaFetcher.sortMedia(media, context.config.getFolderSorting(SHOW_ALL))
            media
        } else {
            mediaFetcher.getFilesFrom(
                mPath, isPickImage, isPickVideo, getProperDateTaken, getProperLastModified, getProperFileSize, favoritePaths,
                getVideoDurations, lastModifieds, dateTakens, null
            )
        }

        return prepareMedia(media, pathToUse, folderSorting)
    }

    private fun prepareMedia(media: ArrayList<Medium>, path: String, sorting: Int): ArrayList<ThumbnailItem> {
        if (favoritesOnly) {
            media.retainAlbumFavorites(path)
            if (sorting and SORT_BY_RANDOM != 0 && previousOrder.isNotEmpty()) {
                media.preserveAlbumOrder(previousOrder)
            } else {
                // Match the path-ordered input of paged favorites for ties in the requested sort.
                if (sorting and SORT_BY_RANDOM == 0) media.sortBy { it.path }
                mediaFetcher.sortMedia(media, sorting)
            }
        }
        return mediaFetcher.groupMedia(media, path)
    }

    override fun onPostExecute(media: ArrayList<ThumbnailItem>) {
        super.onPostExecute(media)
        callback(media)
    }

    fun stopFetching() {
        mediaFetcher.cancelScan()
        cancel(true)
    }
}
