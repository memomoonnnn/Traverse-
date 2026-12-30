package org.fossify.gallery.index

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.fossify.gallery.models.Directory
import org.fossify.gallery.models.Medium
import java.io.File

// Index IDs belong to this database only. Never pass them to gallery.db as Medium.id.
@Entity(tableName = "albums", indices = [Index("parent"), Index("scope")])
data class AlbumRow(
    @PrimaryKey val folder: String,
    val parent: String,
    val stamp: Long,
    val scope: String,
    val presentation: String,
    @Embedded(prefix = "album_") val summary: Directory
)

@Entity(
    tableName = "files",
    indices = [
        Index("full_path", unique = true),
        Index("folder", "filename"), Index("folder", "date_taken"),
        // fileKey is SQLite's rowid, the final ascending tie-breaker in every index.
        Index(value = ["folder", "date_taken"], orders = [Index.Order.ASC, Index.Order.DESC], name = "taken_desc"),
        Index(value = ["folder", "last_modified", "date_taken"], name = "modified_asc"),
        Index(value = ["folder", "last_modified", "date_taken"],
            orders = [Index.Order.ASC, Index.Order.DESC, Index.Order.ASC], name = "modified_desc"),
        Index("media_store_id"), Index("size")
    ]
)
data class FileRow(
    @PrimaryKey(autoGenerate = true) val fileKey: Long = 0,
    val folder: String,
    @Embedded val medium: Medium
)

// Path keys survive a folder rescan. Only reuse a digest after matching the live file stamp.
@Entity(tableName = "file_digests")
data class FileDigest(
    @PrimaryKey val path: String,
    val size: Long,
    val modified: Long,
    val changed: Long,
    val sample: String,
    val sha256: String?
)

data class StorageRow(val fileKey: Long, val folder: String, val full_path: String, val size: Long, val type: Int)

data class FolderDates(
    val folder: String, val firstModified: Long, val lastModified: Long, val firstTaken: Long, val lastTaken: Long
) {
    fun applyTo(album: Directory, ascending: Boolean) = album.copy(
        modified = if (ascending) firstModified else lastModified,
        taken = if (ascending) firstTaken else lastTaken
    )
}

data class IndexedDate(val full_path: String, val date_taken: Long)

data class FileIdentity(val fileKey: Long, val full_path: String)

@Entity(tableName = "branches", indices = [Index("parent")])
data class Branch(
    @PrimaryKey val path: String,
    val parent: String,
    val stamp: Long,
    val hasMedia: Boolean
)

@Entity(tableName = "sync_state")
data class SyncState(
    @PrimaryKey val id: Int = 1,
    val completed: Long = 0,
    val scope: String = "",
    val generation: String = "",
    val status: String = "empty"
)

@Dao
abstract class IndexDao {
    internal val orders = GridOrderCache()

    @Query("SELECT * FROM sync_state WHERE id = 1")
    abstract fun state(): SyncState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putState(state: SyncState)

    @Query("SELECT * FROM albums")
    abstract fun albums(): List<AlbumRow>

    @Query("SELECT * FROM albums WHERE folder = :folder")
    abstract fun album(folder: String): AlbumRow?

    @Query("SELECT COUNT(*) FROM albums")
    abstract fun albumCount(): Int

    @Query("SELECT COUNT(*) FROM files")
    abstract fun fileCount(): Int

    @Query("SELECT folder, COUNT(*) AS total FROM files WHERE size > 0 GROUP BY folder")
    abstract fun storageAlbums(): List<DuplicateAlbum>

    @Query("SELECT COUNT(*) FROM files WHERE size >= :minimum")
    abstract fun storageCount(minimum: Long): Int

    @Query("""SELECT fileKey, folder, full_path, size, type FROM files
        WHERE size = :size AND fileKey < :before AND size >= :minimum
        UNION ALL SELECT fileKey, folder, full_path, size, type FROM files
        WHERE size < :size AND size >= :minimum ORDER BY size DESC, fileKey DESC LIMIT :limit""")
    abstract fun storagePage(size: Long, before: Long, minimum: Long, limit: Int): List<StorageRow>

    @Query("SELECT * FROM file_digests WHERE path IN (:paths)")
    abstract fun digests(paths: List<String>): List<FileDigest>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun saveDigests(rows: List<FileDigest>)

