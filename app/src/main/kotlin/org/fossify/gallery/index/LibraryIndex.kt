package org.fossify.gallery.index

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong
import android.provider.MediaStore
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.FAVORITES
import org.fossify.commons.helpers.SORT_BY_DATE_TAKEN
import org.fossify.commons.helpers.SORT_DESCENDING
import org.fossify.commons.helpers.isRPlus
import org.fossify.gallery.extensions.*
import org.fossify.gallery.helpers.*
import org.fossify.gallery.models.Directory
import org.fossify.gallery.models.Medium
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

internal enum class ScanPhase { PREPARING, DISCOVERY, PROVIDER, BUILDING, UPDATING, VERIFYING, FAVORITES }

internal fun albumPhase(completed: Long, full: Boolean): ScanPhase = when {
    completed == 0L -> ScanPhase.BUILDING
    full -> ScanPhase.VERIFYING
    else -> ScanPhase.UPDATING
}

internal data class IndexProgress(
    val done: Int = 0, val total: Int = 0, val scanned: Int = 0,
    val phase: ScanPhase = ScanPhase.PREPARING
)
internal data class IndexInfo(val state: String, val bytes: Long, val folders: Int, val files: Int, val completed: Long)

internal val Context.libraryIndex: LibraryIndex get() = LibraryIndex.get(applicationContext)

internal class LibraryIndex private constructor(private val app: Context) {
    companion object {
        @Volatile private var instance: LibraryIndex? = null
        fun get(app: Context): LibraryIndex = instance ?: synchronized(this) {
            instance ?: LibraryIndex(app).also { instance = it }
        }
    }

    private val gate = ScanGate()
    private val requests = AtomicLong()
    private val connections = ReentrantReadWriteLock()
    val resetting get() = gate.isResetting
    val resetRecorded get() = gate.recorded
    private val dao get() = IndexDatabase.get(app).index()
    private val pending = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    @Volatile var progress: IndexProgress? = null
        private set

    fun changed(folder: String) {
        if (folder.startsWith("/") && folder != "/") synchronized(pending) { pending.add(folder) }
    }

    fun moved(oldPath: String, newPath: String) {
        changed(File(oldPath).parent.orEmpty())
        changed(File(newPath).parent.orEmpty())
        connections.read { dao.moveFile(oldPath, newPath) }
    }

    fun info(): IndexInfo = connections.read {
        val state = dao.state() ?: SyncState()
        val status = when {
            progress != null -> "running"
            state.status == "running" -> "paused"
            else -> state.status
        }
        IndexInfo(status, IndexDatabase.bytes(app), dao.albumCount(), dao.fileCount(), state.completed)
    }

    fun initialize(): Boolean {
        val replaced = gate.reset(
            remember = { IndexDatabase.requestReset(app) },
            replace = {
                connections.write {
                    IndexDatabase.recreate(app)
                    pending.clear()
                }
            }
        )
        if (!replaced) return false
        return !app.canReadIndex() || sync(MediaFetcher(app), ScanTrigger.RESET)
    }

    fun sync(
        fetcher: MediaFetcher,
        trigger: ScanTrigger,
        cancelled: () -> Boolean = { fetcher.shouldStop },
        imagesOnly: Boolean = false,
        videosOnly: Boolean = false,
        onChange: (String, Directory?) -> Unit = { _, _ -> }
    ): Boolean {
        val id = requests.incrementAndGet()
        val start = SystemClock.elapsedRealtime()
        Diagnostics.event("scan=$id request=$trigger")
        val ok = gate.scan(stop = fetcher::cancelScan) {
            Diagnostics.event("scan=$id enter waitMs=${SystemClock.elapsedRealtime() - start}")
            scan(id, fetcher, trigger, { fetcher.shouldStop || cancelled() }, imagesOnly, videosOnly, onChange)
        }
        Diagnostics.event("scan=$id end ok=$ok cancelled=${fetcher.shouldStop || cancelled()} elapsedMs=${SystemClock.elapsedRealtime() - start}")
        return ok
    }

