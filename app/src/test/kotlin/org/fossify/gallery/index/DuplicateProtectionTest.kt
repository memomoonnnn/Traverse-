package org.fossify.gallery.index

import org.junit.Assert.*
import org.junit.Test

class DuplicateProtectionTest {
    private fun file(path: String) = CleanupItem(path, FileStamp(5, 1, 1, 1, 1), 1, false)
    private val a = file("/A/a")
    private val b = file("/B/b")
    private val c = file("/A/sub/c")

    @Test fun exclusionUsesExactFoldersAndDropsSingletons() {
        val groups = listOf(DuplicateGroup(listOf(a, b, c), "digest"))
        assertEquals(listOf(b, c), groups.excluding(setOf("/A")).single().files)
        assertTrue(groups.excluding(setOf("/A", "/B")).isEmpty())
        assertEquals(5L, CleanupReport(groups = groups.excluding(setOf("/A"))).bytes)
    }

    @Test fun neitherVictimNorKeeperCanBeProtectedButLargeFilesAreIndependent() {
        val request = TrashRequest(a, b, "digest")
        assertTrue(request.protectedBy(setOf("/A")))
        assertTrue(request.protectedBy(setOf("/B")))
        assertFalse(request.protectedBy(setOf("/A/sub")))
        assertFalse(TrashRequest(a).protectedBy(setOf("/A")))
    }
}
