package org.fossify.gallery.activities

import android.widget.ArrayAdapter
import android.widget.ListView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.fossify.commons.extensions.toast
import org.fossify.gallery.R
import org.fossify.gallery.databinding.DialogDuplicateProtectionBinding
import org.fossify.gallery.index.*

internal fun GalleryCleanupActivity.chooseProtectedAlbums(changed: () -> Unit) {
    if (!canReadIndex()) return toast(R.string.cleanup_permission)
    val app = applicationContext
    val old = app.protectedAlbums
    val selected = old.toMutableSet()
    val builder = cleanupDialog()
    val view = DialogDuplicateProtectionBinding.inflate(android.view.LayoutInflater.from(builder.context))
    val adapter = ArrayAdapter<String>(builder.context, android.R.layout.simple_list_item_multiple_choice)
    view.folders.adapter = adapter
    view.folders.choiceMode = ListView.CHOICE_MODE_MULTIPLE
    view.folders.setOnItemClickListener { _, _, position, _ ->
        val folder = requireNotNull(adapter.getItem(position))
        if (view.folders.isItemChecked(position)) selected.add(folder) else selected.remove(folder)
    }
    val dialog = builder.setTitle(R.string.dup_protect)
        .setView(view.root)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(android.R.string.ok) { _, _ ->
            if (libraryIndex.cleanupLocked || !canReadIndex()) return@setPositiveButton toast(R.string.cleanup_scan_busy)
            if (old != selected) {
                app.protectedAlbums = selected
                changed()
            }
        }.showCleanupDialog()
    val job = lifecycleScope.launch {
        val folders = try {
            withContext(Dispatchers.IO) {
                val visible = StorageVisibility(app)
                val indexed = app.libraryIndex.storageRead { it.storageAlbums() }.map { it.folder }
                (indexed + old).distinct().filter { visible.folder(it) }.sortedWith(
                    compareByDescending<String> { it in old }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.substringAfterLast('/') }
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            dialog.dismiss()
            return@launch toast(R.string.cleanup_failed)
        }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !canReadIndex()) {
            dialog.dismiss()
            return@launch
        }
        fun show(query: String) {
            val matches = folders.filter { it.contains(query, ignoreCase = true) }
            view.folders.clearChoices()
            adapter.clear()
            adapter.addAll(matches)
            matches.forEachIndexed { index, folder -> if (folder in selected) view.folders.setItemChecked(index, true) }
            view.hint.setText(if (folders.isEmpty()) R.string.dup_no_albums else R.string.dup_protect_hint)
        }
        view.query.doAfterTextChanged { show(it.toString()) }
        show(view.query.text.toString())
    }
    dialog.setOnDismissListener { job.cancel() }
}
