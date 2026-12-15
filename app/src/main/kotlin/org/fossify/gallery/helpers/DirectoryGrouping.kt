package org.fossify.gallery.helpers

import org.fossify.commons.helpers.FAVORITES
import org.fossify.gallery.models.Directory
import java.io.File

// Discover uncached folders before rechecking old ones. Virtual albums are scanned once.
internal fun directoryScanOrder(discovered: List<String>, cached: Set<String>, showRecycleBin: Boolean): Set<String> {
    val paths = LinkedHashSet<String>()
    discovered.filterTo(paths) { it !in cached && it != FAVORITES && it != RECYCLE_BIN }
    paths.addAll(cached)
    paths.add(FAVORITES)
    if (showRecycleBin) paths.add(RECYCLE_BIN) else paths.remove(RECYCLE_BIN)
    return paths
}

// Build once per displayed snapshot. Never compare every sibling to every other sibling.
internal fun groupDirectories(
    directories: List<Directory>,
    prefix: String,
    ascending: Boolean,
    configureParent: (Directory) -> Unit
): ArrayList<Directory> {
    val all = ArrayList(directories)
    val paths = directories.mapTo(HashSet()) { it.path.lowercase() }
    val children = directories.groupByTo(LinkedHashMap()) { File(it.path).parent }
    var nextId = maxOf(1000L, directories.maxOfOrNull { it.id ?: 0L } ?: 0L)

    // Parents with no media of their own inherit their children's cover and metadata.
    // Process deeper paths first so their totals are available to the next level.
    val missing = children.keys.filterNotNull().filter { path ->
        children.getValue(path).size > 1 && path.lowercase() !in paths
    }.sortedByDescending { it.length }
    for (path in missing) {
        val entries = children.getValue(path)
        val parent = Directory().apply {
            id = ++nextId
            this.path = path
            tmb = entries.first().tmb
            mediaCnt = entries.sumOf { it.mediaCnt }
            size = entries.sumOf { it.size }
            types = entries.fold(0) { types, child -> types or child.types }
            modified = if (ascending) entries.minOf { it.modified } else entries.maxOf { it.modified }
            taken = if (ascending) entries.minOf { it.taken } else entries.maxOf { it.taken }
            containsMediaFilesDirectly = false
        }
        configureParent(parent)
        all.add(parent)
        paths.add(path.lowercase())
        children[File(path).parent]?.add(parent)
    }

    val visible = all.filterTo(ArrayList()) { directory ->
        val parent = File(directory.path).parent
        when {
            directory.isRecycleBin() || directory.areFavorites() -> prefix.isEmpty()
            prefix.isNotEmpty() -> parent.equals(prefix, ignoreCase = true)
            else -> parent == null || parent.lowercase() !in paths
        }
    }
    val byPath = visible.associateBy { it.path.lowercase() }
    visible.forEach {
        it.subfoldersCount = 0
        it.subfoldersMediaCount = 0
    }
    for (child in all) {
        var path = child.path
        while (true) {
            val parent = byPath[path.lowercase()]
            if (parent != null) {
                if (child.containsMediaFilesDirectly) {
                    parent.subfoldersCount++
                    parent.subfoldersMediaCount += child.mediaCnt
                }
                break
            }
            path = File(path).parent ?: break
            if (path.lowercase() !in paths) break
        }
    }
    return visible
}

// Keep the deepest repeated Android/data paths. Count strict descendants, not the folder itself.
internal fun repeatedDataFolders(directories: List<Directory>, storage: String): List<String> {
    val counts = HashMap<String, Int>()
    for (directory in directories) {
        val path = directory.path.removePrefix(storage)
        if (!path.startsWith("/Android/data/", ignoreCase = true)) continue
        var end = path.indexOf('/', "/Android/data".length)
        while (end >= 0) {
            val prefix = path.substring(0, end + 1)
            counts[prefix] = (counts[prefix] ?: 0) + 1
            end = path.indexOf('/', end + 1)
        }
    }
    val repeated = counts.filterValues { it > 50 }.keys.sorted()
    return repeated.filterIndexed { index, path ->
        repeated.getOrNull(index + 1)?.startsWith(path) != true
    }
}
