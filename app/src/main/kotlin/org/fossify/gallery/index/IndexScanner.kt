package org.fossify.gallery.index

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.FAVORITES
import org.fossify.commons.helpers.SORT_BY_DATE_MODIFIED
import org.fossify.commons.helpers.SORT_BY_DATE_TAKEN
import org.fossify.gallery.R
import org.fossify.gallery.extensions.*
import org.fossify.gallery.helpers.*
import org.fossify.gallery.models.Directory
import java.io.File

internal class IndexScanner(
    private val app: Context,
    private val dao: IndexDao,
    private val fetcher: MediaFetcher,
    private val cancelled: () -> Boolean,
    private val onChange: (String, Directory?) -> Unit,
    private val progress: (IndexProgress) -> Unit
) {
    private val config = app.config
    private val scope = app.indexScope()
    private val direct = app.directFiles()
    private val noMedia = app.getNoMediaFoldersSync(fetcher.cancellation)
    private val excluded = if (config.temporarilyShowExcluded) hashSetOf() else config.excludedFolders
    private val included = config.includedFolders
    private val favorites = app.getFavoritePaths().toSet()
    private val covers = config.parseAlbumCovers()
    private val hiddenLabel = app.getString(R.string.hidden)
    private val hiddenCache = noMedia.associateTo(HashMap()) { "$it/.nomedia" to true }

    private fun visible(path: String): Boolean =
        path.shouldFolderBeVisible(excluded, included, config.shouldShowHidden, hiddenCache) { key, value ->
            hiddenCache[key] = value
        }

    fun scanSelection(imagesOnly: Boolean, videosOnly: Boolean): Boolean {
        val folders = fetcher.getFoldersToScan(noMedia)
        val dates = fetcher.getDateTakens()
        val modified = if (direct) fetcher.getLastModifieds() else emptyMap()
        val provider = fetcher.getAndroid11FolderMedia(imagesOnly, videosOnly, favorites, false, true, dates)
        for (folder in directoryScanOrder(folders, emptySet(), config.showRecycleBinAtFolders)) {
            if (cancelled()) return false
            val items = fetcher.getFilesFrom(
                folder, imagesOnly, videosOnly, true, true, true, favorites, false, modified, dates, provider
            )
            onChange(folder, if (items.isEmpty()) null else
                app.createDirectoryFromMedia(folder, items, covers, hiddenLabel, included, true, noMedia))
        }
        return !cancelled()
    }

    private fun discoverTree(force: Boolean): TreeUpdate {
        val showHidden = config.shouldShowHidden
        val roots = included.filterTo(linkedSetOf()) { !app.isPathOnOTG(it) }
        if (direct) {
            roots.add(config.internalStoragePath)
            app.sdCardPath.takeIf { it.isNotEmpty() }?.let(roots::add)
        }
        val tree = inspectTree(
            roots.filter { it.startsWith("/") && it != "/" }, dao.branches(), force, cancelled,
            allowed = { path ->
                !path.contains("/Android/data/") && !path.contains("/Android/obb/") &&
                    !path.endsWith("/Android/data") && !path.endsWith("/Android/obb") &&
                    (showHidden || path.isThisOrParentIncluded(included) ||
                        !path.contains("/.") && !File(path, ".nomedia").exists()) &&
                    (!path.isThisOrParentExcluded(excluded) || path.isThisOrParentIncluded(included))
            },
            onVisited = { count -> progress(IndexProgress(done = count, phase = ScanPhase.DISCOVERY)) },
            isMedia = { it.isMediaFile() }
        )
        if (!cancelled() && (tree.changed.isNotEmpty() || tree.removed.isNotEmpty())) {
            IndexDatabase.get(app).runInTransaction {
                dao.saveBranches(tree.changed)
                tree.removed.chunked(500).forEach { dao.removeBranches(it) }
            }
        }
        return tree
    }

    // A provider reset invalidates its generation counter. Directories also have their own
    // timestamps, so deletions and changes under .nomedia do not depend on provider events.
    private fun modifiedParents(previous: String, current: String): Set<String>? {
        if (previous.isEmpty() || current.isEmpty() || Build.VERSION.SDK_INT < 30) return null
        if (previous == current) return emptySet()
        val old = previous.split('|').associate { it.substringBefore(':') to it }
        if (old.keys != current.split('|').mapTo(hashSetOf()) { it.substringBefore(':') }) return null
        val result = hashSetOf<String>()
        for (token in current.split('|')) {
            val volume = token.substringBefore(':')
            val prior = old[volume] ?: return null
            if (prior == token) continue
            if (prior.substringBeforeLast(':') != token.substringBeforeLast(':')) return null
            val since = prior.substringAfterLast(':').toLongOrNull() ?: return null
            if (since > token.substringAfterLast(':').toLong()) return null
            val uri = MediaStore.Files.getContentUri(volume)
            app.contentResolver.query(
                uri, arrayOf(MediaStore.MediaColumns.DATA),
                "${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?", arrayOf(since.toString()), null, fetcher.cancellation
            )?.use { cursor ->
                while (!cancelled() && cursor.moveToNext()) {
                    cursor.getString(0)?.let { File(it).parent?.let(result::add) }
                }
            } ?: return null
        }
        return result
    }

    fun scan(previous: SyncState, full: Boolean, dirty: Set<String>, rediscover: Boolean): SyncState? {
        val generation = app.mediaGeneration()
        val previousAlbums = dao.albums().associateBy { it.folder }
        progress(IndexProgress(phase = ScanPhase.DISCOVERY))
        val tree = discoverTree(full || scope != previous.scope)
        if (cancelled()) return null
        progress(IndexProgress(phase = ScanPhase.PROVIDER))
        val sameProvider = generation.isNotEmpty() && generation == previous.generation && app.canReadIndex()
        val changed = if (direct && !full) runCatching { modifiedParents(previous.generation, generation) }.getOrNull() else null
        val canReuseDiscovery = !rediscover && !full && (sameProvider || changed != null) &&
            scope == previous.scope && previous.status == "ready"
        val candidates = linkedSetOf<String>()
        if (!canReuseDiscovery) {
            candidates.addAll(fetcher.getFoldersToScan(noMedia, tree.mediaFolders))
        }
        candidates.addAll(tree.mediaFolders.filter(::visible))
        dirty.filterTo(candidates) { it.startsWith("/") && visible(it) }
        previousAlbums.keys.filterTo(candidates) { visible(it) }
        changed?.filterTo(candidates) { it.startsWith("/") && visible(it) }
        val paths = directoryScanOrder(candidates.toList(), previousAlbums.keys.intersect(candidates), config.showRecycleBinAtFolders)
        Diagnostics.event("discovery reuse=$canReuseDiscovery sameProvider=$sameProvider changed=${changed?.size} " +
            "branches=${tree.changed.size} inaccessible=${tree.unavailable.size} folders=${paths.size}")
        val total = paths.size
        val phase = albumPhase(previous.completed, full)
        var scanned = 0
        var current = IndexProgress()
        fun <T> providerQuery(query: () -> T) = lazy {
            progress(IndexProgress(phase = ScanPhase.PROVIDER))
            query().also { progress(current) }
        }
        val dates by providerQuery { fetcher.getDateTakens() }
        val modified by providerQuery { fetcher.getLastModifieds() }
        val providerFiles by providerQuery {
            fetcher.getAndroid11FolderMedia(false, false, favorites, false, true, dates)
        }
        val favoriteDates by lazy {
            val result = HashMap<String, Long>()
            favorites.chunked(500).forEach { paths ->
                dao.favoriteDates(paths).forEach { result[it.full_path] = it.date_taken }
            }
            result.putAll(fetcher.getFolderDateTakens(FAVORITES))
            result
        }
        val coversKey = config.albumCovers.hashCode()
        val folderSort = config.directorySorting
        val byDate = folderSort and (SORT_BY_DATE_MODIFIED or SORT_BY_DATE_TAKEN) != 0
        val ascending = folderSort.isSortingAscending()
        val dateMode = if (ascending) "min" else "max"
        val bounds by lazy { dao.folderDates().associateBy { it.folder } }
        for ((index, folder) in paths.withIndex()) {
            if (cancelled()) return null
            current = if (folder == FAVORITES && favorites.isNotEmpty()) {
                IndexProgress(total = favorites.size, phase = ScanPhase.FAVORITES)
            } else {
                IndexProgress(index, total, scanned, phase)
            }
            progress(current)
            val virtual = folder == FAVORITES || folder == RECYCLE_BIN
            val old = previousAlbums[folder]
            val stamp = if (direct) File(folder).lastModified() else 1L
            val sorting = config.getFolderSorting(folder)
            val presentation = "$dateMode|$sorting|${config.getFolderGrouping(folder)}|$coversKey"
            val providerDirty = if (direct) {
                changed?.contains(folder) ?: (generation.isNotEmpty() && !sameProvider && previous.completed > 0)
            } else !sameProvider
            val reusable = !virtual && old != null && !app.isPathOnOTG(folder) &&
                reusableStamp(old.stamp, stamp, old.scope == scope, providerDirty || folder in dirty, full)
            // Album ordering does not change the cover or the order of media inside the album.
            if (reusable && old != null && old.presentation.substringAfter('|') == presentation.substringAfter('|')) {
                val summary = if (byDate && old.presentation != presentation) {
                    val updated = bounds[folder]?.applyTo(old.summary, ascending) ?: old.summary
                    dao.putAlbum(old.copy(presentation = presentation, summary = updated))
                    updated
                } else old.summary
                onChange(folder, summary)
                continue
            }

            val items = if (reusable) {
                dao.files(folder).mapTo(ArrayList()) { it.medium }.also { fetcher.sortMedia(it, sorting) }
            } else {
                scanned++
                val local = direct && !virtual && !full && previous.completed > 0 && (sameProvider || changed != null)
                val checked: (Int) -> Unit = { count -> progress(IndexProgress(count, favorites.size, phase = ScanPhase.FAVORITES)) }
                val indexed = if (folder == FAVORITES && direct && !full) {
                    fetcher.indexedFavorites(favorites, cancelled, checked) { favoriteDates }
                } else null
                indexed ?: fetcher.getFilesFrom(
                    folder, false, false, true, true, true, favorites, config.showThumbnailVideoDuration,
                    if (local) fetcher.getFolderLastModifieds(folder) else if (virtual || !direct) emptyMap() else modified,
                    when {
                        folder == RECYCLE_BIN || folder == FAVORITES && favorites.isEmpty() -> emptyMap()
                        folder == FAVORITES && !full -> favoriteDates
                        local -> fetcher.getFolderDateTakens(folder)
                        else -> dates
                    },
                    when {
                        direct || folder == RECYCLE_BIN -> null
                        folder == FAVORITES && sameProvider && !full -> hashMapOf()
                        folder == FAVORITES && favorites.isEmpty() -> null
                        else -> providerFiles
                    },
                    onFavoriteChecked = checked
                )
            }
            if (cancelled()) return null
            if (items.isEmpty()) {
                if (folder == config.tempFolderPath) continue
                if (direct && !virtual && (File(folder).let { it.exists() && !it.canRead() } ||
                        tree.unavailable.any { folder == it || folder.startsWith("$it/") })) {
                    onChange(folder, null)
                    continue
                }
                if (old != null) dao.remove(folder)
                if (old != null || virtual) app.directoryDB.deleteDirPath(folder)
                onChange(folder, null)
                continue
            }
            val summary = app.createDirectoryFromMedia(folder, items, covers, hiddenLabel, included, true, noMedia)
            if (!virtual) {
                val row = AlbumRow(folder, File(folder).parent.orEmpty(), stamp, scope, presentation, summary)
                if (reusable) dao.putAlbum(row) else {
                    // Preserve the legacy data used by editing, widgets and recycle-bin operations.
                    if (old != null) app.pruneMissingMedia(dao.keys(folder).asSequence().map { it.full_path }, items)
                    app.mediaDB.insertAll(items)
                    dao.replace(row, items)
                }
            }
            app.directoryDB.insert(summary)
            onChange(folder, summary)
        }
        if (cancelled() || scope != app.indexScope()) return null
        for (folder in previousAlbums.keys - candidates) {
            dao.remove(folder)
            onChange(folder, null)
        }
        progress(IndexProgress(total, total, scanned, phase))
        return SyncState(
            completed = System.currentTimeMillis(), scope = scope, generation = generation, status = "ready"
        )
    }
}