    private fun scan(
        id: Long,
        fetcher: MediaFetcher,
        trigger: ScanTrigger,
        cancelled: () -> Boolean,
        imagesOnly: Boolean,
        videosOnly: Boolean,
        onChange: (String, Directory?) -> Unit
    ): Boolean {
        if (cancelled()) return false
        // A picker or restricted grant must not replace the user's full index with a subset.
        if (imagesOnly || videosOnly || !app.canReadIndex()) {
            return try {
                IndexScanner(app, dao, fetcher, cancelled, onChange) {}.scanSelection(imagesOnly, videosOnly)
            } catch (e: Exception) {
                Diagnostics.event("scan=$id selection failed", e)
                false
            }
        }
        var previous: SyncState? = null
        val requested = synchronized(pending) { pending.toSet().also { pending.clear() } }
        var success = false
        try {
            previous = dao.state() ?: SyncState()
            if (trigger == ScanTrigger.OBSERVER || trigger == ScanTrigger.JOB) {
                if (trigger.alreadyIndexed(previous, app.indexScope(), app.mediaGeneration(), requested.isNotEmpty())) {
                    Diagnostics.event("scan=$id unchanged notification")
                    if (trigger == ScanTrigger.OBSERVER) {
                        app.cachedDirectoriesSync(false, false).forEach { onChange(it.path, it) }
                    }
                    success = true
                    return true
                }
            }
            progress = IndexProgress()
            Diagnostics.event("scan=$id start dirty=${requested.size} sort=${app.config.directorySorting} direct=${app.directFiles()}")
            dao.putState(previous.copy(status = "running"))
            var lastEvent = 0L
            val scanner = IndexScanner(app, dao, fetcher, cancelled, onChange) { update ->
                val now = SystemClock.elapsedRealtime()
                if (progress?.phase != update.phase || now - lastEvent >= 5000 || update.total > 0 && update.done == update.total) {
                    Diagnostics.event("scan=$id $update")
                    lastEvent = now
                }
                progress = update
            }
            val full = trigger == ScanTrigger.RESET || trigger == ScanTrigger.VERIFY
            val next = scanner.scan(previous, full, requested, rediscover = trigger == ScanTrigger.PULL)
            if (next == null || cancelled()) {
                dao.putState(previous.copy(status = "paused"))
                return false
            }
            dao.putState(next)
            success = true
            return true
        } catch (e: Exception) {
            Diagnostics.event("scan=$id interrupted progress=$progress", e)
            val status = if (cancelled()) "paused" else "failed"
            previous?.let { runCatching { dao.putState(it.copy(status = status)) } }
            return false
        } finally {
            if (!success) pending.addAll(requested)
            progress = null
        }
    }

    fun cachedDirectories(): ArrayList<Directory>? = connections.read {
        if (!app.canReadIndex()) return null
        val state = dao.state() ?: return null
        if (state.completed == 0L || state.scope != app.indexScope()) return null
        dao.albums().filter { it.scope == state.scope }.mapTo(ArrayList()) { it.summary }
    }

    // Albums are committed independently. A background scan of other folders need not
    // delay opening favorites. Validate each source directory once, even during a scan.
    fun readFavorites(paths: Set<String>, cancelled: () -> Boolean, visible: (File) -> Boolean): FavoriteLookup? {
        if (!app.canReadIndex() || !app.directFiles()) return null
        if (paths.isEmpty() || resetting || app.config.fileLoadingPriority == PRIORITY_VALIDITY) {
            return FavoriteLookup(arrayListOf(), paths)
        }
        val start = SystemClock.elapsedRealtime()
        return try {
            val result = connections.read {
                val scope = app.indexScope()
                val albums = dao.albums().associateBy { it.folder }
                resolveFavorites(paths, cancelled, visible, { parent ->
                    val album = albums[parent]
                    album != null && album.scope == scope && parent !in pending && !app.isPathOnOTG(parent) &&
                        File(parent).let { dir -> dir.canRead() && reusableStamp(album.stamp, dir.lastModified(), true, false, false) }
                }, dao::favoriteFiles)
            }
            Diagnostics.event("favorites lookup total=${paths.size} indexed=${result.items.size} remaining=${result.remaining.size} " +
                "cancelled=${cancelled()} elapsedMs=${SystemClock.elapsedRealtime() - start}")
            result
        } catch (e: Exception) {
            Diagnostics.event("favorites index fallback", e)
            FavoriteLookup(arrayListOf(), paths)
        }
    }

