package org.fossify.gallery.adapters

import android.view.MotionEvent
import androidx.recyclerview.widget.RecyclerView
import org.fossify.gallery.index.CleanupItem
import org.fossify.gallery.index.DuplicateGroup
import org.fossify.gallery.index.DuplicateSelection
import kotlin.math.abs

// A long press fixes the direction for the gesture. Revisiting a row never toggles it twice.
internal class DuplicateDrag(
    private val list: RecyclerView,
    private val selection: DuplicateSelection,
    private val hit: (Float, Float, Boolean) -> Unit
) : RecyclerView.SimpleOnItemTouchListener(), Runnable {
    private var selecting: Boolean? = null
    private var x = 0f
    private var y = 0f
    private val density = list.resources.displayMetrics.density
    private val edge = 48 * density

    fun begin(group: DuplicateGroup, item: CleanupItem): Boolean {
        val select = item.path !in selection.paths
        if (!selection.set(group, item, select)) return false
        selecting = select
        return true
    }

    fun stop() {
        selecting = null
        list.removeCallbacks(this)
    }

    override fun onInterceptTouchEvent(rv: RecyclerView, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stop()
                x = event.x
                y = event.y
            }
            MotionEvent.ACTION_MOVE -> if (selecting != null) {
                move(event)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> stop()
        }
        return false
    }

    override fun onTouchEvent(rv: RecyclerView, event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_MOVE) move(event) else stop()
    }

    private fun move(event: MotionEvent) {
        val select = selecting ?: return
        // Sample between events so a fast stroke still visits short rows.
        val steps = (maxOf(abs(event.x - x), abs(event.y - y)) / (24 * density)).toInt() + 1
        for (i in 1..steps) hit(x + (event.x - x) * i / steps, y + (event.y - y) * i / steps, select)
        x = event.x
        y = event.y
        list.removeCallbacks(this)
        list.postOnAnimation(this)
    }

    override fun run() {
        val select = selecting ?: return
        val direction = when {
            y < edge -> -1
            y > list.height - edge -> 1
            else -> return
        }
        if (!list.isShown || !list.canScrollVertically(direction)) return
        list.scrollBy(0, direction * (10 * density).toInt())
        hit(x, y.coerceIn(0f, list.height - 1f), select)
        list.postOnAnimation(this)
    }
}
