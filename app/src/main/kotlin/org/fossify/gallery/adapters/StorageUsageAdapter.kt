package org.fossify.gallery.adapters

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.formatSize
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemStorageUsageBinding
import org.fossify.gallery.index.StorageStats
import java.text.NumberFormat
import kotlin.math.roundToInt

internal class StorageUsageAdapter(private val stats: StorageStats) : RecyclerView.Adapter<StorageUsageAdapter.Holder>() {
    private val folders = stats.bySize()
    private val percent = NumberFormat.getPercentInstance().apply { maximumFractionDigits = 2 }

    class Holder(val row: ItemStorageUsageBinding) : RecyclerView.ViewHolder(row.root)

    override fun getItemCount() = folders.size + 2

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemStorageUsageBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.row) {
        val context = root.context
        val color = context.getProperPrimaryColor()
        val text = context.getProperTextColor()
        val folder = folders.getOrNull(position - 2)
        val usage = folder?.value ?: if (position == 0) stats.images else stats.videos
        section.isVisible = position == 2
        section.setTextColor(color)
        label.setTextColor(text)
        label.text = folder?.key?.substringAfterLast('/') ?:
            context.getString(if (position == 0) R.string.cleanup_images else R.string.cleanup_videos)
        path.isVisible = folder != null
        path.setTextColor(text)
        path.text = folder?.key
        amount.setTextColor(text)
        val fraction = usage.share(stats.total)
        amount.text = context.getString(R.string.cleanup_usage, usage.count, usage.bytes.formatSize(), percent.format(fraction))
        share.progressTintList = ColorStateList.valueOf(color)
        share.progress = (fraction * share.max).roundToInt()
    }
}
