package org.fossify.gallery.activities

import android.content.Context
import androidx.appcompat.app.AlertDialog
import org.fossify.gallery.R
import org.fossify.gallery.index.SimilarOrder
import org.fossify.gallery.index.SimilarReview

internal fun Context.scoreLabel(scores: Set<Int>): String = when (scores.size) {
    0 -> getString(R.string.similar_all_scores)
    1 -> getString(R.string.similar_exact_score, scores.first())
    else -> getString(R.string.similar_multiple_scores, scores.size)
}

internal fun Context.orderLabel(order: SimilarOrder): String {
    val label = when (order) {
        SimilarOrder.SCORE_DESC, SimilarOrder.SCORE_ASC -> R.string.similar_score
        SimilarOrder.OLDEST, SimilarOrder.NEWEST -> R.string.dup_modified
        SimilarOrder.NAME_ASC, SimilarOrder.NAME_DESC -> R.string.dup_name
    }
    val ascending = order == SimilarOrder.OLDEST || order == SimilarOrder.NAME_ASC || order == SimilarOrder.SCORE_ASC
    return getString(label) + if (ascending) " ↑" else " ↓"
}

internal fun GalleryCleanupActivity.chooseScores(review: SimilarReview, apply: (Set<Int>) -> Unit) {
    val scores = (review.counts.keys + review.scores).sortedDescending()
    val labels = listOf(getString(R.string.similar_all_scores)) + scores.map {
        getString(R.string.similar_score_count, it, review.counts[it] ?: 0)
    }
    val checked = BooleanArray(labels.size) { it == 0 && review.scores.isEmpty() || it > 0 && scores[it - 1] in review.scores }
    val builder = cleanupDialog().setTitle(R.string.similar_filter)
        .setMultiChoiceItems(labels.toTypedArray(), checked) { dialog, index, selected ->
            val list = (dialog as AlertDialog).listView
            // "All" is exclusive. Picking one score from the default view takes one tap.
            if (index == 0) {
                scores.indices.forEach { list.setItemChecked(it + 1, false) }
                list.setItemChecked(0, true)
            } else {
                list.setItemChecked(0, !selected && scores.indices.none { list.isItemChecked(it + 1) })
            }
        }
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(android.R.string.ok) { dialog, _ ->
            val list = (dialog as AlertDialog).listView
            apply(scores.filterIndexed { i, _ -> list.isItemChecked(i + 1) }.toSet())
        }
    if (100 in review.counts) builder.setNeutralButton(R.string.similar_only_perfect) { _, _ -> apply(setOf(100)) }
    builder.showCleanupDialog()
}

internal fun GalleryCleanupActivity.chooseSimilarOrder(review: SimilarReview, apply: (SimilarOrder) -> Unit) {
    val orders = SimilarOrder.entries
    cleanupDialog().setTitle(R.string.dup_sort)
        .setSingleChoiceItems(orders.map { orderLabel(it) }.toTypedArray(), review.order.ordinal) { dialog, index ->
            dialog.dismiss()
            apply(orders[index])
        }.showCleanupDialog()
}

internal fun GalleryCleanupActivity.chooseSimilarPreset(review: SimilarReview, apply: (Map<String, Long>) -> Unit) {
    val presets = listOf(
        R.string.dup_oldest to SimilarOrder.OLDEST, R.string.dup_newest to SimilarOrder.NEWEST,
        R.string.similar_first_name to SimilarOrder.NAME_ASC, R.string.similar_last_name to SimilarOrder.NAME_DESC
    )
    val labels = presets.map { getString(it.first) } + review.albums.map { getString(R.string.dup_keep_side, it) }
    cleanupDialog().setTitle(getString(R.string.similar_batch_title, scoreLabel(review.scores), review.visible.size))
        .setItems(labels.toTypedArray()) { _, index ->
            val order = presets.getOrNull(index)?.second
            apply(if (order != null) review.keepBy(requireNotNull(order.files))
                else review.keepAlbum(review.albums[index - presets.size]))
        }.setNegativeButton(android.R.string.cancel, null).showCleanupDialog()
}
