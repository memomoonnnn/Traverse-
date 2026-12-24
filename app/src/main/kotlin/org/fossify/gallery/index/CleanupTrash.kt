package org.fossify.gallery.index

import android.content.Context
import org.fossify.commons.extensions.recycleBinPath
import org.fossify.commons.extensions.rescanPaths
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.favoritesDB
import org.fossify.gallery.extensions.mediaDB
import org.fossify.gallery.helpers.RECYCLE_BIN
import java.io.File

internal data class TrashRequest(val item: CleanupItem, val keeper: CleanupItem, val digest: String)

internal fun List<DuplicateGroup>.requests(selected: Set<String>): List<TrashRequest> = flatMap { group ->
    val keeper = group.keeper(selected) ?: return@flatMap emptyList()
    group.files.filter { !it.favorite && it.path in selected }.map { TrashRequest(it, keeper, group.digest) }
}

// A bin name is derived from the original path. Reusing an existing name would destroy an older backup.
internal fun copyToBin(
    request: TrashRequest, destination: File, current: (File) -> FileStamp?,
    checkActive: () -> Unit, allowed: () -> Boolean, reserve: () -> Boolean
): Boolean {
    val (item, keeper, expected) = request
    val source = File(item.path)
    val kept = File(keeper.path)
    fun unchanged() = current(source) == item.stamp && current(kept) == keeper.stamp
    if (item.favorite || !unchanged() || !allowed() || source.canonicalFile != source ||
        source.canonicalFile == kept.canonicalFile || item.stamp.device == keeper.stamp.device && item.stamp.inode == keeper.stamp.inode) return false
    destination.parentFile?.mkdirs()
    if (!destination.createNewFile()) return false
    var registered = false
    try {
        val digest = destination.outputStream().use {
            checksum(source, item.stamp.size, checkActive, it).also { _ -> it.fd.sync() }
        }
        if (digest != expected || checksum(destination, item.stamp.size, checkActive) != digest ||
            checksum(kept, keeper.stamp.size, checkActive) != digest) return false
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
    requests: List<TrashRequest>, checkActive: () -> Unit, progress: (Int, Int) -> Unit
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
                        visible.file(source) && visible.file(File(request.keeper.path)) &&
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
        if (moved.isNotEmpty()) rescanPaths(moved)
    }
    return moved.size
}
