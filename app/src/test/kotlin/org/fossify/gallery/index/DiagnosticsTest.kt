package org.fossify.gallery.index

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun logSurvivesRestartAndKeepsRecentEventsInOrder() {
        val files = DiagnosticFiles(temp.root, 128)
        repeat(200) { files.append("folder refresh event $it") }
        val content = DiagnosticFiles(temp.root, 128).snapshot()
        assertTrue(content.toByteArray().size <= 256)
        assertFalse(content.contains("event 0\n"))
        assertTrue(content.endsWith("event 199\n"))
        val indices = content.trim().lines().map { it.substringAfterLast(' ').toInt() }
        assertEquals((indices.first()..199).toList(), indices)
    }

    @Test fun summariesDoNotExposeMessagesOrSourcePaths() {
        val cause = IllegalStateException("SQL /storage/pictures/private.avif")
        val error = RuntimeException("content://media/my-image", cause)
        error.stackTrace = arrayOf(StackTraceElement("org.fossify.gallery.index.ScanGate", "scan", "/private/path", 37))
        val result = errorSummary(error)
        assertTrue(result.contains("IllegalStateException"))
        assertTrue(result.contains("ScanGate.scan:37"))
        assertFalse(result.contains("private"))
        assertFalse(result.contains("content://"))
        assertFalse(result.contains("SQL"))
    }
}
