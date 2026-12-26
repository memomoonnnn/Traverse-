package org.fossify.gallery.index

import android.content.Context
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import org.fossify.commons.extensions.isPathOnOTG
import org.fossify.commons.extensions.recycleBinPath
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.favoritesDB
import org.fossify.gallery.extensions.getNoMediaFoldersSync
import org.fossify.gallery.extensions.shouldFolderBeVisible
import org.fossify.gallery.helpers.MediaFetcher
import java.io.File

internal fun stamp(file: File): FileStamp? = try {
    val stat = Os.lstat(file.path)
    if (!OsConstants.S_ISREG(stat.st_mode) || !file.canRead()) null else {
        val changed = if (Build.VERSION.SDK_INT >= 27) {
            stat.st_ctim.tv_sec * 1_000_000_000L + stat.st_ctim.tv_nsec
        } else stat.st_ctime
        FileStamp(stat.st_size, file.lastModified(), changed, stat.st_dev, stat.st_ino)
    }
} catch (_: ErrnoException) {
    null
} catch (_: SecurityException) {
    null
}

internal class StorageVisibility(private val app: Context) {
    private val config = app.config
    private val hidden = if (app.directFiles()) hashMapOf() else app.getNoMediaFoldersSync().associateTo(hashMapOf()) { "$it/.nomedia" to true }
    private val included = config.includedFolders
    private val excluded = config.excludedFolders
    private val bin = app.recycleBinPath
    private val showHidden = config.showHiddenMedia

    // Temporary unlocks can expire while a scan is running. Only use persistent visibility.
    fun folder(path: String): Boolean {
        if (!path.startsWith('/') || path == bin || path.startsWith("$bin/") || app.isPathOnOTG(path)) return false
        var parent: File? = File(path)
        while (parent != null) {
            if (config.isFolderProtected(parent.path)) return false
            parent = parent.parentFile
        }
        return path.shouldFolderBeVisible(excluded, included, showHidden, hidden) { key, value -> hidden[key] = value }
    }

    fun file(file: File) = (showHidden || !file.name.startsWith('.')) && file.parent?.let(::folder) == true
}

internal class StorageScan(
    private val app: Context,
    private val cancelled: () -> Boolean,
    private val progress: (Int, Int) -> Unit
) {
    private val index = app.libraryIndex
    private lateinit var scope: String
    private val access = app.indexScope(persistentOnly = true)
    private val visibility = StorageVisibility(app)
    private val allowed = hashMapOf<String, Boolean>()
    private val favorites by lazy { app.favoritesDB.getAllFavoritePaths().toHashSet() }
    private lateinit var source: IndexDao
    private var revision = 0L
    private var done = 0
    private var total = 0
    val albumTotals = hashMapOf<String, Int>()
    var skipped = 0
        private set

    fun prepare() {
        check(app.canReadIndex() && index.sync(MediaFetcher(app), ScanTrigger.CLEANUP, cancelled))
        index.storageRead {
            val state = it.state()
            check(state?.status == "ready" && state.scope == app.indexScope())
            scope = state.scope
            source = it
            revision = it.orders.revision
            total = it.fileCount()
        }
    }

    private fun checkActive() {
        if (cancelled()) throw java.util.concurrent.CancellationException()
        check(!index.resetting && source.orders.revision == revision)
    }

    private fun <T> read(query: (IndexDao) -> T): T = index.storageRead {
        check(it === source && it.orders.revision == revision)
        query(it)
    }

    private fun rows(minimum: Long, excluded: Set<String> = emptySet()): Sequence<StorageRow> = sequence {
        val hidden = app.config.showHiddenMedia
        var size = Long.MAX_VALUE
        var key = Long.MAX_VALUE
        do {
            checkActive()
            check(app.indexScope(persistentOnly = true) == access)
            val page = read { it.storagePage(size, key, minimum, 400) }
            for (row in page) {
                checkActive()
                if (row.folder in excluded) continue
                progress(++done, total)
                if (allowed.getOrPut(row.folder) {
                        read { it.album(row.folder)?.scope == scope } && visibility.folder(row.folder)
                    } && File(row.full_path).let { it.parent == row.folder && (hidden || !it.name.startsWith('.')) }) {
                    yield(row)
                }
            }
            if (page.isEmpty()) break
            size = page.last().size
            key = page.last().fileKey
        } while (page.size == 400)
    }

    // CleanupReport checks live folder visibility separately, dropping only affected copies.
    fun validate() {
        checkActive()
        check(app.indexScope(persistentOnly = true) == access)
        read { check(it.state()?.scope == scope) }
    }

    private fun inspect(row: StorageRow): CleanupItem? {
        val stamp = stamp(File(row.full_path))?.takeIf { it.size == row.size } ?: return null
        return CleanupItem(row.full_path, stamp, row.type, row.full_path in favorites)
    }

    fun statistics(): StorageStats {
        val stats = StorageStats()
        for (row in rows(1)) {
            val live = stamp(File(row.full_path))
            if (live == null || live.size <= 0) skipped++ else stats.add(row.folder, row.type, live.size)
        }
        return stats
    }

    fun large(filter: LargeFilter): List<CleanupItem> {
        total = read { it.storageCount(filter.minimum) }
        return rows(filter.minimum).filter(filter::accepts).mapNotNull { row ->
            inspect(row).also { if (it == null) skipped++ }
        }.toList()
    }

    fun duplicates(): List<DuplicateGroup> {
        val protected = app.protectedAlbums
        total = read { it.storageAlbums() }.filterNot { it.folder in protected }.sumOf { it.total }
        read { it.pruneDigests() }
        val finder = DuplicateFinder(
            { paths -> read { it.digests(paths) } },
            { batch -> read { it.saveDigests(batch) } },
            ::inspect, ::stamp, ::checkActive, { skipped++ }
        )
        return finder.find(rows(1, protected).onEach { albumTotals[it.folder] = (albumTotals[it.folder] ?: 0) + 1 })
    }
}
