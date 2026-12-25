package org.fossify.gallery.index

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class CleanupControlTest {
    @Test fun userPauseSurvivesVisibilityChanges() {
        val control = CleanupControl(true)
        assertFalse(control.cancelled())
        control.foreground(false)
        assertEquals(CleanupPhase.BACKGROUND, control.phase)
        control.pause(true)
        control.foreground(true)
        assertEquals(CleanupPhase.PAUSED, control.phase)
        control.foreground(false)
        control.pause(false)
        assertEquals(CleanupPhase.BACKGROUND, control.phase)
        control.foreground(true)
        assertFalse(control.cancelled())
    }

    @Test(timeout = 5000) fun pausePreservesCursorAndCancellationWakesWorker() {
        val control = CleanupControl(false)
        val reached = CountDownLatch(1)
        val resumed = CountDownLatch(1)
        val positions = arrayListOf<Int>()
        val worker = thread(isDaemon = true) {
            for (i in 0..3) {
                positions.add(i)
                when (i) {
                    0 -> reached.countDown()
                    1 -> {
                        control.pause(true)
                        resumed.countDown()
                    }
                }
                if (control.cancelled()) break
            }
        }
        assertTrue(reached.await(1, TimeUnit.SECONDS))
        assertFalse(resumed.await(50, TimeUnit.MILLISECONDS))
        control.foreground(true)
        assertTrue(resumed.await(1, TimeUnit.SECONDS))
        control.cancel()
        control.pause(false)
        control.foreground(true)
        worker.join()
        assertEquals(listOf(0, 1), positions)
        assertTrue(control.cancelled())
    }

    @Test fun staleCopyDoesNotDiscardOtherGroupsAndNewFavoritesBecomeKeepers() {
        fun copy(name: String) = CleanupItem(name, FileStamp(10, 1, 1, 0, 1), 1, false)
        val first = DuplicateGroup(listOf(copy("a"), copy("b")), "one")
        val second = DuplicateGroup(listOf(copy("c"), copy("d"), copy("e")), "two")
        val report = CleanupReport(groups = listOf(first, second)).refreshed(setOf("e")) { it.path !in setOf("a", "c") }
        assertEquals(2, report.skipped)
        assertEquals(listOf("e", "d"), report.groups.single().files.map { it.path })
        assertEquals(10L, report.bytes)
        assertTrue(report.groups.requests(setOf("e")).isEmpty())
    }
}
