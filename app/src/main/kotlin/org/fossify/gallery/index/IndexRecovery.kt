package org.fossify.gallery.index

import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

// Keep the request outside SQLite. A blocked provider or corrupt database may require a cold start.
internal class IndexFiles(databaseDir: File, noBackupDir: File) {
    companion object {
        const val NAME = "traverse-index.db"
    }

    private val marker = File(noBackupDir, "reset-media-index")
    private val files = listOf("", "-wal", "-shm", "-journal").map { File(databaseDir, NAME + it) }
    fun bytes() = files.sumOf { it.length() }

    fun request() {
        check(marker.createNewFile() || marker.isFile)
    }

    // Called only before opening Room or after closing all connections.
    fun recover() {
        if (!marker.isFile) return
        files.forEach { check(it.delete() || !it.exists()) { "Cannot remove old index" } }
        check(marker.delete()) { "Cannot clear index reset request" }
    }
}

// Waiting scans must never resume with a snapshot from before a reset.
internal class ScanGate {
    private val writer = ReentrantLock()
    private val state = Any()
    private val resetting = AtomicBoolean(false)
    val isResetting get() = resetting.get()
    @Volatile var recorded = false
        private set
    private var generation = 0L
    private var stopActive: (() -> Unit)? = null

    @Volatile var cleanupLocked = false
        private set

    // Reserve the next writer for preparation. No thread holds a DB transaction during hashing.
    fun beginCleanup(): Boolean = synchronized(state) {
        if (isResetting || cleanupLocked) return false
        cleanupLocked = true
        true
    }

    private var deferred: ScanTrigger? = null

    fun deferRefresh(verify: Boolean = false): Boolean = synchronized(state) {
        if (!cleanupLocked) return false
        if (verify || deferred == null) deferred = if (verify) ScanTrigger.VERIFY else ScanTrigger.PULL
        true
    }

    fun endCleanup(): ScanTrigger? = synchronized(state) {
        check(cleanupLocked)
        cleanupLocked = false
        deferred.also { deferred = null }
    }

    fun scan(stop: () -> Unit, cleanup: Boolean = false, cancelled: () -> Boolean = { false }, work: () -> Boolean): Boolean {
        val ticket = synchronized(state) {
            if (isResetting || cleanupLocked != cleanup) return false
            generation
        }
        if (cleanup) {
            // Cancellation must not wait for an unrelated refresh or interrupt its writer.
            do {
                if (cancelled()) return false
            } while (!writer.tryLock(100, TimeUnit.MILLISECONDS))
        } else writer.lock()
        try {
            synchronized(state) {
                if (isResetting || ticket != generation || cleanupLocked != cleanup) return false
                stopActive = stop
            }
            return work()
        } finally {
            synchronized(state) { stopActive = null }
            writer.unlock()
        }
    }

    fun reset(remember: () -> Unit, replace: () -> Unit): Boolean {
        synchronized(state) {
            if (cleanupLocked || !resetting.compareAndSet(false, true)) return false
        }
        try {
            remember()
            recorded = true
            val stop = synchronized(state) {
                generation++
                stopActive
            }
            stop?.invoke()
            writer.withLock { replace() }
            return true
        } finally {
            recorded = false
            resetting.set(false)
        }
    }
}
