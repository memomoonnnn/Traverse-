package org.fossify.gallery.index

import java.io.File

internal data class TreeUpdate(
    val mediaFolders: Set<String>,
    val changed: List<Branch>,
    val removed: List<String>,
    val unavailable: Set<String>
)

// Even directories which contain no media directly must be monitored for new children.
// Reuse child links while the parent timestamp is unchanged. Never infer deletion from a failed listing.
internal fun inspectTree(
    roots: Collection<String>,
    previous: List<Branch>,
    force: Boolean,
    cancelled: () -> Boolean,
    allowed: (String) -> Boolean,
    onVisited: (Int) -> Unit = {},
    isMedia: (String) -> Boolean
): TreeUpdate {
    val byPath = previous.associateBy { it.path }
    val children = previous.groupBy { it.parent }
    val pending = ArrayDeque(roots)
    val seen = HashSet<String>()
    val changed = ArrayList<Branch>()
    val folders = LinkedHashSet<String>()
    val unavailable = HashSet<String>()
    while (pending.isNotEmpty() && !cancelled()) {
        val path = pending.removeFirst()
        if (!allowed(path) || !seen.add(path)) continue
        onVisited(seen.size)
        val file = File(path)
        val stamp = file.lastModified()
        val old = byPath[path]
        if (!force && stamp > 0 && old?.stamp == stamp) {
            if (old.hasMedia) folders.add(path)
            children[path]?.forEach { pending.addLast(it.path) }
            continue
        }
        val entries = file.listFiles()
        if (entries == null) {
            unavailable.add(path)
            continue
        }
        var hasMedia = false
        val canonical by lazy { runCatching { file.canonicalFile }.getOrNull() }
        for (entry in entries) {
            if (cancelled()) break
            if (entry.isDirectory) {
                // Avoid following symlink cycles. Preserve the user's original storage alias.
                if (runCatching { entry.canonicalFile == File(canonical ?: file, entry.name) }.getOrDefault(false)) {
                    pending.addLast(entry.absolutePath)
                }
                if (entry.name.startsWith("img_", true)) hasMedia = true
            } else if (!hasMedia && isMedia(entry.name)) {
                hasMedia = true
            }
        }
        if (hasMedia) folders.add(path)
        changed.add(Branch(path, file.parent.orEmpty(), stamp, hasMedia))
    }
    if (cancelled()) return TreeUpdate(emptySet(), emptyList(), emptyList(), unavailable)
    val removed = previous.mapNotNull {
        if (it.path in seen || unavailable.any { root -> it.path.startsWith("$root/") }) null else it.path
    }
    return TreeUpdate(folders, changed, removed, unavailable)
}

internal fun reusableStamp(saved: Long, current: Long, sameScope: Boolean, dirty: Boolean, force: Boolean): Boolean =
    !force && !dirty && sameScope && current > 0 && saved == current

internal fun remapChild(path: String, from: String, to: String): String? =
    if (path.startsWith("$from/")) to + path.removePrefix(from) else null
