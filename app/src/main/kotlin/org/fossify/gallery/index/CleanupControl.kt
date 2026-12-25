package org.fossify.gallery.index

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal enum class CleanupPhase {
    IDLE, RUNNING, PAUSED, BACKGROUND, STOPPING, CANCELLED, COMPLETE, FAILED;

    val active get() = this == RUNNING || this == PAUSED || this == BACKGROUND || this == STOPPING
}

// Only the dedicated scanner waits here, never a UI thread or an open Room transaction.
// Keep the current cursor, partial hash and size bucket alive during a pause.
internal class CleanupControl(foreground: Boolean) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var visible = foreground
    private var manual = false
    @Volatile var phase = if (foreground) CleanupPhase.RUNNING else CleanupPhase.BACKGROUND
        private set
    @Volatile var delayMillis = 0
    private var nextYield = 0L

    fun foreground(value: Boolean) = update { visible = value }
    fun pause(value: Boolean) = update { manual = value }
    fun cancel() = update { phase = CleanupPhase.STOPPING }

    private fun update(change: () -> Unit) = lock.withLock {
        if (phase != CleanupPhase.STOPPING) {
            change()
            phase = when {
                phase == CleanupPhase.STOPPING -> CleanupPhase.STOPPING
                manual -> CleanupPhase.PAUSED
                !visible -> CleanupPhase.BACKGROUND
                else -> CleanupPhase.RUNNING
            }
            changed.signalAll()
        }
    }

    fun cancelled(): Boolean {
        val delay = delayMillis
        if (phase == CleanupPhase.RUNNING && (delay == 0 || System.nanoTime() < nextYield)) return false
        return lock.withLock {
            if (phase == CleanupPhase.RUNNING && delay > 0) {
                changed.awaitNanos(delay * 1_000_000L)
                nextYield = System.nanoTime() + 6_000_000L
            }
            while (phase == CleanupPhase.PAUSED || phase == CleanupPhase.BACKGROUND) changed.await()
            phase == CleanupPhase.STOPPING
        }
    }
}
