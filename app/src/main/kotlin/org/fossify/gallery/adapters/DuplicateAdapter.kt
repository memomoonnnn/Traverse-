package org.fossify.gallery.adapters

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.signature.ObjectKey
import org.fossify.commons.extensions.*
import org.fossify.gallery.R
import org.fossify.gallery.databinding.*
import org.fossify.gallery.extensions.loadImage
import org.fossify.gallery.helpers.ROUNDED_CORNERS_SMALL
import org.fossify.gallery.index.*
import java.text.DateFormat
import java.util.Date

internal sealed interface ReviewRow {
    class Card(val label: String, val paths: String, val detail: String, val cover: CleanupItem?, val open: (() -> Unit)?) : ReviewRow
    class Heading(val title: String, var label: String? = null, val click: (() -> Unit)? = null) : ReviewRow
    class Copies(val group: DuplicateGroup, val items: List<CleanupItem?>, val thumbnail: Boolean = true) : ReviewRow
}

internal class DuplicateAdapter(
    val selection: DuplicateSelection,
    val preview: (CleanupItem) -> Unit,
    val changed: () -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var drag: DuplicateDrag? = null
    var readOnly = false
    var rows = emptyList<ReviewRow>()
        set(value) {
            drag?.stop()
            field = value
            notifyDataSetChanged()
        }
    fun replaceHeading(position: Int, header: ReviewRow.Heading) {
        (rows[position] as ReviewRow.Heading).label = header.label
        notifyItemChanged(position)
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        val listener = DuplicateDrag(recyclerView, selection) { x, y, selecting ->
            dragAt(recyclerView, x, y, selecting)
        }
        drag = listener
        recyclerView.addOnItemTouchListener(listener)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        drag?.let {
            it.stop()
            recyclerView.removeOnItemTouchListener(it)
        }
        drag = null
        super.onDetachedFromRecyclerView(recyclerView)
    }

    private fun dragAt(list: RecyclerView, x: Float, y: Float, selecting: Boolean) {
        if (readOnly) return
        val child = list.findChildViewUnder(x, y) ?: return
        val holder = list.getChildViewHolder(child) as? Copies ?: return
        val row = rows.getOrNull(holder.bindingAdapterPosition) as? ReviewRow.Copies ?: return
        for ((index, cell) in holder.cells.withIndex()) {
            val item = row.items[index] ?: continue
            val localX = x - child.x - cell.root.x
            val localY = y - child.y - cell.root.y
            if (localX < cell.pick.left || localX >= cell.pick.right || localY < 0 || localY >= cell.root.height) continue
            if ((item.path in selection.paths) == selecting || !selection.set(row.group, item, selecting)) return
            paint(cell, item, child.context.getProperPrimaryColor(), child.context.getProperTextColor())
            changed()
            return
        }
    }

    private val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    private class Card(val view: ItemDuplicateCardBinding) : RecyclerView.ViewHolder(view.root)
    private class Heading(val view: ItemDuplicateHeadingBinding) : RecyclerView.ViewHolder(view.root)
    private class Copies(parent: LinearLayout, val cells: List<ItemDuplicateCopyBinding>) : RecyclerView.ViewHolder(parent)

    override fun getItemCount() = rows.size
    override fun getItemViewType(position: Int) = when (val row = rows[position]) {
        is ReviewRow.Card -> 0
        is ReviewRow.Heading -> 1
        is ReviewRow.Copies -> 1 + row.items.size
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            0 -> Card(ItemDuplicateCardBinding.inflate(inflater, parent, false))
            1 -> Heading(ItemDuplicateHeadingBinding.inflate(inflater, parent, false))
            else -> {
                val line = LinearLayout(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    isBaselineAligned = false
                }
                Copies(line, List(viewType - 1) {
                    ItemDuplicateCopyBinding.inflate(inflater, line, false).also {
                        line.addView(it.root, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    }
                })
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val context = holder.itemView.context
        val text = context.getProperTextColor()
        val accent = context.getProperPrimaryColor()
        when (holder) {
            is Card -> with(holder.view) {
                val row = rows[position] as ReviewRow.Card
                title.setTextColor(text)
                title.text = row.label
                path.isVisible = row.paths.isNotEmpty()
                path.setTextColor(text)
                path.text = row.paths
                detail.setTextColor(accent)
                detail.text = row.detail
                cover.isVisible = row.cover != null
                row.cover?.let { context.loadImage(it.type, it.path, cover, false, true, ROUNDED_CORNERS_SMALL, ObjectKey(it.stamp)) }
                arrow.setTextColor(text)
                arrow.isVisible = row.open != null
                root.alpha = if (row.open == null) .55f else 1f
                root.setOnClickListener { row.open?.invoke() }
                root.isEnabled = row.open != null
            }
            is Heading -> with(holder.view) {
                val row = rows[position] as ReviewRow.Heading
                title.text = row.title
                title.setTextColor(accent)
                action.isVisible = row.click != null
                action.text = row.label
                action.setTextColor(accent)
                action.setOnClickListener { row.click?.invoke() }
            }
            is Copies -> {
                val row = rows[position] as ReviewRow.Copies
                holder.cells.forEachIndexed { i, cell ->
                    val item = row.items[i]
                    cell.root.visibility = if (item == null) View.INVISIBLE else View.VISIBLE
                    if (item != null) bindCopy(cell, row, item, text, accent)
                }
            }
        }
    }

    private fun bindCopy(cell: ItemDuplicateCopyBinding, row: ReviewRow.Copies, item: CleanupItem, text: Int, accent: Int) = with(cell) {
        val context = root.context
        name.text = item.path.substringAfterLast('/')
        name.setTextColor(text)
        folder.text = item.album
        folder.setTextColor(text)
        modified.text = date.format(Date(item.stamp.modified))
        modified.setTextColor(text)
        thumbnail.isVisible = row.thumbnail
        if (row.thumbnail) context.loadImage(item.type, item.path, thumbnail, false, true, ROUNDED_CORNERS_SMALL, ObjectKey(item.stamp))
        preview.setColorFilter(accent)
        preview.contentDescription = context.getString(R.string.dup_preview) + " " + name.text
        preview.setOnClickListener { this@DuplicateAdapter.preview(item) }
        paint(cell, item, accent, text)
        pick.setOnLongClickListener {
            if (drag?.begin(row.group, item) == true) {
                paint(cell, item, accent, text)
                changed()
            } else context.toast(R.string.cleanup_keep)
            true
        }
        pick.setOnClickListener {
            if (selection.set(row.group, item, item.path !in selection.paths)) {
                paint(cell, item, accent, text)
                changed()
            } else context.toast(R.string.cleanup_keep)
        }
    }

    private fun paint(cell: ItemDuplicateCopyBinding, item: CleanupItem, accent: Int, text: Int) = with(cell) {
        val chosen = item.path in selection.paths
        root.setBackgroundColor(if (chosen) ColorUtils.setAlphaComponent(accent, 44) else Color.TRANSPARENT)
        check.isChecked = chosen
        check.isVisible = !readOnly
        check.isEnabled = !item.favorite
        pick.isSelected = chosen
        pick.isEnabled = !readOnly && !item.favorite
        state.setTextColor(if (chosen || item.favorite) accent else text)
        state.alpha = if (chosen || item.favorite) 1f else .65f
        state.setText(when {
            item.favorite -> R.string.cleanup_favorite
            chosen -> R.string.dup_picked
            else -> R.string.dup_retained
        })
    }
}
