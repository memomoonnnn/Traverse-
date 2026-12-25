package org.fossify.gallery.index

import org.junit.Assert.*
import org.junit.Test

class CleanupActionTest {
    @Test fun previousTaskCannotControlReplacement() {
        for (phase in CleanupPhase.entries) {
            val state = CleanupState(id = 12, phase = phase)
            assertFalse(CleanupAction.entries.any { state.accepts(11, it) })
        }
    }

    @Test fun controlsFollowTaskPhase() {
        val task = CleanupState(id = 12)
        for (phase in CleanupPhase.entries) {
            val available = CleanupAction.entries.filter { task.copy(phase = phase).accepts(task.id, it) }
            val expected = when (phase) {
                CleanupPhase.RUNNING -> listOf(CleanupAction.PAUSE, CleanupAction.CANCEL)
                CleanupPhase.PAUSED -> listOf(CleanupAction.RESUME, CleanupAction.CANCEL)
                CleanupPhase.BACKGROUND -> listOf(CleanupAction.CANCEL)
                else -> emptyList()
            }
            assertEquals(expected, available)
        }
    }
}