    @Query("DELETE FROM file_digests WHERE NOT EXISTS (SELECT 1 FROM files WHERE full_path = file_digests.path)")
    abstract fun pruneDigests()

    @Query("""SELECT files.folder, COUNT(*) AS total FROM files JOIN albums ON albums.folder = files.folder
        WHERE albums.scope = :scope AND files.type = :type AND files.size > 0 GROUP BY files.folder""")
    abstract fun imageAlbums(scope: String, type: Int): List<DuplicateAlbum>

    @Query("SELECT COUNT(*) FROM files WHERE folder = :folder AND type = :type AND size > 0")
    abstract fun imageCount(folder: String, type: Int): Int

    @Query("""SELECT files.fileKey, filename, full_path, size, version, aspect, colors FROM files
        LEFT JOIN image_signatures ON files.fileKey = image_signatures.fileKey
        WHERE folder = :folder AND filename > :after AND type = :type AND size > 0
        ORDER BY filename LIMIT 128""")
    abstract fun imagePage(folder: String, after: String, type: Int): List<ImageRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun saveSignatures(rows: List<CachedSignature>)

    @Query("SELECT score FROM image_scores WHERE identity = :key")
    abstract fun score(key: String): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun saveScores(rows: List<CachedScore>)

    @Query("DELETE FROM image_scores WHERE rowid IN (SELECT rowid FROM image_scores ORDER BY rowid DESC LIMIT -1 OFFSET 40000)")
    abstract fun trimScores()

    @Query("DELETE FROM image_signatures WHERE NOT EXISTS (SELECT 1 FROM files WHERE files.fileKey = image_signatures.fileKey)")
    abstract fun pruneSignatures()

    @Query("SELECT * FROM branches")
    abstract fun branches(): List<Branch>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun saveBranches(branches: List<Branch>)

    @Query("DELETE FROM branches WHERE path IN (:paths)")
    abstract fun removeBranches(paths: List<String>)

    @Query("""SELECT folder, MIN(last_modified) AS firstModified, MAX(last_modified) AS lastModified,
        MIN(date_taken) AS firstTaken, MAX(date_taken) AS lastTaken FROM files GROUP BY folder""")
    abstract fun folderDates(): List<FolderDates>

    @RawQuery
    abstract fun orderRows(query: androidx.sqlite.db.SupportSQLiteQuery): List<OrderRow>

    @Query("SELECT * FROM files WHERE fileKey IN (:keys)")
    abstract fun pageByKeys(keys: List<Long>): List<FileRow>

    @RawQuery
    abstract fun page(query: androidx.sqlite.db.SupportSQLiteQuery): List<FileRow>

    @Query("SELECT * FROM files WHERE folder = :folder")
    abstract fun files(folder: String): List<FileRow>

    @Query("SELECT * FROM files WHERE folder IN (:folders) ORDER BY folder, date_taken, fileKey")
    abstract fun filesIn(folders: List<String>): List<FileRow>

    @Query("SELECT * FROM files WHERE full_path IN (:paths)")
    abstract fun favoriteFiles(paths: List<String>): List<FileRow>

    @Query("SELECT full_path, date_taken FROM files WHERE full_path IN (:paths)")
    abstract fun favoriteDates(paths: List<String>): List<IndexedDate>