    fun openPages(path: String): MediaPages? = connections.read {
        val config = app.config
        val sorting = config.getFolderSorting(path)
        if (sorting and SORT_BY_DATE_TAKEN == 0 || sorting and SORT_DESCENDING != 0 ||
            config.getFolderGrouping(path) and GROUP_BY_NONE == 0 && !config.scrollHorizontally ||
            !app.canReadIndex() || resetting || app.isPathOnOTG(path)) return null
        val source = dao
        val state = source.state() ?: return null
        val album = source.album(path) ?: return null
        val scope = app.indexScope()
        if (state.status != "ready" || state.scope != scope || album.scope != scope || album.stamp <= 0) return null
        TakenPages(path) { query ->
            connections.read page@{
                val direct = app.directFiles()
                val generation = app.mediaGeneration()
                if (resetting || !app.canReadIndex() || dao !== source || path in pending || source.state() != state ||
                    app.indexScope() != scope || (!direct && generation.isEmpty()) || generation != state.generation ||
                    direct && (!File(path).canRead() || File(path).lastModified() != album.stamp) ||
                    !path.shouldFolderBeVisible(if (config.temporarilyShowExcluded) hashSetOf() else config.excludedFolders,
                        config.includedFolders, config.shouldShowHidden, hashMapOf()) { _, _ -> }) return@page null
                val rows = source.page(query)
                if (source.state() != state || source.album(path)?.stamp != album.stamp) return@page null
                val favorites = app.favoritesDB.favoritesIn(rows.map { it.medium.path }).toHashSet()
                rows.onEach { it.medium.isFavorite = it.medium.path in favorites }
            }
        }
    }

    // An empty result and an index miss have different meanings. Never serve another permission scope.
    fun read(path: String, all: Boolean, fresh: Boolean): ArrayList<Medium>? = try {
        connections.read { readSnapshot(path, all, fresh) }
    } catch (e: Exception) {
        Diagnostics.event("index read fallback", e)
        null
    }

    private fun readSnapshot(path: String, all: Boolean, fresh: Boolean): ArrayList<Medium>? {
        if (!app.canReadIndex() || path == RECYCLE_BIN || path == FAVORITES) return null
        val scope = app.indexScope()
        val state = dao.state() ?: return null
        val config = app.config
        val direct = app.directFiles()
        val generation by lazy { app.mediaGeneration() }
        if (fresh && (state.status != "ready" || ((!direct && generation.isEmpty()) || generation != state.generation))) {
            return null
        }
        val albums = if (all) {
            if (state.scope != scope || state.completed == 0L) return null
            dao.albums().filterNot { config.isFolderProtected(it.folder) }
        } else {
            listOf(dao.album(path) ?: return null)
        }
        val favorites = app.getFavoritePaths().toHashSet()
        val result = ArrayList<Medium>()
        val hidden = HashMap<String, Boolean>()
        val excluded = if (config.temporarilyShowExcluded) hashSetOf() else config.excludedFolders
        val included = config.includedFolders
        val showHidden = config.shouldShowHidden
        val visible = ArrayList<String>()
        for (album in albums) {
            if (all && !album.folder.shouldFolderBeVisible(excluded, included, showHidden, hidden) { key, value ->
                    hidden[key] = value
                }) continue
            visible.add(album.folder)
            if (album.scope != scope || album.stamp < 0 || album.folder in pending || app.isPathOnOTG(album.folder)) return null
            if (fresh && direct && !reusableStamp(
                    album.stamp, File(album.folder).lastModified(), true, false, false
                )) return null
        }
        visible.chunked(400).forEach { folders ->
            dao.filesIn(folders).forEach { row ->
                row.medium.isFavorite = row.medium.path in favorites
                result.add(row.medium)
            }
        }
        return result
    }
}

internal fun Context.directFiles() = !isRPlus() || isExternalStorageManager()

internal fun Context.canReadIndex(): Boolean {
    if (isRPlus() && isExternalStorageManager()) return true
    if (Build.VERSION.SDK_INT < 33) {
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
    // A selected-photos grant can change while the app is stopped.
    return checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED &&
        checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
}

internal fun Context.indexScope(): String {
    val c = config
    return listOf(
        c.filterMedia, c.shouldShowHidden, c.temporarilyShowExcluded, c.fileLoadingPriority,
        c.includedFolders.sorted(), c.excludedFolders.sorted(), c.showThumbnailVideoDuration,
        directFiles(), canReadIndex()
    ).joinToString("|").let { value ->
        java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

internal fun Context.mediaGeneration(): String {
    if (Build.VERSION.SDK_INT < 30) return ""
    return runCatching {
        MediaStore.getExternalVolumeNames(this).sorted().joinToString("|") { volume ->
            "$volume:${MediaStore.getVersion(this, volume)}:${MediaStore.getGeneration(this, volume)}"
        }
    }.getOrDefault("")
}
