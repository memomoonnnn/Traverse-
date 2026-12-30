package org.fossify.gallery.activities

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.widget.ArrayAdapter
import android.widget.ListView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.toast
import org.fossify.gallery.R
import org.fossify.gallery.databinding.DialogDuplicateProtectionBinding
import org.fossify.gallery.databinding.DialogSimilarOptionsBinding
import org.fossify.gallery.index.*

// Inflate the rows and spinner menus with the same light/dark palette as the dialog.
internal fun GalleryCleanupActivity.cleanupDialog() = AlertDialog.Builder(this,
    if (ColorUtils.calculateLuminance(getProperBackgroundColor()) > 0.5)
        R.style.CleanupDialogLight
    else R.style.CleanupDialogDark)

internal fun AlertDialog.Builder.showCleanupDialog(): AlertDialog = show().apply {
    val colors = context.obtainStyledAttributes(intArrayOf(android.R.attr.colorAccent))
    val accent = try { colors.getColor(0, 0) } finally { colors.recycle() }
    val label = ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(ColorUtils.setAlphaComponent(accent, 110), accent)
    )
    for (which in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
        getButton(which)?.setTextColor(label)
    }
}

internal fun GalleryCleanupActivity.chooseSimilar(start: (SimilarOptions) -> Unit) {
    if (!canReadIndex()) return toast(R.string.cleanup_permission)
    val app = applicationContext
    val prefs = duplicatePrefs
    val previous = prefs.getStringSet("similar_albums", null).orEmpty()
    val selected = linkedSetOf<String>()
    val builder = cleanupDialog()
    val view = DialogDuplicateProtectionBinding.inflate(LayoutInflater.from(builder.context))
    val adapter = ArrayAdapter<String>(builder.context, android.R.layout.simple_list_item_multiple_choice)
    view.folders.adapter = adapter
    view.folders.choiceMode = ListView.CHOICE_MODE_MULTIPLE
    val picker = builder.setTitle(R.string.similar_scope)
        .setView(view.root).setPositiveButton(R.string.similar_next, null)
        .setNegativeButton(android.R.string.cancel, null)
        .setNeutralButton(R.string.similar_last, null).showCleanupDialog()
    val next = picker.getButton(AlertDialog.BUTTON_POSITIVE)
    val last = picker.getButton(AlertDialog.BUTTON_NEUTRAL)
    next.isEnabled = false
    last.isVisible = false

    fun configure(total: Int) {
        val setup = cleanupDialog()
        val settings = DialogSimilarOptionsBinding.inflate(LayoutInflater.from(setup.context))
        settings.summary.text = getString(R.string.similar_count, selected.size, total)
        settings.folders.text = selected.joinToString("\n")
        settings.warning.isVisible = total >= 1000
        settings.mode.isEnabled = selected.size > 1
        val restore = selected == previous
        fun setting(key: String, default: Int) = if (restore) prefs.getInt(key, default).coerceIn(0, 2) else default
        settings.mode.setSelection(if (selected.size == 1) 0 else setting("similar_mode", 1))
        settings.detail.setSelection(setting("similar_detail", 1))
        settings.threshold.setSelection(setting("similar_threshold", 1))
        val dialog = setup.setTitle(R.string.similar_title).setView(settings.root)
            .setNegativeButton(R.string.similar_edit, null)
            .setPositiveButton(R.string.similar_start, null).showCleanupDialog()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val options = SimilarOptions(selected.toSet(), AlbumComparison.entries[settings.mode.selectedItemPosition],
                Detail.entries[settings.detail.selectedItemPosition], Similarity.entries[settings.threshold.selectedItemPosition])
            if (!canReadIndex() || options.albums.any { it in protectedAlbums }) {
                dialog.dismiss()
                picker.dismiss()
                return@setOnClickListener toast(R.string.cleanup_changed)
            }
            prefs.edit().putStringSet("similar_albums", options.albums)
                .putInt("similar_mode", options.comparison.ordinal).putInt("similar_detail", options.detail.ordinal)
                .putInt("similar_threshold", options.similarity.ordinal).apply()
            dialog.dismiss()
            picker.dismiss()
            start(options)
        }
    }

    val job = lifecycleScope.launch {
        val albums = try {
            withContext(Dispatchers.IO) { app.similarAlbums() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            picker.dismiss()
            return@launch toast(R.string.cleanup_failed)
        }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !canReadIndex()) {
            picker.dismiss()
            return@launch
        }
        val counts = albums.associate { it.folder to it.total }
        var matches = albums
        fun total() = selected.sumOf { counts.getValue(it) }
        fun update() {
            next.isEnabled = total() >= 2
            view.hint.text = when {
                albums.isEmpty() -> getString(R.string.dup_no_albums)
                selected.isEmpty() -> getString(R.string.similar_scope_hint)
                else -> getString(R.string.similar_count, selected.size, total())
            }
        }
        fun show() {
            matches = albums.filter { it.folder.contains(view.query.text.toString(), ignoreCase = true) }
            view.folders.clearChoices()
            adapter.clear()
            adapter.addAll(matches.map { "${it.folder}  ·  ${it.total}" })
            matches.forEachIndexed { index, album -> if (album.folder in selected) view.folders.setItemChecked(index, true) }
            update()
        }
        view.folders.setOnItemClickListener { _, _, position, _ ->
            val folder = matches[position].folder
            if (view.folders.isItemChecked(position)) selected.add(folder) else selected.remove(folder)
            update()
        }
        last.isVisible = previous.isNotEmpty() && counts.keys.containsAll(previous)
        last.setOnClickListener {
            selected.clear()
            selected.addAll(previous)
            view.query.setText("")
            show()
        }
        view.query.doAfterTextChanged { show() }
        next.setOnClickListener { configure(total()) }
        show()
    }
    picker.setOnDismissListener { job.cancel() }
}
