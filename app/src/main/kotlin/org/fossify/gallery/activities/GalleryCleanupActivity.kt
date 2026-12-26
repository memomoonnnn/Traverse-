package org.fossify.gallery.activities

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collectLatest
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.signature.ObjectKey
import kotlinx.coroutines.*
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.IS_FROM_GALLERY
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.gallery.R
import org.fossify.gallery.adapters.StorageUsageAdapter
import org.fossify.gallery.databinding.ActivityGalleryCleanupBinding
import org.fossify.gallery.databinding.ItemCleanupBinding
import org.fossify.gallery.databinding.DialogLargeFilesBinding
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.loadImage
import org.fossify.gallery.helpers.PATH
import org.fossify.gallery.helpers.ROUNDED_CORNERS_SMALL
import org.fossify.gallery.helpers.SHOW_ALL
import org.fossify.gallery.index.*
import java.io.File

class GalleryCleanupActivity : SimpleActivity() {
    private val binding by viewBinding(ActivityGalleryCleanupBinding::inflate)
    private var moving = false
    private var scope = ""
    private var report = CleanupReport()
    private var displayed = 0L
    private var filter = LargeFilter()
    private val selected = hashMapOf<String, Long>()
    private var selectedBytes = 0L
    private val adapter = Results()
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) CleanupNotifications.show(applicationContext, CleanupTasks.state.value, force = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupEdgeToEdge(padTopSystem = listOf(binding.appbar), padBottomSystem = listOf(binding.content))
        binding.results.layoutManager = LinearLayoutManager(this)
        binding.results.adapter = adapter
        binding.stats.setOnClickListener { scan(CleanupMode.STATS) }
        binding.duplicates.setOnClickListener {
            when (CleanupTasks.state.value.phase) {
                CleanupPhase.RUNNING -> CleanupTasks.pause(true)
                CleanupPhase.PAUSED -> CleanupTasks.pause(false)
                else -> scan(CleanupMode.DUPLICATES)
            }
        }
        binding.cancelScan.setOnClickListener { CleanupTasks.cancel() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                CleanupTasks.state.collectLatest { render(it) }
            }
        }
        binding.protect.setOnClickListener {
            chooseProtectedAlbums {
                if (CleanupTasks.state.value.mode == CleanupMode.DUPLICATES) CleanupTasks.clear()
                toast(R.string.dup_protect_saved)
            }
        }
        binding.large.setOnClickListener { chooseFilter() }
        binding.select.setOnClickListener {
            if (selected.isEmpty()) {
                report.groups.forEach { group ->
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
        CleanupTasks.browsing(0)
    }

    override fun onPause() {
        CleanupTasks.browsing(3)
        binding.results.isVisible = false
        super.onPause()
    }

    private suspend fun render(state: CleanupState) {
        if (moving) return
        val phase = state.phase
        busy(phase.active)
        binding.cancelScan.isVisible = phase.active
        binding.cancelScan.isEnabled = phase != CleanupPhase.STOPPING
        binding.duplicates.isEnabled = phase != CleanupPhase.STOPPING && phase != CleanupPhase.BACKGROUND
        if (phase.active) {
            if (displayed != state.id) clearResults(R.string.cleanup_sync)
            displayed = state.id
            if (phase == CleanupPhase.PAUSED) binding.duplicates.setText(R.string.cleanup_resume)
            val message = when (phase) {
                CleanupPhase.STOPPING -> R.string.cleanup_stopping
                CleanupPhase.PAUSED -> R.string.cleanup_manual_pause
                CleanupPhase.BACKGROUND -> R.string.cleanup_auto_pause
                else -> if (state.total == 0) R.string.cleanup_sync else R.string.cleanup_progress
            }
            binding.progress.isIndeterminate = state.total == 0
            if (state.total > 0) {
                binding.progress.max = state.total
                binding.progress.progress = state.done
            }
            binding.status.text = getString(message, state.done, state.total)
            return
        }
        val found = state.report
        if (found == null) {
            when (phase) {
                CleanupPhase.CANCELLED -> clearResults(R.string.cleanup_cancelled)
                CleanupPhase.FAILED -> clearResults(R.string.cleanup_failed)
                else -> if (displayed != 0L) clearResults(R.string.cleanup_intro)
            }
            return
        }
        val same = displayed == state.id && adapter.itemCount > 0
        if (displayed != state.id) clearResults(R.string.cleanup_waiting)
        binding.trash.isEnabled = false
        binding.results.isVisible = false
        binding.status.setText(R.string.cleanup_waiting)
        val checked = try {
            withContext(Dispatchers.IO) {
                val job = coroutineContext.job
                found.checked(applicationContext, state.scope) { job.ensureActive() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            clearResults(R.string.cleanup_changed)
            return
        }
        if (CleanupTasks.state.value !== state) return
        scope = state.scope
        filter = state.filter
        displayed = state.id
        report = checked
        // A preview can change a favorite or remove the last unselected copy.
        if (same && selected.isNotEmpty()) {
            val valid = if (checked.groups.isEmpty()) largeRequests(checked.large, selected.keys)
                else checked.groups.requests(selected.keys)
            selected.clear()
            valid.forEach { selected[it.item.path] = it.item.stamp.size }
            selectedBytes = selected.values.sum()
        }
        val summary = summary(state.mode)
        binding.status.text = if (checked.skipped == 0) summary else "$summary\n" + getString(R.string.cleanup_skipped, checked.skipped)
        if (checked.stats == null) adapter.submit() else binding.results.adapter = StorageUsageAdapter(checked.stats)
        if (!same) binding.results.scrollToPosition(0)
        binding.trash.isEnabled = true
        binding.results.isVisible = true
        updateSelection()
    }

    private fun clearResults(message: Int) {
        report = CleanupReport()
        displayed = 0L
        selected.clear()
        selectedBytes = 0
        binding.status.setText(message)
        adapter.submit()
        if (binding.results.adapter !== adapter) binding.results.adapter = adapter
        updateSelection()
    }

    private fun busy(value: Boolean) {
        binding.progress.isVisible = value
        binding.progress.isIndeterminate = true
        binding.stats.isEnabled = !value
        binding.large.isEnabled = !value
        binding.protect.isEnabled = !value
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
                    if (job.isActive && moving) {
                        binding.progress.isIndeterminate = false
                        binding.progress.max = total
                        binding.progress.progress = done
                        binding.status.text = getString(message, done, total)
                    }
                }
            }
        }
    }

    private fun chooseFilter() {
        val dialog = DialogLargeFilesBinding.inflate(layoutInflater)
        dialog.minimum.setText(filter.mib.toString())
        dialog.kind.check(when (filter.kind) {
            MediaKind.ALL -> dialog.all.id
            MediaKind.IMAGES -> dialog.images.id
            MediaKind.VIDEOS -> dialog.videos.id
        })
        val picker = AlertDialog.Builder(this)
            .setTitle(R.string.cleanup_large)
            .setView(dialog.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .show()
        picker.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val mib = dialog.minimum.text.toString().toIntOrNull()
            if (mib == null || mib <= 0) {
                dialog.minimum.error = getString(R.string.cleanup_invalid_size)
                return@setOnClickListener
            }
            val kind = when (dialog.kind.checkedRadioButtonId) {
                dialog.images.id -> MediaKind.IMAGES
                dialog.videos.id -> MediaKind.VIDEOS
                else -> MediaKind.ALL
            }
            filter = LargeFilter(mib, kind)
            picker.dismiss()
            scan(CleanupMode.LARGE)
        }
    }

    private fun summary(mode: CleanupMode): String {
        report.stats?.let {
            return getString(R.string.cleanup_total, it.total.count, it.total.bytes.formatSize()) +
                "\n" + getString(R.string.cleanup_scope)
        }
        if (mode == CleanupMode.DUPLICATES) return if (report.groups.isEmpty()) getString(R.string.cleanup_empty)
            else getString(R.string.cleanup_summary, report.groups.size, report.bytes.formatSize())
        val label = when (filter.kind) {
            MediaKind.ALL -> R.string.cleanup_all
            MediaKind.IMAGES -> R.string.cleanup_images
            MediaKind.VIDEOS -> R.string.cleanup_videos
        }
        return getString(R.string.cleanup_large_summary, getString(label), filter.mib, report.large.size, report.bytes.formatSize())
    }

    private fun scan(mode: CleanupMode) {
        if (moving) return
        if (!canReadIndex()) {
            clearResults(R.string.cleanup_permission)
            return
        }
        if (!CleanupTasks.start(this, mode, filter)) return toast(R.string.cleanup_scan_busy)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            val preferences = getPreferences(MODE_PRIVATE)
            if (!preferences.getBoolean("asked_notifications", false)) {
                preferences.edit().putBoolean("asked_notifications", true).apply()
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun updateSelection() {
        binding.select.isVisible = selected.isNotEmpty() || report.groups.isNotEmpty() && report.bytes > 0
        binding.select.setText(if (selected.isEmpty()) R.string.cleanup_select else R.string.cleanup_clear)
        binding.trash.isVisible = selected.isNotEmpty()
        binding.trash.text = getString(R.string.cleanup_trash, selected.size, selectedBytes.formatSize())
    }

    private fun confirm() {
        if (!directFiles()) return toast(R.string.cleanup_readonly)
        if (!config.useRecycleBin) return toast(R.string.cleanup_disabled)
        val snapshot = report
        val paths = selected.keys.toSet()
        val warning = if (snapshot.large.isEmpty()) "" else getString(R.string.cleanup_large_warning) + "\n\n"
        AlertDialog.Builder(this)
            .setMessage(warning + getString(R.string.cleanup_confirm, paths.size, selectedBytes.formatSize()))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                handleDeletePasswordProtection {
                    if (!moving && !libraryIndex.cleanupLocked && snapshot === report && selected.keys == paths && scope == indexScope(persistentOnly = true)) {
                        move(if (snapshot.large.isEmpty()) snapshot.groups.requests(paths) else largeRequests(snapshot.large, paths))
                    }
                }
            }.show()
    }

    private fun move(requests: List<TrashRequest>) {
        moving = true
        CleanupTasks.clear()
        clearResults(R.string.cleanup_sync)
        binding.status.text = getString(R.string.cleanup_moving, 0, requests.size)
        busy(true)
        lifecycleScope.launch {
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
                busy(false)
            }
        }
    }

    private class Holder(val row: ItemCleanupBinding) : RecyclerView.ViewHolder(row.root)
    private class Row(val file: CleanupItem, val group: DuplicateGroup?, val number: Int)

    private inner class Results : RecyclerView.Adapter<Holder>() {
        private val rows = arrayListOf<Row>()

        fun submit() {
            rows.clear()
            report.groups.forEachIndexed { index, group ->
                group.files.forEach { rows.add(Row(it, group, index + 1)) }
            }
            notifyDataSetChanged()
        }

        override fun getItemCount() = rows.size + report.large.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemCleanupBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.row) {
            val row = rows.getOrNull(position) ?: Row(report.large[position], null, 0)
            val item = row.file
            val file = File(item.path)
            val text = getProperTextColor()
            groupTitle.isVisible = row.group?.files?.first() === item
            groupTitle.setTextColor(getProperPrimaryColor())
            if (row.group != null) groupTitle.text = getString(R.string.cleanup_group, row.number, row.group.files.size, item.stamp.size.formatSize())
            filename.setTextColor(text)
            filename.text = file.name
            folder.setTextColor(text)
            folder.text = file.parent
            info.setTextColor(getProperPrimaryColor())
            info.isVisible = item.favorite || row.group == null
            info.text = listOfNotNull(
                item.stamp.size.formatSize().takeIf { row.group == null },
                getString(R.string.cleanup_favorite).takeIf { item.favorite }
            ).joinToString(" · ")
            loadImage(item.type, item.path, thumbnail, false, true, ROUNDED_CORNERS_SMALL, ObjectKey(item.stamp))
            preview.setOnClickListener {
                if (!canReadIndex() || scope != indexScope(persistentOnly = true)) return@setOnClickListener clearResults(R.string.cleanup_changed)
                startActivity(Intent(this@GalleryCleanupActivity, ViewPagerActivity::class.java)
                    .putExtra(PATH, item.path).putExtra(SHOW_ALL, false).putExtra(IS_FROM_GALLERY, true))
            }
            choose.contentDescription = getString(R.string.cleanup_choose, file.name)
            choose.isEnabled = !item.favorite
            choose.isChecked = item.path in selected
            choose.setOnClickListener {
                if (choose.isChecked) {
                    selected[item.path] = item.stamp.size
                    if (row.group != null && row.group.keeper(selected.keys) == null) {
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
