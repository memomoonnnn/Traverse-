package org.fossify.gallery.index

internal enum class DuplicateSection { INTERNAL, PAIR, MULTIPLE, ALL, IGNORED }
internal enum class ReviewFilter { ALL, PENDING, REVIEWED }
internal enum class AlbumOrder { COUNT, NAME, SPACE, PERCENT }
internal enum class CopyOrder { MODIFIED, SIZE, NAME }

internal class AlbumMatch(
    val albums: List<String>,
    val groups: List<DuplicateGroup>,
    totals: Map<String, Int>
) {
    val bytes = groups.sumOf { it.savings }
    val counts = groups.asSequence().flatMap { it.files }.groupingBy { it.album }.eachCount()
    val fractions = albums.associateWith { folder ->
        val count = counts.getValue(folder)
        count.toDouble() / maxOf(count, totals[folder] ?: 0)
    }
    val highest = fractions.values.maxOrNull() ?: 0.0
    val title = albums.albumNames()
}

internal fun List<String>.albumNames(): String {
    val counts = groupingBy { it.substringAfterLast('/') }.eachCount()
    return joinToString(" · ") {
        val name = it.substringAfterLast('/')
        if (counts[name] == 1) name else it.substringBeforeLast('/').substringAfterLast('/') + "/" + name
    }
}

internal class DuplicateCatalog(snapshot: DuplicateSnapshot) {
    private val identities = snapshot.report.groups.associate { it.digest to it.identity() }
    val reviews = snapshot.reviews.toMutableMap()
    fun key(group: DuplicateGroup) = identities.getValue(group.digest)
    fun status(group: DuplicateGroup) = reviews[key(group)]

    fun filter(groups: List<DuplicateGroup>, filter: ReviewFilter) = when (filter) {
        ReviewFilter.ALL -> groups
        ReviewFilter.PENDING -> groups.filter { status(it) == null }
        ReviewFilter.REVIEWED -> groups.filter { status(it) == false }
    }

    val ignored = snapshot.report.groups.filter { status(it) == true }
    val all = snapshot.report.groups.filterNot { status(it) == true }
    val bytes = all.sumOf { it.savings }
    val count = all.sumOf { it.files.size }
    private val sections: Map<DuplicateSection, List<AlbumMatch>>

    init {
        val matches = linkedMapOf<List<String>, MutableList<DuplicateGroup>>()
        for (group in all) {
            val byAlbum = group.files.groupBy { it.album }
            // Only show local copies within a folder. Cross-album review uses the complete set once.
            byAlbum.forEach { (folder, files) ->
                if (files.size > 1) matches.getOrPut(listOf(folder)) { arrayListOf() }.add(group.copy(files = files))
            }
            if (byAlbum.size > 1) matches.getOrPut(byAlbum.keys.sorted()) { arrayListOf() }.add(group)
        }
        sections = matches.map { (albums, groups) -> AlbumMatch(albums, groups, snapshot.totals) }
            .groupBy {
                when (it.albums.size) {
                    1 -> DuplicateSection.INTERNAL
                    2 -> DuplicateSection.PAIR
                    else -> DuplicateSection.MULTIPLE
                }
            }
    }

    fun albums(section: DuplicateSection) = sections[section].orEmpty()

    fun sorted(section: DuplicateSection, order: AlbumOrder, descending: Boolean): List<AlbumMatch> {
        val comparator = when (order) {
            AlbumOrder.COUNT -> compareBy<AlbumMatch> { it.groups.size }
            AlbumOrder.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER, AlbumMatch::title)
            AlbumOrder.SPACE -> compareBy(AlbumMatch::bytes)
            AlbumOrder.PERCENT -> compareBy(AlbumMatch::highest)
        }
        return albums(section).sortedWith((if (descending) comparator.reversed() else comparator)
            .thenBy { it.title }.thenBy { it.albums.first() })
    }

    fun groups(section: DuplicateSection, folders: List<String>): List<DuplicateGroup> = when (section) {
        DuplicateSection.ALL -> all
        DuplicateSection.IGNORED -> ignored
        else -> albums(section).firstOrNull { it.albums == folders }?.groups.orEmpty()
    }
}

internal fun DuplicateGroup.reference(folder: String?): CleanupItem =
    files.asSequence().filter { folder == null || it.album == folder }
        .maxWithOrNull(compareBy<CleanupItem> { it.stamp.modified }.thenBy { it.path }) ?: files.first()

internal fun List<DuplicateGroup>.ordered(order: CopyOrder, descending: Boolean, folder: String?): List<DuplicateGroup> {
    val comparator = when (order) {
        CopyOrder.MODIFIED -> compareBy<CleanupItem> { it.stamp.modified }
        CopyOrder.SIZE -> compareBy { it.stamp.size }
        CopyOrder.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.path.substringAfterLast('/') }
    }
    val direction = if (descending) comparator.reversed() else comparator
    return map { it to it.reference(folder) }
        .sortedWith(Comparator<Pair<DuplicateGroup, CleanupItem>> { a, b -> direction.compare(a.second, b.second) }
            .thenBy { it.second.path }).map { it.first }
}

// Selection belongs to a single detail page. The local projection must keep its own copy
// even if other albums contain the same digest.
internal class DuplicateSelection {
    private val chosen = linkedMapOf<String, CleanupItem>()
    val paths: Set<String> get() = chosen.keys
    var bytes = 0L
        private set

    fun clear() {
        chosen.clear()
        bytes = 0
    }

    fun set(group: DuplicateGroup, item: CleanupItem, select: Boolean): Boolean {
        if (!select) {
            chosen.remove(item.path)?.let { bytes -= it.stamp.size }
            return true
        }
        if (item.favorite || group.files.none { it.path != item.path && it.path !in chosen }) return false
        if (chosen.put(item.path, item) == null) bytes += item.stamp.size
        return true
    }

    fun restore(groups: List<DuplicateGroup>, previous: Set<String>) {
        clear()
        for (group in groups) {
            if (group.keeper(previous) == null) continue
            group.files.filter { !it.favorite && it.path in previous }.forEach { add(it) }
        }
    }

    private fun add(item: CleanupItem) {
        if (chosen.put(item.path, item) == null) bytes += item.stamp.size
    }

    fun clearGroups(groups: List<DuplicateGroup>) {
        for (group in groups) for (item in group.files) set(group, item, false)
    }

    fun keepAlbums(groups: List<DuplicateGroup>, keep: Set<String>) {
        if (keep.isEmpty()) return clear()
        clearGroups(groups)
        for (group in groups) {
            if (group.files.none { it.album in keep }) continue
            group.files.filterNot { it.favorite || it.album in keep }.forEach { add(it) }
        }
    }

    fun keepByTime(groups: List<DuplicateGroup>, newest: Boolean) {
        val byDate = compareBy<CleanupItem> { it.stamp.modified }.thenBy { it.path }
        for (group in groups) {
            val keeper = group.files.firstOrNull { it.favorite }
                ?: if (newest) group.files.maxWith(byDate) else group.files.minWith(byDate)
            for (item in group.files) {
                if (item.favorite || item.path == keeper.path) set(group, item, false) else add(item)
            }
        }
    }
}