    @Query("SELECT fileKey, full_path FROM files WHERE folder = :folder")
    abstract fun keys(folder: String): List<FileIdentity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putAlbum(album: AlbumRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putFiles(files: List<FileRow>)

    @Query("DELETE FROM files WHERE folder = :folder")
    abstract fun clearFiles(folder: String)

    @Query("DELETE FROM albums WHERE folder = :folder")
    abstract fun clearAlbum(folder: String)

    @Query("UPDATE albums SET stamp = -1 WHERE folder = :folder")
    abstract fun invalidate(folder: String)

    @Query("UPDATE OR REPLACE files SET folder = :parent, parent_path = :parent, full_path = :newPath, filename = :name WHERE full_path = :oldPath")
    abstract fun move(oldPath: String, newPath: String, parent: String, name: String)

    @Transaction
    open fun moveFile(oldPath: String, newPath: String) {
        val dest = File(newPath)
        val parent = dest.parent ?: return
        move(oldPath, newPath, parent, dest.name)
        invalidate(File(oldPath).parent.orEmpty())
        invalidate(parent)
        orders.invalidate()
    }

    @Transaction
    open fun remove(folder: String) {
        clearFiles(folder)
        clearAlbum(folder)
        orders.invalidate()
    }

    // Each directory is a checkpoint. A cancelled scan never commits half a directory.
    @Transaction
    open fun replace(album: AlbumRow, items: List<Medium>) {
        val ids = keys(album.folder).associate { it.full_path to it.fileKey }
        clearFiles(album.folder)
        items.chunked(500).forEach { batch ->
            putFiles(batch.map { FileRow(ids[it.path] ?: 0L, album.folder, it) })
        }
        putAlbum(album)
        orders.invalidate()
    }
}

@Database(entities = [AlbumRow::class, FileRow::class, Branch::class, SyncState::class, FileDigest::class,
    DuplicateRun::class, DuplicateAlbum::class, DuplicateFile::class, DuplicateReview::class,
    CachedSignature::class, CachedScore::class], version = 5, exportSchema = false)
abstract class IndexDatabase : RoomDatabase() {
    abstract fun index(): IndexDao
    abstract fun duplicates(): DuplicateDao

    companion object {
        private val migration1To2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX index_files_folder_last_modified")
                db.execSQL("CREATE INDEX taken_desc ON files(folder ASC, date_taken DESC)")
                db.execSQL("CREATE INDEX modified_asc ON files(folder, last_modified, date_taken)")
                db.execSQL("CREATE INDEX modified_desc ON files(folder ASC, last_modified DESC, date_taken ASC)")
            }
        }

        private val migration2To3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX index_files_size ON files(size)")
                db.execSQL("CREATE TABLE file_digests (path TEXT NOT NULL PRIMARY KEY, size INTEGER NOT NULL, modified INTEGER NOT NULL, changed INTEGER NOT NULL, sample TEXT NOT NULL, sha256 TEXT)")
            }
        }

        private val migration3To4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE duplicate_runs (id INTEGER NOT NULL PRIMARY KEY, completed INTEGER NOT NULL, scope TEXT NOT NULL, skipped INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE duplicate_albums (folder TEXT NOT NULL PRIMARY KEY, total INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE duplicate_files (path TEXT NOT NULL PRIMARY KEY, digest TEXT NOT NULL, type INTEGER NOT NULL, size INTEGER NOT NULL, modified INTEGER NOT NULL, changed INTEGER NOT NULL, device INTEGER NOT NULL, inode INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE duplicate_reviews (identity TEXT NOT NULL PRIMARY KEY, ignored INTEGER NOT NULL)")
            }
        }

        private val migration4To5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE image_signatures (fileKey INTEGER NOT NULL PRIMARY KEY, version TEXT NOT NULL, aspect REAL NOT NULL, colors BLOB NOT NULL)")
                db.execSQL("CREATE TABLE image_scores (identity TEXT NOT NULL PRIMARY KEY, score INTEGER NOT NULL)")
            }
        }

        @Volatile private var resetInProcess = false
        @Volatile private var instance: IndexDatabase? = null

        private fun files(context: Context) =
            IndexFiles(checkNotNull(context.getDatabasePath(IndexFiles.NAME).parentFile), context.noBackupFilesDir)

        fun get(context: Context): IndexDatabase = instance ?: synchronized(this) {
            instance ?: run {
                if (!resetInProcess) files(context).recover()
                Room.databaseBuilder(context.applicationContext, IndexDatabase::class.java, IndexFiles.NAME)
                    .addMigrations(migration1To2, migration2To3, migration3To4, migration4To5)
                    .build().also { instance = it }
            }
        }

        @Synchronized
        fun requestReset(context: Context) {
            resetInProcess = true
            try {
                files(context).request()
            } catch (e: Exception) {
                resetInProcess = false
                throw e
            }
        }

        @Synchronized
        fun recreate(context: Context) {
            instance?.close()
            instance = null
            resetInProcess = false
            // Force Room to create and validate the new schema, even without gallery permission.
            get(context).index().state()
        }

        fun bytes(context: Context) = files(context).bytes()
    }
}
