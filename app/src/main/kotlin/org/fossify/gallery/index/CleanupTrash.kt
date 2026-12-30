package org.fossify.gallery.index

import android.content.Context
import org.fossify.commons.extensions.recycleBinPath
import org.fossify.commons.extensions.rescanPaths
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.favoritesDB
import org.fossify.gallery.extensions.mediaDB
import org.fossify.gallery.helpers.RECYCLE_BIN
import java.io.File

internal data class TrashRequest(
    val item: CleanupItem, val keeper: CleanupItem? = null, val digest: String? = null,
    val similarKeeper: CleanupItem? = null
) {
    init {
        require((keeper == null) == (digest == null))
        require(keeper == null || similarKeeper == null)
    }
    val reference get() = keeper ?: similarKeeper
}

internal fun List<DuplicateGroup>.requests(selected: Set<String>): List<TrashRequest> = flatMap { group ->
    val keeper = group.keeper(selected) ?: return@flatMap emptyList()
    group.files.filter { !it.favorite && it.path in selected }.map { TrashRequest(it, keeper, group.digest) }
}

// A path can occur in multiple comparisons. Never let a selection remove both
// sides of any pair. Use only a visible match as the reference, even after a preview
// removes a 100-point match and leaves the same path in a lower-scoring pair.
internal fun similarRequests(
    pairs: List<SimilarPair>, selected: Set<String>, scores: Set<Int> = emptySet()
): List<TrashRequest> {
    val requests = linkedMapOf<String, TrashRequest>()
    val best = hashMapOf<String, Int>()
    for ((a, b, score) in pairs) {
        if (a.path in selected && b.path in selected) return emptyList()
        if (scores.isNotEmpty() && score !in scores) continue
        val item = when {
            a.path in selected -> a
            b.path in selected -> b
            else -> continue
        }
        if (item.favorite || score <= (best[item.path] ?: -1)) continue
        best[item.path] = score
        requests[item.path] = TrashRequest(item, similarKeeper = if (a === item) b else a)
    }
    return requests.values.toList()
}

// A bin name is derived from the original path. Reusing an existing name would destroy an older backup.
internal fun copyToBin(
    request: TrashRequest, destination: File, current: (File) -> FileStamp?,
    checkActive: () -> Unit, allowed: () -> Boolean, reserve: () -> Boolean
): Boolean {
    val (item, _, expected) = request
    val keeper = request.reference
    val source = File(item.path)
    val kept = keeper?.let { File(it.path) }
    fun unchanged() = current(source) == item.stamp && (kept == null || current(kept) == keeper.stamp)
    if (item.favorite || !unchanged() || !allowed() || source.canonicalFile != source) return false
    if (keeper != null && (source.canonicalFile == kept?.canonicalFile ||
            item.stamp.device == keeper.stamp.device && item.stamp.inode == keeper.stamp.inode)) return false
    destination.parentFile?.mkdirs()
    if (!destination.createNewFile()) return false
    var registered = false
    try {
        val digest = destination.outputStream().use {
            checksum(source, item.stamp.size, checkActive, it).also { _ -> it.fd.sync() }
        }
        if (expected != null && digest != expected) return false
        if (checksum(destination, item.stamp.size, checkActive) != digest) return false
        if (expected != null && kept != null && checksum(kept, keeper.stamp.size, checkActive) != digest) return false
        destination.setLastModified(item.stamp.modified)
        checkActive()
        if (!allowed() || !unchanged()) return false
        registered = reserve()
        // Commit a recoverable copy first. A failed unlink leaves both files intact.
        return registered && destination.isFile && destination.length() == item.stamp.size && unchanged() && source.delete()
    } finally {
        if (!registered) destination.delete()
    }
}

internal fun Context.trash(
    requests: List<TrashRequest>, checkActive: () -> Unit, run: DuplicateRun? = null,
    onMoved: (List<String>) -> Unit = {}, progress: (Int, Int) -> Unit
): Int {
    val moved = arrayListOf<String>()
    val scope = indexScope()
    try {
        for ((index, request) in requests.withIndex()) {
            checkActive()
            val path = request.item.path
            val source = File(path)
            val bin = File(recycleBinPath, path)
            try {
                val success = copyToBin(request, bin, ::stamp, checkActive, allowed = {
                    val visible = StorageVisibility(this)
                    canReadIndex() && directFiles() && config.useRecycleBin && indexScope() == scope &&
                        !request.protectedBy(protectedAlbums) && visible.file(source) && (request.reference?.let { visible.file(File(it.path)) } != false) &&
                        !favoritesDB.isFavorite(path) && source.canWrite()
                }, reserve = {
                    mediaDB.reserveBinEntry(path, RECYCLE_BIN + path, System.currentTimeMillis()) == 1
                })
                if (success) moved.add(path)
            } catch (e: java.util.concurrent.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Inaccessible media, a full volume or a failed reservation must leave the original intact.
            }
            libraryIndex.changed(source.parent.orEmpty())
            progress(index + 1, requests.size)
        }
    } finally {
        if (moved.isNotEmpty()) {
            onMoved(moved)
            rescanPaths(moved)
            // Only successfully removed sources leave the saved review. External changes are
            // filtered on read without making an offline volume a permanent deletion.
            if (run != null && canReadIndex()) libraryIndex.storageRead {
                IndexDatabase.get(this).duplicates().moved(run, moved)
            }
        }
    }
    return moved.size
}
