package org.fossify.gallery.activities

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.addCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import kotlinx.coroutines.*
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.IS_FROM_GALLERY
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.gallery.R
import org.fossify.gallery.adapters.DuplicateAdapter
import org.fossify.gallery.adapters.ReviewRow
import org.fossify.gallery.databinding.ActivityDuplicateReviewBinding
import org.fossify.gallery.extensions.config
import org.fossify.gallery.helpers.PATH
import org.fossify.gallery.helpers.SHOW_ALL
import org.fossify.gallery.index.*
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

class DuplicateReviewActivity : SimpleActivity() {
    private val binding by viewBinding(ActivityDuplicateReviewBinding::inflate)
    private val layout = LinearLayoutManager(this)
    private val selection = DuplicateSelection()
    private val adapter = DuplicateAdapter(selection, ::preview, ::updateSelection) { snapshot.run.scope }
    private var section: DuplicateSection? = null
    private var folders = emptyList<String>()
    private var reference = 0
    private var groups = emptyList<DuplicateGroup>()
    private var listPosition = 0
    private var listOffset = 0
    private var filter = ReviewFilter.ALL
    private val filters = listOf(R.string.dup_every, R.string.dup_pending, R.string.dup_seen)
    private var marking = false
    private var moving = false
    private var loading: Job? = null
    private lateinit var snapshot: DuplicateSnapshot
    private lateinit var catalog: DuplicateCatalog
    private val percent = NumberFormat.getPercentInstance().apply { maximumFractionDigits = 1 }
    private val date = DateFormat.getDateInstance(DateFormat.MEDIUM)
    private val detail get() = folders.isNotEmpty() || section == DuplicateSection.ALL || section == DuplicateSection.IGNORED
    private val orderKey get() = if (detail) "files" else "albums"
    private val descending get() = duplicatePrefs.getBoolean(orderKey + "_desc", true)
    private val order get() = duplicatePrefs.getInt(orderKey, 0)
    private val labels get() = if (detail) listOf(R.string.dup_modified, R.string.dup_size, R.string.dup_name)
        else listOf(R.string.dup_count, R.string.dup_name, R.string.dup_space, R.string.dup_percent)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupEdgeToEdge(padTopSystem = listOf(binding.appbar), padBottomSystem = listOf(binding.content))
        binding.list.layoutManager = layout
        binding.list.adapter = adapter
        binding.sort.setOnClickListener { sort() }
        binding.keep.setOnClickListener { keep(groups) }
        binding.filter.setOnClickListener {
            AlertDialog.Builder(this).setTitle(R.string.dup_review)
                .setSingleChoiceItems(filters.map { getString(it) }.toTypedArray(), filter.ordinal) { dialog, i ->
                    dialog.dismiss()
                    filter = ReviewFilter.entries[i]
                    render()
                    binding.list.scrollToPosition(0)
                }.show()
        }
        binding.clear.setOnClickListener { selection.clear(); refreshSelection() }
        binding.trash.setOnClickListener { confirm() }
        onBackPressedDispatcher.addCallback(this) { back() }
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.appbar, NavigationIcon.Arrow)
        binding.toolbar.setNavigationOnClickListener { back() }
        binding.summary.setTextColor(getProperTextColor())
        if (!moving) load()
    }

    override fun onPause() {
        loading?.cancel()
        binding.list.isVisible = false
        binding.commands.isVisible = false
        binding.trash.isVisible = false
        binding.summary.setText(R.string.cleanup_waiting)
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (binding.list.isVisible && detail) render()
    }

    private fun load() {
        loading?.cancel()
        binding.progress.isVisible = true
        binding.progress.isIndeterminate = true
        binding.list.isVisible = false
        binding.commands.isVisible = false
        binding.trash.isVisible = false
        binding.summary.setText(R.string.cleanup_waiting)
        loading = lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    val job = coroutineContext.job
                    applicationContext.readDuplicates { job.ensureActive() }?.let { it to DuplicateCatalog(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                binding.progress.isVisible = false
                binding.summary.setText(R.string.cleanup_changed)
                return@launch
            }
            binding.progress.isVisible = false
            if (result == null) {
                binding.summary.setText(R.string.dup_none)
                return@launch
            }
            if (::snapshot.isInitialized && snapshot.run != result.first.run) {
                selection.clear()
                section = null
                folders = emptyList()
            }
            snapshot = result.first
            catalog = result.second
            render()
        }
    }

    private fun back() {
        if (moving) return
        if (!binding.list.isVisible || section == null) return finish()
        if (selection.paths.isNotEmpty()) {
            AlertDialog.Builder(this).setMessage(R.string.dup_discard)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.dup_unselect) { _, _ -> selection.clear(); back() }.show()
            return
        }
        if (folders.isNotEmpty()) {
            folders = emptyList()
            render()
            layout.scrollToPositionWithOffset(listPosition, listOffset)
        } else {
            section = null
            render()
            binding.list.scrollToPosition(0)
        }
    }

    private fun title(type: DuplicateSection) = getString(when (type) {
        DuplicateSection.INTERNAL -> R.string.dup_internal
        DuplicateSection.PAIR -> R.string.dup_pair
        DuplicateSection.MULTIPLE -> R.string.dup_multiple
        DuplicateSection.ALL -> R.string.dup_all
        DuplicateSection.IGNORED -> R.string.dup_ignored
    })

    private fun render() = with(binding) {
        val type = section
        toolbar.title = type?.let { title(it) } ?: getString(R.string.dup_results)
        commands.isVisible = type != null
        sort.text = getString(labels[order]) + if (descending) " ↓" else " ↑"
        adapter.readOnly = type == DuplicateSection.IGNORED
        keep.isVisible = detail && !adapter.readOnly
        binding.filter.isVisible = keep.isVisible
        binding.filter.setText(filters[this@DuplicateReviewActivity.filter.ordinal])
        keep.setText(if (folders.size > 1) R.string.dup_keep else R.string.dup_batch)
        groups = emptyList()
        val rows = when {
            type == null -> home()
            !detail -> matches(requireNotNull(type))
            else -> copies(requireNotNull(type))
        }
        keep.isEnabled = groups.isNotEmpty()
        selection.restore(groups, selection.paths.toSet())
        adapter.rows = rows
        list.isVisible = true
        updateSelection()
    }

    private fun home(): List<ReviewRow> {
        val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(snapshot.run.completed))
        binding.summary.text = getString(R.string.dup_summary, catalog.all.size, catalog.count, catalog.bytes.formatSize()) +
            "\n" + getString(R.string.dup_updated, time) +
            if (snapshot.report.skipped == 0) "" else "\n" + getString(R.string.cleanup_skipped, snapshot.report.skipped)
        return buildList {
            for (type in DuplicateSection.entries) {
                val sets = catalog.albums(type)
                val items = when (type) {
                    DuplicateSection.ALL -> catalog.all
                    DuplicateSection.IGNORED -> catalog.ignored
                    else -> sets.flatMap { it.groups }
                }
                if (type == DuplicateSection.IGNORED && items.isEmpty()) continue
                val bytes = items.sumOf { it.savings }.formatSize()
                val info = when (type) {
                    DuplicateSection.INTERNAL -> getString(R.string.dup_inside, sets.size, items.size, bytes)
                    DuplicateSection.PAIR, DuplicateSection.MULTIPLE -> getString(R.string.dup_matches, sets.size, items.size, bytes)
                    else -> getString(R.string.dup_groups, items.size, bytes)
                }
                val open: (() -> Unit)? = if (items.isEmpty()) null else ({
                    filter = ReviewFilter.ALL
                    section = type
                    reference = 0
                    render()
                    binding.list.scrollToPosition(0)
                })
                val pending = if (type == DuplicateSection.IGNORED || items.isEmpty()) "" else
                    getString(R.string.dup_pending_count, items.count { catalog.status(it) == null })
                add(ReviewRow.Card(title(type), pending, info, null, open))
            }
            add(ReviewRow.Heading(getString(R.string.dup_overview)))
        }
    }

    private fun paths(match: AlbumMatch) = match.albums.joinToString("\n") {
        getString(R.string.dup_ratio, it, match.counts[it], snapshot.totals[it], percent.format(match.fractions[it]))
    }

    private fun matches(type: DuplicateSection): List<ReviewRow> {
        val matches = catalog.sorted(type, AlbumOrder.entries[order], descending)
        binding.summary.text = if (matches.isEmpty()) getString(R.string.cleanup_empty) else getString(R.string.dup_overview)
        return matches.map { match ->
            val info = getString(R.string.dup_groups, match.groups.size, match.bytes.formatSize())
            val progress = getString(R.string.dup_pending_count, match.groups.count { catalog.status(it) == null })
            ReviewRow.Card(match.title, paths(match), "$info · $progress", match.groups.first().files.first()) {
                listPosition = layout.findFirstVisibleItemPosition().coerceAtLeast(0)
                listOffset = layout.findViewByPosition(listPosition)?.top ?: 0
                filter = ReviewFilter.ALL
                folders = match.albums
                reference = duplicatePrefs.getInt("reference", 0).coerceIn(0, folders.lastIndex)
                render()
                binding.list.scrollToPosition(0)
            }
        }
    }

    private fun copies(type: DuplicateSection): List<ReviewRow> {
        val side = folders.getOrNull(reference)
        val matching = catalog.groups(type, folders)
        val visible = if (type == DuplicateSection.IGNORED) matching else catalog.filter(matching, filter)
        groups = visible.ordered(CopyOrder.entries[order], descending, side)
        val wide = resources.configuration.screenWidthDp >= 640 && folders.size == 2
        binding.summary.text = if (groups.isEmpty()) getString(R.string.dup_empty_filter) else
            getString(R.string.dup_groups, groups.size, groups.sumOf { it.savings }.formatSize()) +
                "\n" + if (folders.size > 1) folders.albumNames() else getString(R.string.dup_guide)
        return buildList {
            val days = if (order == CopyOrder.MODIFIED.ordinal)
                groups.groupBy { date.format(Date(it.reference(side).stamp.modified)) } else emptyMap()
            var lastDate = ""
            groups.forEachIndexed { index, group ->
                if (order == CopyOrder.MODIFIED.ordinal) {
                    val day = date.format(Date(group.reference(side).stamp.modified))
                    if (day != lastDate) {
                        val batch = days.getValue(day)
                        if (type == DuplicateSection.IGNORED) add(ReviewRow.Heading(day))
                        else add(ReviewRow.Heading(day, getString(R.string.dup_day)) { keep(batch) })
                    }
                    lastDate = day
                }
                add(groupHeading(group, index, size))
                if (wide) {
                    val left = group.files.filter { it.album == folders[0] }
                    val right = group.files.filter { it.album == folders[1] }
                    repeat(maxOf(left.size, right.size)) {
                        add(ReviewRow.Copies(group, listOf(left.getOrNull(it), right.getOrNull(it))))
                    }
                } else {
                    group.files.sortedBy { it.album }.forEachIndexed { i, item ->
                        add(ReviewRow.Copies(group, listOf(item), type != DuplicateSection.MULTIPLE || i == 0))
                    }
                }
            }
        }
    }

    private fun sort() {
        val choices = labels.flatMap { listOf(getString(it) + " ↓", getString(it) + " ↑") }
        val sides = if (folders.size > 1) folders.mapIndexed { i, folder ->
            (if (i == reference) "✓ " else "") + getString(R.string.dup_reference, folder)
        } else emptyList()
        AlertDialog.Builder(this).setTitle(R.string.dup_sort)
            .setSingleChoiceItems((choices + sides).toTypedArray(), order * 2 + if (descending) 0 else 1) { dialog, position ->
                if (position >= choices.size) {
                    reference = position - choices.size
                    duplicatePrefs.edit().putInt("reference", reference).apply()
                } else {
                    duplicatePrefs.edit().putInt(orderKey, position / 2).putBoolean(orderKey + "_desc", position % 2 == 0).apply()
                }
                dialog.dismiss()
                render()
                binding.list.scrollToPosition(0)
            }.show()
    }

    private fun groupHeading(group: DuplicateGroup, index: Int, position: Int): ReviewRow.Heading {
        val state = when (catalog.status(group)) {
            null -> R.string.dup_pending
            true -> R.string.dup_restore
            false -> R.string.dup_seen
        }
        val label = getString(R.string.cleanup_group, index + 1, group.files.size, group.files.first().stamp.size.formatSize())
        return ReviewRow.Heading(label, getString(state) + " ▾") { mark(group, index, position) }
    }

    private fun mark(group: DuplicateGroup, index: Int, row: Int) {
        if (marking) return
        val key = catalog.key(group)
        val options = when (catalog.status(group)) {
            true -> listOf(R.string.dup_restore to null)
            false -> listOf(R.string.dup_mark_pending to null, R.string.dup_ignore to true)
            null -> listOf(R.string.dup_mark_seen to false, R.string.dup_ignore to true)
        }
        AlertDialog.Builder(this).setTitle(R.string.dup_review_scope)
            .setItems(options.map { getString(it.first) }.toTypedArray()) { _, i ->
                val decision = options[i].second
                val old = snapshot
                val oldRows = adapter.rows
                val regroup = catalog.status(group) == true || decision == true
                marking = true
                val position = layout.findFirstVisibleItemPosition().coerceAtLeast(0)
                val offset = layout.findViewByPosition(position)?.top ?: 0
                lifecycleScope.launch {
                    val updated = try {
                        withContext(Dispatchers.IO) {
                            val app = applicationContext
                            val flags = app.libraryIndex.storageRead {
                                val dao = IndexDatabase.get(app).duplicates()
                                dao.mark(old.run, key, decision)
                                if (regroup) dao.reviews().associate { it.identity to it.ignored } else null
                            }
                            flags?.let {
                                val next = old.copy(reviews = it)
                                next to DuplicateCatalog(next)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        return@launch toast(R.string.cleanup_changed)
                    } finally {
                        marking = false
                    }
                    if (snapshot !== old || !binding.list.isVisible) return@launch
                    if (updated == null) {
                        if (decision == null) catalog.reviews.remove(key) else catalog.reviews[key] = decision
                        if (filter == ReviewFilter.ALL && oldRows === adapter.rows) {
                            adapter.replaceHeading(row, groupHeading(group, index, row))
                            return@launch
                        }
                    } else {
                        snapshot = updated.first
                        catalog = updated.second
                    }
                    render()
                    layout.scrollToPositionWithOffset(position.coerceAtMost((adapter.itemCount - 1).coerceAtLeast(0)), offset)
                }
            }.show()
    }

    private fun keep(batch: List<DuplicateGroup>) {
        if (folders.size <= 1) {
            AlertDialog.Builder(this).setTitle(R.string.dup_batch)
                .setItems(arrayOf(getString(R.string.dup_oldest), getString(R.string.dup_newest))) { _, i ->
                    selection.keepByTime(batch, newest = i == 1)
                    refreshSelection()
                }.show()
        } else if (folders.size == 2) {
            AlertDialog.Builder(this).setTitle(R.string.dup_keep)
                .setItems(folders.map { getString(R.string.dup_keep_side, it) }.toTypedArray()) { _, i ->
                    selection.keepAlbums(batch, setOf(folders[i]))
                    refreshSelection()
                }.show()
        } else {
            val keep = mutableSetOf<String>()
            val dialog = AlertDialog.Builder(this).setTitle(R.string.dup_keep_hint)
                .setMultiChoiceItems(folders.toTypedArray(), null as BooleanArray?) { _, i, checked ->
                    if (checked) keep.add(folders[i]) else keep.remove(folders[i])
                }.setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (keep.isEmpty()) return@setOnClickListener toast(R.string.dup_keep_one)
                selection.keepAlbums(batch, keep)
                refreshSelection()
                dialog.dismiss()
            }
        }
    }

    private fun refreshSelection() {
        adapter.notifyDataSetChanged()
        updateSelection()
    }

    private fun updateSelection() {
        binding.clear.isVisible = selection.paths.isNotEmpty()
        binding.filter.isEnabled = selection.paths.isEmpty()
        binding.trash.isVisible = selection.paths.isNotEmpty()
        binding.trash.text = getString(R.string.cleanup_trash, selection.paths.size, selection.bytes.formatSize())
    }

    private fun preview(item: CleanupItem) {
        if (!canReadIndex() || snapshot.run.scope != indexScope(true) || item.album in protectedAlbums) return load()
        startActivity(Intent(this, ViewPagerActivity::class.java)
            .putExtra(PATH, item.path).putExtra(SHOW_ALL, false).putExtra(IS_FROM_GALLERY, true))
    }

    private fun confirm() {
        if (!directFiles()) return toast(R.string.cleanup_readonly)
        if (!config.useRecycleBin) return toast(R.string.cleanup_disabled)
        val paths = selection.paths.toSet()
        val requests = groups.requests(paths)
        if (requests.isEmpty() || requests.size != paths.size) return toast(R.string.cleanup_changed)
        val targets = requests.groupingBy { it.item.album }.eachCount().entries.joinToString("\n") { "${it.key}  × ${it.value}" }
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.dup_destination) + "\n" + targets + "\n\n" +
                getString(R.string.cleanup_confirm, requests.size, selection.bytes.formatSize()))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                handleDeletePasswordProtection {
                    if (libraryIndex.cleanupLocked) toast(R.string.cleanup_scan_busy)
                    else if (!moving && paths == selection.paths && snapshot.run.scope == indexScope(true)) move(requests)
                }
            }.show()
    }

    private fun move(requests: List<TrashRequest>) {
        moving = true
        CleanupTasks.clear()
        selection.clear()
        binding.commands.isVisible = false
        binding.list.isVisible = false
        binding.trash.isVisible = false
        binding.progress.apply {
            isVisible = true
            isIndeterminate = false
            max = requests.size
            progress = 0
        }
        lifecycleScope.launch {
            val job = coroutineContext.job
            try {
                val moved = withContext(Dispatchers.IO) {
                    var last = 0L
                    applicationContext.trash(requests, { job.ensureActive() }, snapshot.run) { done, total ->
                        val now = SystemClock.elapsedRealtime()
                        if (now - last > 150 || done == total) {
                            last = now
                            runOnUiThread {
                                if (job.isActive && moving) {
                                    binding.progress.progress = done
                                    binding.summary.text = getString(R.string.cleanup_moving, done, total)
                                }
                            }
                        }
                    }
                }
                toast(getString(R.string.cleanup_moved, moved, requests.size - moved))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast(R.string.cleanup_move_failed)
            } finally {
                moving = false
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) load()
            }
        }
    }
}
