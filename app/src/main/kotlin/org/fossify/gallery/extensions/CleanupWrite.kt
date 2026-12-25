package org.fossify.gallery.extensions

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fossify.gallery.R
import org.fossify.gallery.index.CleanupTasks
import org.fossify.gallery.index.libraryIndex

// Retry the original entry point so that normal permissions, password checks and deletion
// confirmation still apply. An old dialog must never stop a newer task.
internal fun Activity.deferCleanupWrite(retry: () -> Unit): Boolean {
    if (!libraryIndex.cleanupLocked) return false
    val owner = this as? LifecycleOwner ?: return true
    val id = CleanupTasks.state.value.id
    AlertDialog.Builder(this)
        .setMessage(R.string.cleanup_locked)
        .setNegativeButton(R.string.cleanup_back, null)
        .setPositiveButton(R.string.cleanup_cancel_and_continue) { _, _ ->
            owner.lifecycleScope.launch {
                if (CleanupTasks.state.value.id != id) return@launch
                CleanupTasks.cancel()?.join()
                if (!libraryIndex.cleanupLocked && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                    !isFinishing && !isDestroyed) retry()
            }
        }.show()
    return true
}
