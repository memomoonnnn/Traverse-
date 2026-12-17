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
}
