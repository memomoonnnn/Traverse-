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
import org.fossify.gallery.adapters.StorageUsageAdapter
import org.fossify.gallery.databinding.ActivityGalleryCleanupBinding
import org.fossify.gallery.databinding.ItemCleanupBinding
import org.fossify.gallery.databinding.DialogLargeFilesBinding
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
    private enum class Mode { STATS, DUPLICATES, LARGE }

    private class Report(
        val stats: StorageStats? = null,
        val groups: List<DuplicateGroup> = emptyList(),
        val large: List<CleanupItem> = emptyList()
    ) {
        val files get() = large.asSequence() + groups.asSequence().flatMap { it.files }
        val bytes = large.sumOf { it.stamp.size } + groups.sumOf { it.savings }
    }

    private var report = Report()
    private var filter = LargeFilter()
    private val selected = hashMapOf<String, Long>()
    private var selectedBytes = 0L
    private val adapter = Results()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupEdgeToEdge(padTopSystem = listOf(binding.appbar), padBottomSystem = listOf(binding.content))
        binding.results.layoutManager = LinearLayoutManager(this)
        binding.results.adapter = adapter
        binding.stats.setOnClickListener { scan(Mode.STATS) }
        binding.duplicates.setOnClickListener {
            if (task == null) scan(Mode.DUPLICATES) else task?.cancel()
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
        if (adapter.itemCount == 0 || task != null) return
        binding.trash.isEnabled = false
        // A preview can change favorites, edit media or hide a directory.
        val snapshot = report
        lifecycleScope.launch {
            val valid = withContext(Dispatchers.IO) {
                runCatching {
                    val visible = StorageVisibility(applicationContext)
                    val checked = hashSetOf<String>()
                    val favorites = favoritesDB.getAllFavoritePaths().toHashSet()
                    canReadIndex() && scope == indexScope(persistentOnly = true) && snapshot.files.all {
                        val file = File(it.path)
                        it.favorite == (it.path in favorites) && stamp(file) == it.stamp &&
                            (!checked.add(file.parent.orEmpty()) || visible.file(file))
                    }
                }.getOrDefault(false)
            }
            if (report === snapshot) {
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
        if (report.stats != null) clearResults(R.string.cleanup_intro)
    }

    private fun clearResults(message: Int) {
        report = Report()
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
            scan(Mode.LARGE)
        }
    }

    private fun summary(mode: Mode): String {
        report.stats?.let {
            return getString(R.string.cleanup_total, it.total.count, it.total.bytes.formatSize()) +
                "\n" + getString(R.string.cleanup_scope)
        }
        if (mode == Mode.DUPLICATES) return if (report.groups.isEmpty()) getString(R.string.cleanup_empty)
            else getString(R.string.cleanup_summary, report.groups.size, report.bytes.formatSize())
        val label = when (filter.kind) {
            MediaKind.ALL -> R.string.cleanup_all
            MediaKind.IMAGES -> R.string.cleanup_images
            MediaKind.VIDEOS -> R.string.cleanup_videos
        }
        return getString(R.string.cleanup_large_summary, getString(label), filter.mib, report.large.size, report.bytes.formatSize())
    }

    private fun scan(mode: Mode) {
        if (!canReadIndex()) {
            clearResults(R.string.cleanup_permission)
            return
        }
        clearResults(R.string.cleanup_sync)
        binding.results.isVisible = true
        binding.trash.isEnabled = true
        scope = indexScope(persistentOnly = true)
        busy(true)
        if (mode != Mode.DUPLICATES) binding.duplicates.setText(android.R.string.cancel)
        task = lifecycleScope.launch {
            val job = coroutineContext.job
            var paused = false
            try {
                val (found, skipped) = withContext(Dispatchers.IO) {
                    val index = applicationContext.libraryIndex
                    check(index.beginCleanup())
                    try {
                        val scan = StorageScan(applicationContext, { !job.isActive }, reporter(job, R.string.cleanup_progress))
                        scan.prepare()
                        val result = when (mode) {
                            Mode.STATS -> Report(stats = scan.statistics())
                            Mode.DUPLICATES -> Report(groups = scan.duplicates())
                            Mode.LARGE -> Report(large = scan.large(filter))
                        }
                        scan.validate()
                        result to scan.skipped
                    } finally {
                        index.endCleanup()
                    }
                }
                check(canReadIndex() && indexScope(persistentOnly = true) == scope)
                report = found
                val summary = summary(mode)
                binding.status.text = if (skipped == 0) summary else "$summary\n" + getString(R.string.cleanup_skipped, skipped)
                if (found.stats == null) adapter.submit() else binding.results.adapter = StorageUsageAdapter(found.stats)
                binding.results.scrollToPosition(0)
                updateSelection()
            } catch (_: CancellationException) {
                paused = mode == Mode.DUPLICATES
                clearResults(if (paused) R.string.cleanup_paused else R.string.cleanup_cancelled)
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
                    if (task == null && snapshot === report && selected.keys == paths && scope == indexScope(persistentOnly = true)) {
                        move(if (snapshot.large.isEmpty()) snapshot.groups.requests(paths) else largeRequests(snapshot.large, paths))
                    }
                }
            }.show()
    }

    private fun move(requests: List<TrashRequest>) {
        moving = true
        clearResults(R.string.cleanup_sync)
        binding.status.text = getString(R.string.cleanup_moving, 0, requests.size)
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
