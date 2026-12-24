package org.fossify.gallery.activities

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.signature.ObjectKey
import kotlinx.coroutines.*
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.IS_FROM_GALLERY
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ActivityGalleryCleanupBinding
import org.fossify.gallery.databinding.ItemCleanupBinding
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.favoritesDB
import org.fossify.gallery.extensions.loadImage
import org.fossify.gallery.helpers.PATH
import org.fossify.gallery.helpers.ROUNDED_CORNERS_SMALL
import org.fossify.gallery.helpers.SHOW_ALL
import org.fossify.gallery.index.*
import java.io.File

class GalleryCleanupActivity : SimpleActivity() {
    private val binding by viewBinding(ActivityGalleryCleanupBinding::inflate)
    private var task: Job? = null
    private var moving = false
    private var scope = ""
    private var groups = emptyList<DuplicateGroup>()
    private val selected = hashMapOf<String, Long>()
    private var selectedBytes = 0L
    private val adapter = Results()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupEdgeToEdge(padTopSystem = listOf(binding.appbar), padBottomSystem = listOf(binding.content))
        binding.results.layoutManager = LinearLayoutManager(this)
        binding.results.adapter = adapter
        binding.duplicates.setOnClickListener {
            if (task == null) scan() else task?.cancel()
        }
        binding.select.setOnClickListener {
            if (selected.isEmpty()) {
                groups.forEach { group ->
                    group.files.drop(1).filterNot { it.favorite }.forEach { selected[it.path] = it.stamp.size }
                }
            } else selected.clear()
            selectedBytes = selected.values.sum()
            adapter.notifyDataSetChanged()
            updateSelection()
        }
        binding.trash.setOnClickListener { confirm() }
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.appbar, NavigationIcon.Arrow)
        updateTextColors(binding.content)
        if (groups.isEmpty() || task != null) return
        binding.trash.isEnabled = false
        // A preview can change favorites, edit media or hide a directory.
        val snapshot = groups
        lifecycleScope.launch {
            val valid = withContext(Dispatchers.IO) {
                runCatching {
                    val visible = StorageVisibility(applicationContext)
                    val checked = hashSetOf<String>()
                    val favorites = favoritesDB.getAllFavoritePaths().toHashSet()
                    canReadIndex() && scope == indexScope() && snapshot.all { group ->
                        group.files.all {
                            val file = File(it.path)
                            it.favorite == (it.path in favorites) && stamp(file) == it.stamp &&
                                (!checked.add(file.parent.orEmpty()) || visible.file(file))
                        }
                    }
                }.getOrDefault(false)
            }
            if (groups === snapshot) {
                if (!valid) clearResults(R.string.cleanup_changed)
                binding.trash.isEnabled = true
                binding.results.isVisible = true
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!moving) task?.cancel()
        binding.results.isVisible = false
    }

    private fun clearResults(message: Int) {
        groups = emptyList()
        selected.clear()
        selectedBytes = 0
        binding.status.setText(message)
        adapter.submit()
        updateSelection()
    }

    private fun busy(value: Boolean) {
        binding.progress.isVisible = value
        binding.progress.isIndeterminate = true
        binding.duplicates.isEnabled = !moving
        binding.duplicates.setText(if (value && !moving) R.string.cleanup_pause else R.string.cleanup_duplicates)
    }

    private fun reporter(job: Job, message: Int): (Int, Int) -> Unit {
        var last = 0L
        return { done, total ->
            val now = SystemClock.elapsedRealtime()
            if (now - last >= 150 || done == total) {
                last = now
                runOnUiThread {
                    if (job.isActive && task === job) {
                        binding.progress.isIndeterminate = false
                        binding.progress.max = total
                        binding.progress.progress = done
                        binding.status.text = getString(message, done, total)
                    }
                }
            }
        }
    }

    private fun scan() {
        if (!canReadIndex()) {
            clearResults(R.string.cleanup_permission)
            return
        }
        clearResults(R.string.cleanup_sync)
        binding.results.isVisible = true
        binding.trash.isEnabled = true
        scope = indexScope()
        busy(true)
        task = lifecycleScope.launch {
            val job = coroutineContext.job
            var paused = false
            try {
                val (found, skipped) = withContext(Dispatchers.IO) {
                    val scan = StorageScan(applicationContext, { !job.isActive }, reporter(job, R.string.cleanup_progress))
                    scan.prepare()
                    scan.duplicates() to scan.skipped
                }
                check(canReadIndex() && indexScope() == scope)
                groups = found
                val summary = if (groups.isEmpty()) getString(R.string.cleanup_empty)
                    else getString(R.string.cleanup_summary, groups.size, groups.sumOf { it.savings }.formatSize())
                binding.status.text = if (skipped == 0) summary else "$summary\n" + getString(R.string.cleanup_skipped, skipped)
                adapter.submit()
                binding.results.scrollToPosition(0)
                updateSelection()
            } catch (_: CancellationException) {
                paused = true
                clearResults(R.string.cleanup_paused)
            } catch (_: Exception) {
                clearResults(R.string.cleanup_failed)
            } finally {
                task = null
                busy(false)
                if (paused) binding.duplicates.setText(R.string.cleanup_resume)
            }
        }
    }

    private fun updateSelection() {
        binding.select.isVisible = groups.isNotEmpty() && (selected.isNotEmpty() || groups.first().savings > 0)
        binding.select.setText(if (selected.isEmpty()) R.string.cleanup_select else R.string.cleanup_clear)
        binding.trash.isVisible = selected.isNotEmpty()
        binding.trash.text = getString(R.string.cleanup_trash, selected.size, selectedBytes.formatSize())
    }

    private fun confirm() {
        if (!directFiles()) return toast(R.string.cleanup_readonly)
        if (!config.useRecycleBin) return toast(R.string.cleanup_disabled)
        val snapshot = groups
        val paths = selected.keys.toSet()
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.cleanup_confirm, paths.size, selectedBytes.formatSize()))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                handleDeletePasswordProtection {
                    if (task == null && snapshot === groups && selected.keys == paths && scope == indexScope()) {
                        move(groups.requests(paths))
                    }
                }
            }.show()
    }

    private fun move(requests: List<TrashRequest>) {
        moving = true
        clearResults(R.string.cleanup_sync)
        busy(true)
        task = lifecycleScope.launch {
            val job = coroutineContext.job
            try {
                val moved = withContext(Dispatchers.IO) {
                    applicationContext.trash(requests, { job.ensureActive() }, reporter(job, R.string.cleanup_moving))
                }
                binding.status.text = getString(R.string.cleanup_moved, moved, requests.size - moved)
            } catch (_: Exception) {
                binding.status.setText(R.string.cleanup_move_failed)
            } finally {
                moving = false
                task = null
                busy(false)
            }
        }
    }

    private class Holder(val row: ItemCleanupBinding) : RecyclerView.ViewHolder(row.root)
    private class Row(val file: CleanupItem, val group: DuplicateGroup, val number: Int)

    private inner class Results : RecyclerView.Adapter<Holder>() {
        private val rows = arrayListOf<Row>()

        fun submit() {
            rows.clear()
            groups.forEachIndexed { index, group ->
                group.files.forEach { rows.add(Row(it, group, index + 1)) }
            }
            notifyDataSetChanged()
        }

        override fun getItemCount() = rows.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemCleanupBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.row) {
            val row = rows[position]
            val item = row.file
            val file = File(item.path)
            val text = getProperTextColor()
            groupTitle.isVisible = row.group.files.first() === item
            groupTitle.setTextColor(getProperPrimaryColor())
            groupTitle.text = getString(R.string.cleanup_group, row.number, row.group.files.size, item.stamp.size.formatSize())
            filename.setTextColor(text)
            filename.text = file.name
            folder.setTextColor(text)
            folder.text = file.parent
            info.setTextColor(getProperPrimaryColor())
            info.isVisible = item.favorite
            info.setText(R.string.cleanup_favorite)
            loadImage(item.type, item.path, thumbnail, false, true, ROUNDED_CORNERS_SMALL, ObjectKey(item.stamp))
            preview.setOnClickListener {
                if (!canReadIndex() || scope != indexScope()) return@setOnClickListener clearResults(R.string.cleanup_changed)
                startActivity(Intent(this@GalleryCleanupActivity, ViewPagerActivity::class.java)
                    .putExtra(PATH, item.path).putExtra(SHOW_ALL, false).putExtra(IS_FROM_GALLERY, true))
            }
            choose.contentDescription = getString(R.string.cleanup_choose, file.name)
            choose.isEnabled = !item.favorite
            choose.isChecked = item.path in selected
            choose.setOnClickListener {
                if (choose.isChecked) {
                    selected[item.path] = item.stamp.size
                    if (row.group.keeper(selected.keys) == null) {
                        selected.remove(item.path)
                        choose.isChecked = false
                        toast(R.string.cleanup_keep)
                        return@setOnClickListener
                    }
                    selectedBytes += item.stamp.size
                } else selectedBytes -= selected.remove(item.path) ?: 0L
                updateSelection()
            }
        }
    }
}
