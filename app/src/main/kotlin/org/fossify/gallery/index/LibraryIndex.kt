package org.fossify.gallery.index

import android.Manifest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong
import android.provider.MediaStore
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.FAVORITES
import org.fossify.commons.helpers.SORT_BY_DATE_TAKEN
import org.fossify.commons.helpers.SORT_BY_DATE_MODIFIED
import org.fossify.commons.helpers.SORT_DESCENDING
import org.fossify.commons.helpers.SORT_BY_RANDOM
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
    val cleanupLocked get() = gate.cleanupLocked
    fun beginCleanup() = gate.beginCleanup()

    private val refreshed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val afterCleanup = refreshed.asSharedFlow()
    fun deferRefresh(verify: Boolean = false) = gate.deferRefresh(verify)

    fun endCleanup() {
        val deferred = gate.endCleanup()
        // Rediscover new media even if no observer was registered while the user was away.
        org.fossify.commons.helpers.ensureBackgroundThread {
            if (app.canReadIndex() && sync(MediaFetcher(app), deferred ?: ScanTrigger.PULL) && deferred != null) {
                refreshed.tryEmit(Unit)
            }
        }
    }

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
        // An external move can still finish after the UI has been locked. Keep both dirty paths.
        gate.scan(stop = {}) {
            connections.read { dao.moveFile(oldPath, newPath) }
            true
        }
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
        // All-media paging can proceed against the frozen index. Directory callers must keep
        // their cached rows when no onChange callbacks are delivered.
        if (trigger != ScanTrigger.CLEANUP && cleanupLocked) {
            if (trigger == ScanTrigger.ALL_MEDIA) return true
            if (trigger == ScanTrigger.OPEN || deferRefresh(trigger == ScanTrigger.VERIFY)) return false
        }
        val ok = gate.scan(stop = fetcher::cancelScan, cleanup = trigger == ScanTrigger.CLEANUP, cancelled = cancelled) {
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

    // Release the database lock between pages and before hashing any file.
    fun <T> storageRead(block: (IndexDao) -> T): T = connections.read {
        check(!resetting && app.canReadIndex())
        block(dao)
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

    fun openPages(path: String, all: Boolean, favoritesOnly: Boolean, cancelled: () -> Boolean): SeekablePages? = connections.read {
        val key = if (all) SHOW_ALL else path
        val favorites = path == FAVORITES || favoritesOnly
        val config = app.config
        val sorting = config.getFolderSorting(key)
        val grouping = config.getFolderGrouping(key).let {
            if (config.scrollHorizontally || it and GROUP_BY_NONE != 0) GROUP_BY_NONE else it
        }
        if (sorting and SORT_BY_RANDOM != 0 || !app.canReadIndex() || resetting || path == RECYCLE_BIN ||
            favorites && (!app.directFiles() || config.fileLoadingPriority == PRIORITY_VALIDITY)) return null
        val source = dao
        val revision = source.orders.revision
        val state = source.state() ?: return null
        val scope = app.indexScope()
        val direct = app.directFiles()
        val single = !all && path != FAVORITES
        if (state.status != "ready" || state.scope != scope || state.completed == 0L) return null

        fun valid(): Boolean {
            if (cancelled() || resetting || !app.canReadIndex() || dao !== source || source.orders.revision != revision ||
                source.state() != state ||
                app.indexScope() != scope) return false
            val generation = app.mediaGeneration()
            return (direct || generation.isNotEmpty()) && generation == state.generation
        }

        if (!valid()) return null
        val albums = if (single) listOf(source.album(path) ?: return null) else source.albums()
        val stamps = HashMap<String, Long>()
        val excluded = if (config.temporarilyShowExcluded) hashSetOf() else config.excludedFolders
        val included = config.includedFolders
        val showHidden = config.shouldShowHidden
        fun visible(folder: String, hidden: HashMap<String, Boolean>): Boolean =
            (single || !config.isFolderProtected(folder)) &&
                folder.shouldFolderBeVisible(excluded, included, showHidden, hidden) { k, v -> hidden[k] = v }

        fun reusable(folder: String, stamp: Long): Boolean {
            if (folder in pending || app.isPathOnOTG(folder) || stamp <= 0) return false
            val dir = File(folder)
            return !direct || dir.canRead() && dir.lastModified() == stamp
        }

        val hidden = hashMapOf<String, Boolean>()
        for (album in albums) {
            if (cancelled()) return null
            if (!favorites && !visible(album.folder, hidden)) continue
            if (album.scope != scope || !favorites && !reusable(album.folder, album.stamp)) {
                if (favorites) continue
                return null
            }
            stamps[album.folder] = album.stamp
        }
        if (stamps.isEmpty()) return null

        // Validate each folder represented by this page, including ancestors whose
        // .nomedia status can change without affecting the leaf timestamp.
        fun readPage(query: () -> List<FileRow>): List<FileRow>? = connections.read page@{
            if (!valid()) return@page null
            val rows = query()
            val cache = hashMapOf<String, Boolean>()
            for (folder in rows.mapTo(hashSetOf()) { it.folder }) {
                if (!visible(folder, cache) || !reusable(folder, stamps[folder] ?: return@page null)) return@page null
            }
            if (source.state() != state || resetting || cancelled()) return@page null
            val paths = app.favoritesDB.favoritesIn(rows.map { it.medium.path }).toHashSet()
            if (favorites && rows.any { it.medium.path !in paths || !showHidden && it.medium.isHidden() }) return@page null
            rows.onEach { it.medium.isFavorite = it.medium.path in paths }
        }

        if (single && !favoritesOnly && grouping == GROUP_BY_NONE) {
            val descending = sorting and SORT_DESCENDING != 0
            val dates = when {
                sorting and SORT_BY_DATE_TAKEN != 0 -> if (descending) DateOrder.TAKEN_DESC else DateOrder.TAKEN
                sorting and SORT_BY_DATE_MODIFIED != 0 -> if (descending) DateOrder.MODIFIED_DESC else DateOrder.MODIFIED
                else -> null
            }
            if (dates != null) return DatePages(path, dates) { query -> readPage { source.page(query) } }
        }

        val start = SystemClock.elapsedRealtime()
        val paths = when {
            favoritesOnly -> app.favoritesDB.getAllFavoritePaths().filter { it.isDirectChildOf(path) }
            favorites -> app.favoritesDB.getAllFavoritePaths()
            else -> albums.map { it.folder }.filter { it in stamps }
        }
        if (favoritesOnly && paths.isEmpty()) {
            return OrderedPages(GridSequence(longArrayOf(), emptyMap()), { key, _ -> key }) { emptyList() }
        }
        if (favorites) {
            // Check every parent even on reuse. Ancestor visibility can change outside Room.
            val checked = hashSetOf<String>()
            for (favorite in paths) {
                if (cancelled()) return null
                val file = File(favorite)
                val folder = file.parent ?: return null
                if (!showHidden && file.name.startsWith('.')) return null
                if (checked.add(folder) && (!visible(folder, hidden) ||
                        !reusable(folder, stamps[folder] ?: return null))) return null
            }
        }
        val orderKey = OrderKey(scope, state.generation, favorites, paths, sorting, grouping)
        var reused = true
        val sequence = source.orders.resolve(revision, orderKey) {
            reused = false
            val order = GridOrder(sorting, grouping)
            val projection = arrayListOf<OrderRow>()
            for (batch in paths.asSequence().chunked(400)) {
                if (cancelled() || resetting) return@resolve null
                val rows = source.orderRows(order.query(batch, favorites))
                // Partial matches still need the offline-file verification path.
                if (favorites && rows.size != batch.size) return@resolve null
                projection.addAll(rows)
            }
            if (projection.isEmpty() || !valid()) return@resolve null
            order.arrange(projection)
        } ?: return null
        if (!valid()) return null
        Diagnostics.event("grid order reused=$reused rows=${sequence.ids.size} groups=${sequence.sections.size} " +
            "elapsedMs=${SystemClock.elapsedRealtime() - start}")
        val title = MediaFetcher(app).sectionTitle(grouping)
        OrderedPages(sequence, title) { ids -> readPage { source.pageByKeys(ids) } }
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
            if (!album.folder.shouldFolderBeVisible(excluded, included, showHidden, hidden) { key, value ->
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

internal fun Context.indexScope(persistentOnly: Boolean = false): String {
    val c = config
    return listOf(
        c.filterMedia, if (persistentOnly) c.showHiddenMedia else c.shouldShowHidden,
        !persistentOnly && c.temporarilyShowExcluded, c.fileLoadingPriority,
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
