package org.fossify.gallery.index

import org.junit.Assert.*
import org.junit.Test

class DuplicateArchiveTest {
    private fun item(path: String) = CleanupItem(path, FileStamp(1L shl 33, 2, 3, 4, 5), 1, false)

    @Test fun restoreFileStampAndRecheckFavoritesInsteadOfStoringThem() {
        val group = DuplicateGroup(listOf(item("/a/a 1"), item("/b/a 2").copy(favorite = true)), "digest")
        assertEquals(group.files.map { it.copy(favorite = false) }, group.records().map { it.item() })
    }

    @Test fun orderAndFavoritesDoNotChangeIdentityButNewCopiesAndContentDo() {
        val group = DuplicateGroup(listOf(item("/a/a"), item("/b/b")), "first")
        val key = group.identity()
        assertEquals(key, group.copy(files = group.files.reversed().map { it.copy(favorite = true) }).identity())
        assertNotEquals(key, group.copy(files = group.files + item("/c/a")).identity())
        assertNotEquals(key, group.copy(digest = "other").identity())
    }
}
