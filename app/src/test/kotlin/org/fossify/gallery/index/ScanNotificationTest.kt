package org.fossify.gallery.index

import org.fossify.gallery.models.Directory
import org.junit.Assert.*
import org.junit.Test

class ScanNotificationTest {
    private val ready = SyncState(scope = "gallery", generation = "volume:v1:52", status = "ready")

    @Test fun repeatedNotificationsAfterInitialScanSkipChecks() {
        var state = ready
        var checks = 0
        for (reason in listOf(ScanTrigger.OBSERVER, ScanTrigger.JOB, ScanTrigger.OBSERVER, ScanTrigger.JOB)) {
            if (!reason.alreadyIndexed(state, "gallery", "volume:v1:53", false)) {
                checks++
                state = state.copy(generation = "volume:v1:53")
            }
        }
        assertEquals(1, checks)
    }

    @Test fun manualChangesAndInterruptedScansAreNotIgnored() {
        val inputs = listOf(ScanTrigger.PULL, ScanTrigger.RESET, ScanTrigger.VERIFY, ScanTrigger.EDIT, ScanTrigger.CONFIG)
        inputs.forEach { assertFalse(it.alreadyIndexed(ready, ready.scope, ready.generation, false)) }
        with(ScanTrigger.JOB) {
            assertFalse(alreadyIndexed(ready.copy(status = "paused"), ready.scope, ready.generation, false))
            assertFalse(alreadyIndexed(ready, "different", ready.generation, false))
            assertFalse(alreadyIndexed(ready, ready.scope, ready.generation, true))
            assertFalse(alreadyIndexed(ready.copy(generation = ""), ready.scope, "", false))
        }
    }

    @Test fun progressDistinguishesFirstBuildFromUpdatesAndFullChecks() {
        assertEquals(ScanPhase.BUILDING, albumPhase(completed = 0L, full = false))
        assertEquals(ScanPhase.BUILDING, albumPhase(completed = 0L, full = true))
        assertEquals(ScanPhase.UPDATING, albumPhase(completed = 42L, full = false))
        assertEquals(ScanPhase.VERIFYING, albumPhase(completed = 42L, full = true))
    }

    @Test fun dateSortUsesWholeAlbumAndPreservesCover() {
        val album = Directory().apply { tmb = "cover"; modified = 12; taken = 11 }
        val dates = FolderDates("/album", 2, 90, 1, 95)
        assertEquals(album.copy(modified = 2, taken = 1), dates.applyTo(album, true))
        assertEquals(album.copy(modified = 90, taken = 95), dates.applyTo(album, false))
    }
}
