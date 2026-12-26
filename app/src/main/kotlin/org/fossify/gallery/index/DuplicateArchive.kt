package org.fossify.gallery.index

import android.content.Context
import androidx.room.*
import java.security.MessageDigest

@Entity(tableName = "duplicate_runs")
data class DuplicateRun(@PrimaryKey val id: Int = 1, val completed: Long, val scope: String, val skipped: Int)

@Entity(tableName = "duplicate_albums")
data class DuplicateAlbum(@PrimaryKey val folder: String, val total: Int)

@Entity(tableName = "duplicate_files")
data class DuplicateFile(
    @PrimaryKey val path: String, val digest: String, val type: Int, val size: Long,
    val modified: Long, val changed: Long, val device: Long, val inode: Long
) {
    internal fun item() = CleanupItem(path, FileStamp(size, modified, changed, device, inode), type, false)
}

@Entity(tableName = "duplicate_reviews")
data class DuplicateReview(@PrimaryKey val identity: String, val ignored: Boolean)

internal fun DuplicateGroup.records() = files.map {
    with(it.stamp) { DuplicateFile(it.path, digest, it.type, size, modified, changed, device, inode) }
}

// Review decisions apply to the exact set of copies. A new path must reopen review.
internal fun DuplicateGroup.identity(): String {
    val hash = MessageDigest.getInstance("SHA-256")
    hash.update(digest.toByteArray())
    files.sortedBy { it.path }.forEach {
        hash.update(0)
        hash.update(it.path.toByteArray())
    }
    return hash.digest().toHexString()
}

internal class DuplicateSnapshot(
    val run: DuplicateRun,
    val report: CleanupReport,
    val totals: Map<String, Int>,
    val reviews: Map<String, Boolean>
)

@Dao
abstract class DuplicateDao {
    @Query("SELECT * FROM duplicate_runs WHERE id = 1")
    abstract fun runInfo(): DuplicateRun?

    @Query("SELECT * FROM duplicate_files")
    abstract fun files(): List<DuplicateFile>

    @Query("SELECT * FROM duplicate_albums")
    abstract fun albums(): List<DuplicateAlbum>

    @Query("SELECT * FROM duplicate_reviews")
    abstract fun reviews(): List<DuplicateReview>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun review(row: DuplicateReview)

    @Query("DELETE FROM duplicate_reviews WHERE identity = :key")
    abstract fun undo(key: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun saveRun(row: DuplicateRun)

    @Insert
    abstract fun saveFiles(rows: List<DuplicateFile>)

    @Insert
    abstract fun saveAlbums(rows: List<DuplicateAlbum>)

    @Query("DELETE FROM duplicate_files")
    abstract fun clearFiles()

    @Query("DELETE FROM duplicate_albums")
    abstract fun clearAlbums()

    // Never pause inside this transaction. Cancellation rolls back the whole replacement.
    @Transaction
    open fun replace(
        run: DuplicateRun, files: List<DuplicateFile>, albums: List<DuplicateAlbum>,
        keys: Set<String>, cancelled: () -> Boolean
    ) {
        clearFiles()
        clearAlbums()
        albums.chunked(500).forEach { saveAlbums(it) }
        files.asSequence().chunked(500).forEach {
            if (cancelled()) throw java.util.concurrent.CancellationException()
            saveFiles(it)
        }
        reviews().filterNot { it.identity in keys }.forEach { undo(it.identity) }
        saveRun(run)
        if (cancelled()) throw java.util.concurrent.CancellationException()
    }
}

internal fun Context.saveDuplicates(
    scope: String, report: CleanupReport, totals: Map<String, Int>, cancelled: () -> Boolean
) {
    val rows = report.groups.flatMap { it.records() }
    val keys = report.groups.mapTo(hashSetOf()) { it.identity() }
    val counts = totals.map { DuplicateAlbum(it.key, it.value) }
    check(indexScope(true) == scope)
    libraryIndex.storageRead {
        IndexDatabase.get(this).duplicates().replace(
            DuplicateRun(completed = System.currentTimeMillis(), scope = scope, skipped = report.skipped),
            rows, counts, keys, cancelled
        )
    }
}

internal fun Context.readDuplicates(checkpoint: () -> Unit): DuplicateSnapshot? {
    val snapshot = libraryIndex.storageRead {
        val dao = IndexDatabase.get(this).duplicates()
        val run = dao.runInfo() ?: return@storageRead null
        check(run.scope == indexScope(true))
        val groups = dao.files().groupBy { it.digest }.map { (digest, rows) ->
            checkpoint()
            DuplicateGroup(rows.map { it.item() }, digest)
        }
        val totals = dao.albums().associate { it.folder to it.total }
        val reviews = dao.reviews().associate { it.identity to it.ignored }
        check(run == dao.runInfo())
        DuplicateSnapshot(run, CleanupReport(groups = groups, skipped = run.skipped), totals, reviews)
    } ?: return null
    val checked = snapshot.report.checked(this, snapshot.run.scope, checkpoint)
    return DuplicateSnapshot(snapshot.run, checked, snapshot.totals, snapshot.reviews)
}
