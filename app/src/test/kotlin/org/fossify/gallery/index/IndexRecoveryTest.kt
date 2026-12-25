package org.fossify.gallery.index

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class IndexRecoveryTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun coldStartConsumesPendingResetOnceAndKeepsFavoritesAndOtherFiles() {
        val db = temp.newFolder("db")
        val local = temp.newFolder("no_backup")
        val main = File(db, IndexFiles.NAME)
        val old = listOf("", "-shm", "-wal", "-journal").map { File(db, IndexFiles.NAME + it) }
        val keep = listOf("gallery.db", "gallery.db-wal", "gallery.db-shm", "favorites.txt", "traverse-index.db.bak")
        old.forEach { it.writeText("invalid sqlite") }
        keep.forEach { File(db, it).writeText("/pictures/photo.avif") }
        IndexFiles(db, local).recover()
        assertTrue(old.all { it.exists() })
        IndexFiles(db, local).request()
        IndexFiles(db, local).recover()
        assertFalse(old.any { it.exists() })
        keep.forEach { assertEquals("/pictures/photo.avif", File(db, it).readText()) }
        main.writeText("fresh")
        IndexFiles(db, local).recover()
        assertEquals("fresh", main.readText())
    }

    @Test
    fun failedCleanupRetainsRequestForRetry() {
        val db = temp.newFolder("db")
        val local = temp.newFolder("local")
        val blocked = File(db, IndexFiles.NAME).apply { mkdir() }
        val child = File(blocked, "child").apply { createNewFile() }
        val files = IndexFiles(db, local)
        files.request()
        assertTrue(runCatching { files.recover() }.isFailure)
        assertTrue(child.delete())
        IndexFiles(db, local).recover()
        assertFalse(blocked.exists())
    }

    @Test(timeout = 5000)
    fun resetCancelsWriterAndDoesNotReplaceDatabaseWhileInUse() {
        val gate = ScanGate()
        val running = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val allowReturn = CountDownLatch(1)
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        val worker = thread(isDaemon = true) {
            gate.scan({ events.add("stop"); stopped.countDown() }) {
                running.countDown()
                allowReturn.await()
                events.add("closed")
                false
            }
        }
        assertTrue(running.await(1, TimeUnit.SECONDS))
        val reset = thread(isDaemon = true) {
            gate.reset({ events.add("remember") }, { events.add("replace") })
        }
        assertTrue(stopped.await(1, TimeUnit.SECONDS))
        assertTrue(gate.isResetting)
        assertFalse(gate.beginCleanup())
        assertFalse(gate.scan({}) { true })
        assertFalse(gate.reset({}, {}))
        assertEquals(listOf("remember", "stop"), events)
        allowReturn.countDown()
        worker.join()
        reset.join()
        assertEquals(listOf("remember", "stop", "closed", "replace"), events)
        assertTrue(gate.scan({}) { true })
    }

    @Test
    fun failedResetDoesNotLeaveTheControlLocked() {
        val gate = ScanGate()
        assertTrue(runCatching { gate.reset({}, { error("I/O failure") }) }.isFailure)
        assertFalse(gate.isResetting)
        assertTrue(gate.reset({}, {}))
    }

    @Test fun cleanupReservesOnlyIndexWritesAndCannotSurviveProcessRestart() {
        val gate = ScanGate()
        assertFalse(gate.scan({}, cleanup = true) { true })
        assertTrue(gate.beginCleanup())
        assertFalse(gate.beginCleanup())
        assertTrue(gate.cleanupLocked)
        assertFalse(gate.scan({}) { error("unexpected update") })
        assertFalse(gate.reset({ error("must not write the reset marker") }, {}))
        assertTrue(gate.scan({}, cleanup = true) { true })
        assertFalse(ScanGate().cleanupLocked)
        gate.endCleanup()
        assertTrue(gate.scan({}) { true })
        assertTrue(gate.reset({}, {}))
    }

    @Test(timeout = 5000)
    fun cleanupWaitsForCurrentWriterButOtherRequestsReturnImmediately() {
        val gate = ScanGate()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = thread(isDaemon = true) {
            gate.scan({}) { started.countDown(); release.await(); true }
        }
        assertTrue(started.await(1, TimeUnit.SECONDS))
        assertTrue(gate.beginCleanup())
        val ready = CountDownLatch(1)
        val second = thread(isDaemon = true) { gate.scan({}, cleanup = true) { ready.countDown(); true } }
        assertFalse(gate.scan({}) { true })
        assertEquals(1L, ready.count)
        release.countDown()
        first.join()
        second.join()
        assertEquals(0L, ready.count)
        gate.endCleanup()
    }

    @Test(timeout = 5000)
    fun cancelledCleanupLeavesQueueBeforeExistingWriterFinishes() {
        val gate = ScanGate()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val existing = thread(isDaemon = true) {
            gate.scan({}) { started.countDown(); release.await(); true }
        }
        try {
            assertTrue(started.await(1, TimeUnit.SECONDS))
            assertTrue(gate.beginCleanup())
            val control = CleanupControl(true)
            val waiting = CountDownLatch(1)
            val finished = CountDownLatch(1)
            val queued = thread(isDaemon = true) {
                val ran = gate.scan({}, cleanup = true, cancelled = {
                    control.cancelled().also { waiting.countDown() }
                }) { true }
                if (!ran) finished.countDown()
            }
            assertTrue(waiting.await(1, TimeUnit.SECONDS))
            control.cancel()
            assertTrue(finished.await(1, TimeUnit.SECONDS))
            queued.join()
            gate.endCleanup()
            assertFalse(gate.cleanupLocked)
            assertTrue(existing.isAlive)
        } finally {
            release.countDown()
            existing.join()
        }
    }

    @Test fun deferredPullsCoalesceAndNeverDowngradeVerification() {
        val gate = ScanGate()
        assertFalse(gate.deferRefresh())
        assertTrue(gate.beginCleanup())
        repeat(10) { assertTrue(gate.deferRefresh()) }
        assertTrue(gate.deferRefresh(verify = true))
        assertTrue(gate.deferRefresh())
        assertEquals(ScanTrigger.VERIFY, gate.endCleanup())
        assertTrue(gate.beginCleanup())
        assertNull(gate.endCleanup())
    }
}
