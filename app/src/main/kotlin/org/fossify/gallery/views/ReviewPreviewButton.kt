package org.fossify.gallery.views

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.bumptech.glide.signature.ObjectKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fossify.gallery.R
import org.fossify.gallery.databinding.OverlayCleanupPreviewBinding
import org.fossify.gallery.extensions.loadImageBase
import org.fossify.gallery.extensions.loadSVG
import org.fossify.gallery.helpers.ROUNDED_CORNERS_NONE
import org.fossify.gallery.helpers.TYPE_SVGS
import org.fossify.gallery.index.*
import java.io.File

// Keep the original touch target and activity alive. A dialog or another activity can
// steal the UP event, and returning from the viewer would refresh the entire report.
class ReviewPreviewButton(context: Context, attrs: AttributeSet) : AppCompatImageButton(context, attrs) {
    private var overlay: OverlayCleanupPreviewBinding? = null
    private var validation: Job? = null
    private var touching = false

    internal fun bind(item: CleanupItem, scope: String, open: (CleanupItem) -> Unit) {
        dismiss()
        contentDescription = context.getString(R.string.dup_preview) + " " + item.path.substringAfterLast('/')
        setOnClickListener { open(item) }
        setOnLongClickListener {
            if (touching) show(item, scope) else performClick()
            true
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> touching = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dismiss()
        }
        // Native long-click handling suppresses the subsequent click on release.
        return super.onTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        if (!hasWindowFocus) dismiss()
        super.onWindowFocusChanged(hasWindowFocus)
    }

    override fun onDetachedFromWindow() {
        dismiss()
        super.onDetachedFromWindow()
    }

    private fun dismiss() {
        touching = false
        validation?.cancel()
        validation = null
        val view = overlay ?: return
        overlay = null
        parent?.requestDisallowInterceptTouchEvent(false)
        Glide.with(context.applicationContext).clear(view.photo)
        (view.root.parent as? ViewGroup)?.removeView(view.root)
    }

    private fun show(item: CleanupItem, scope: String) {
        val owner = findViewTreeLifecycleOwner() ?: return
        if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !hasWindowFocus()) return
        val host = rootView.findViewById<ViewGroup>(android.R.id.content) ?: return
        val view = OverlayCleanupPreviewBinding.inflate(LayoutInflater.from(context), host, false)
        overlay = view
        parent?.requestDisallowInterceptTouchEvent(true)
        host.addView(view.root)
        val app = context.applicationContext
        validation = owner.lifecycleScope.launch {
            val valid = withContext(Dispatchers.IO) {
                val file = File(item.path)
                try {
                    app.canReadIndex() && app.indexScope(true) == scope && item.album !in app.protectedAlbums &&
                        StorageVisibility(app).file(file) && stamp(file) == item.stamp
                } catch (_: Exception) {
                    false
                }
            }
            if (overlay !== view) return@launch
            if (!valid) {
                view.loading.isVisible = false
                view.error.setText(R.string.cleanup_changed)
                view.error.isVisible = true
                return@launch
            }
            val signature = ObjectKey(item.stamp)
            if (item.type == TYPE_SVGS) {
                view.loading.isVisible = false
                app.loadSVG(item.path, view.photo, false, ROUNDED_CORNERS_NONE, signature, 0)
            } else {
                app.loadImageBase(item.path, view.photo, false, ROUNDED_CORNERS_NONE, signature,
                    animate = true, crossFadeDuration = 0, observer = object : RequestListener<Drawable> {
                        override fun onLoadFailed(
                            e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean
                        ): Boolean {
                            view.loading.isVisible = false
                            view.error.isVisible = true
                            return false
                        }

                        override fun onResourceReady(
                            resource: Drawable, model: Any, target: Target<Drawable>, dataSource: DataSource, isFirstResource: Boolean
                        ): Boolean {
                            view.loading.isVisible = false
                            return false
                        }
                    })
            }
        }
    }
}
