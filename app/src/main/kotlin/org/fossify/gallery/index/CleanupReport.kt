package org.fossify.gallery.index

import android.content.Context
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.favoritesDB
import java.io.File

internal enum class CleanupMode { STATS, DUPLICATES, LARGE, SIMILAR }

internal class CleanupReport(
    val stats: StorageStats? = null,
    val groups: List<DuplicateGroup> = emptyList(),
    val large: List<CleanupItem> = emptyList(),
    val skipped: Int = 0,
    val similar: List<SimilarPair> = emptyList(),
    val limited: Boolean = false
) {
    val bytes = large.sumOf { it.stamp.size } + groups.sumOf { it.savings }

    fun withoutMoved(paths: Set<String>) = CleanupReport(
        similar = similar.filterNot { it.first.path in paths || it.second.path in paths },
        skipped = skipped, limited = limited
    )

    // Files can change outside the app. Keep other groups and take favorites from gallery.db.
    fun refreshed(favorites: Set<String>, valid: (CleanupItem) -> Boolean): CleanupReport {
        var missing = 0
        fun refresh(item: CleanupItem): CleanupItem? {
            if (!valid(item)) {
                missing++
                return null
            }
            val favorite = item.path in favorites
            return if (favorite == item.favorite) item else item.copy(favorite = favorite)
        }
        val copies = groups.mapNotNull { group ->
            val files = group.files.mapNotNull(::refresh)
            if (files.size < 2) null else DuplicateGroup(files.sortedByDescending { it.favorite }, group.digest)
        }
        val pairs = similar.mapNotNull { pair ->
            val a = refresh(pair.first) ?: return@mapNotNull null
            val b = refresh(pair.second) ?: return@mapNotNull null
            SimilarPair(a, b, pair.score)
        }
        val live = large.mapNotNull(::refresh)
        return CleanupReport(stats, copies.sortedByDescending { it.savings }, live, skipped + missing, pairs, limited)
    }

    fun checked(app: Context, scope: String, checkpoint: () -> Unit): CleanupReport {
        check(app.canReadIndex() && app.indexScope(true) == scope)
        val visible = StorageVisibility(app)
        val folders = hashMapOf<String, Boolean>()
        val result = if (stats != null) {
            stats.bySize().forEach {
                checkpoint()
                check(visible.folder(it.key))
            }
            this
        } else {
            val protected = if (similar.isEmpty()) emptySet() else app.protectedAlbums
            val eligible = if (groups.isEmpty()) this else CleanupReport(groups = groups.excluding(app.protectedAlbums), skipped = skipped)
            eligible.refreshed(app.favoritesDB.getAllFavoritePaths().toHashSet()) {
                checkpoint()
                val file = File(it.path)
                it.album !in protected && folders.getOrPut(file.parent.orEmpty()) { visible.folder(file.parent.orEmpty()) } &&
                    (app.config.showHiddenMedia || !file.name.startsWith('.')) && stamp(file) == it.stamp
            }
        }
        check(app.canReadIndex() && app.indexScope(true) == scope)
        return result
    }
}
