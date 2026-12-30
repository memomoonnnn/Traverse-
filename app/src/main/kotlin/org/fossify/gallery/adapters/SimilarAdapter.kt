package org.fossify.gallery.adapters

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.signature.ObjectKey
import org.fossify.commons.extensions.*
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemDuplicateCopyBinding
import org.fossify.gallery.databinding.ItemDuplicateHeadingBinding
import org.fossify.gallery.extensions.loadImage
import org.fossify.gallery.helpers.ROUNDED_CORNERS_SMALL
import org.fossify.gallery.index.*
import java.text.DateFormat
import java.util.Date

internal class SimilarAdapter(
    private val selected: Map<String, Long>,
    private val preview: (CleanupItem) -> Unit,
    private val toggle: (CleanupItem) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
    private class Header(val view: ItemDuplicateHeadingBinding) : RecyclerView.ViewHolder(view.root)
    private class Photo(val view: ItemDuplicateCopyBinding) : RecyclerView.ViewHolder(view.root)

    var pairs = emptyList<SimilarPair>()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    override fun getItemCount() = pairs.size * 3
    override fun getItemViewType(position: Int) = if (position % 3 == 0) 0 else 1
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == 0) Header(ItemDuplicateHeadingBinding.inflate(inflater, parent, false))
        else Photo(ItemDuplicateCopyBinding.inflate(inflater, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val pair = pairs[position / 3]
        val context = holder.itemView.context
        val text = context.getProperTextColor()
        val accent = context.getProperPrimaryColor()
        if (holder is Header) {
            holder.view.title.setTextColor(accent)
            holder.view.title.text = context.getString(R.string.similar_pair, position / 3 + 1, pair.score)
            return
        }
        val item = if (position % 3 == 1) pair.first else pair.second
        with((holder as Photo).view) {
            val chosen = item.path in selected
            name.text = item.path.substringAfterLast('/')
            name.setTextColor(text)
            folder.text = item.album
            folder.setTextColor(text)
            modified.text = date.format(Date(item.stamp.modified)) + " · " + item.stamp.size.formatSize()
            modified.setTextColor(text)
            context.loadImage(item.type, item.path, thumbnail, false, true, ROUNDED_CORNERS_SMALL, ObjectKey(item.stamp))
            preview.setColorFilter(accent)
            preview.contentDescription = context.getString(R.string.dup_preview) + " " + name.text
            preview.setOnClickListener { this@SimilarAdapter.preview(item) }
            root.setBackgroundColor(if (chosen) ColorUtils.setAlphaComponent(accent, 44) else Color.TRANSPARENT)
            check.isChecked = chosen
            check.isEnabled = !item.favorite
            pick.isSelected = chosen
            pick.isEnabled = !item.favorite
            pick.setOnClickListener { toggle(item) }
            state.setTextColor(if (chosen || item.favorite) accent else text)
            state.setText(when {
                item.favorite -> R.string.cleanup_favorite
                chosen -> R.string.dup_picked
                else -> R.string.dup_retained
            })
        }
    }
}
