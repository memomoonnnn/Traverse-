package org.fossify.gallery.index

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest

internal data class FileStamp(val size: Long, val modified: Long, val changed: Long, val device: Long, val inode: Long)

internal data class CleanupItem(val path: String, val stamp: FileStamp, val type: Int, val favorite: Boolean)

internal data class DuplicateGroup(val files: List<CleanupItem>, val digest: String) {
    val removable get() = minOf(files.size - 1, files.count { !it.favorite })
    val savings get() = files.first().stamp.size * removable

    fun keeper(selected: Set<String>) = files.firstOrNull { it.path !in selected }
}

private const val SAMPLE = 32 * 1024

// Require exactly the expected length. Never accept an interrupted read as a complete digest.
internal fun checksum(file: File, size: Long, checkActive: () -> Unit, output: OutputStream? = null, prefix: Boolean = false): String {
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(if (prefix) SAMPLE else 128 * 1024)
    var left = if (prefix) minOf(size, SAMPLE.toLong()) else size
    file.inputStream().use { input ->
        while (left > 0) {
            checkActive()
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (n <= 0) throw IOException()
            hash.update(buffer, 0, n)
            output?.write(buffer, 0, n)
            left -= n
        }
        if ((!prefix || size <= SAMPLE) && input.read() != -1) throw IOException()
    }
    return hash.digest().toHexString()
}

internal class DuplicateFinder(
    private val readCache: (List<String>) -> List<FileDigest>,
    private val writeCache: (List<FileDigest>) -> Unit,
    private val inspect: (StorageRow) -> CleanupItem?,
    private val current: (File) -> FileStamp?,
    private val checkActive: () -> Unit,
    private val skipped: () -> Unit
) {
    private val pending = linkedMapOf<String, FileDigest>()

    // The SQL cursor is ordered by decreasing size. Carry ties across page boundaries.
    fun find(rows: Sequence<StorageRow>): List<DuplicateGroup> {
        val result = arrayListOf<DuplicateGroup>()
        val bucket = arrayListOf<StorageRow>()
        val candidates = arrayListOf<StorageRow>()
        fun finishSize() {
            if (bucket.size > 1) candidates.addAll(bucket)
            bucket.clear()
            // Batch unrelated size groups to avoid a database round trip for every pair.
            if (candidates.size >= 400) {
                compare(candidates, result)
                candidates.clear()
            }
        }
        try {
            for (row in rows) {
                if (bucket.isNotEmpty() && bucket.first().size != row.size) finishSize()
                if (row.size > 0) bucket.add(row)
            }
            finishSize()
            if (candidates.isNotEmpty()) compare(candidates, result)
        } finally {
            flush()
        }
        return result.sortedByDescending { it.savings }
    }

    private fun flush() {
        if (pending.isEmpty()) return
        writeCache(pending.values.toList())
        pending.clear()
    }

    private data class Candidate(val item: CleanupItem, val digest: FileDigest)

    private fun compare(rows: List<StorageRow>, result: MutableList<DuplicateGroup>) {
        val samples = linkedMapOf<Pair<Long, String>, MutableList<Candidate>>()
        val seen = hashSetOf<Pair<Long, Long>>()
        for (batch in rows.asSequence().chunked(400)) {
            checkActive()
            val cache = readCache(batch.map { it.full_path }).associateBy { it.path }
            for (row in batch) {
                checkActive()
                val item = inspect(row)
                if (item == null || !seen.add(item.stamp.device to item.stamp.inode)) {
                    skipped()
                    continue
                }
                val digest = read(item, cache[item.path], false) ?: continue
                samples.getOrPut(row.size to digest.sample) { arrayListOf() }.add(Candidate(item, digest))
            }
        }
        for (matches in samples.values) {
            if (matches.size < 2) continue
            val exact = linkedMapOf<String, MutableList<CleanupItem>>()
            for ((item, cached) in matches) {
                checkActive()
                val digest = read(item, cached, true)?.sha256 ?: continue
                exact.getOrPut(digest) { arrayListOf() }.add(item)
            }
            for ((digest, copies) in exact) {
                if (copies.size > 1) result.add(DuplicateGroup(copies.sortedByDescending { it.favorite }, digest))
            }
        }
    }

    private fun read(item: CleanupItem, cached: FileDigest?, full: Boolean): FileDigest? {
        val (size, modified, changed) = item.stamp
        val prior = cached?.takeIf {
            it.path == item.path && it.size == size && it.modified == modified && it.changed == changed &&
                (full || modified > 0 && changed > 0)
        }
        if (prior != null && (!full || prior.sha256 != null)) return prior
        val value = try {
            checksum(File(item.path), size, checkActive, prefix = !full)
        } catch (_: IOException) {
            skipped()
            return null
        } catch (_: SecurityException) {
            skipped()
            return null
        }
        // A long read can span a rewrite without any change in length.
        if (current(File(item.path)) != item.stamp) {
            skipped()
            return null
        }
        val digest = FileDigest(item.path, size, modified, changed, prior?.sample ?: value, value.takeIf { full || size <= SAMPLE })
        pending[item.path] = digest
        if (pending.size >= 64 || full && size >= 8L * 1024 * 1024) flush()
        return digest
    }
}
