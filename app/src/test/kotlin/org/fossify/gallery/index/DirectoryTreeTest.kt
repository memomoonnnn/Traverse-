package org.fossify.gallery.index

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DirectoryTreeTest {
    @get:Rule val temp = TemporaryFolder()
    private val inspected = ArrayList<String>()

    private fun inspect(previous: List<Branch>, force: Boolean = false) =
        inspectTree(listOf(temp.root.path), previous, force, { false }, { true }) {
            inspected.add(it)
            it.endsWith(".avif")
        }

    @Test
    fun initialScanReportsProgressBeforeTheFirstMediaFolderIsFound() {
        repeat(32) { temp.newFolder("empty$it") }
        val counts = arrayListOf<Int>()
        val result = inspectTree(listOf(temp.root.path), emptyList(), true, { false }, { true }, { counts.add(it) }) { true }
        assertEquals(33, result.changed.size)
        assertEquals((1..33).toList(), counts)
    }

    @Test
    fun unchangedBranchesAreReusedAndFullScanIgnoresTimestamps() {
        val album = temp.newFolder("album")
        File(album, "cover.avif").createNewFile()
        val first = inspect(emptyList())
        assertEquals(setOf(album.path), first.mediaFolders)
        inspected.clear()
        val next = inspect(first.changed)
        assertEquals(first.mediaFolders, next.mediaFolders)
        assertTrue(next.changed.isEmpty())
        assertTrue(inspected.isEmpty())
        assertEquals(first.mediaFolders, inspect(first.changed, force = true).mediaFolders)
        assertEquals(listOf("cover.avif"), inspected)
    }

    @Test
    fun hiddenParentWithNoPhotosDiscoversNewChildWithoutReopeningSibling() {
        val parent = temp.newFolder(".hidden")
        File(parent, ".nomedia").createNewFile()
        val sibling = temp.newFolder("other")
        File(sibling, "old.avif").createNewFile()
        val first = inspect(emptyList())
        val child = File(parent, "new")
        assertTrue(child.mkdir())
        File(child, "photo.avif").createNewFile()
        assertTrue(parent.setLastModified(1600000000000L))
        inspected.clear()
        val next = inspect(first.changed)
        assertEquals(setOf(sibling.path, child.path), next.mediaFolders)
        assertEquals(setOf(parent.path, child.path), next.changed.map { it.path }.toSet())
        assertFalse("old.avif" in inspected)
    }

    @Test
    fun renamedAndRemovedDirectoriesRetireOldBranches() {
        val old = temp.newFolder("before")
        File(old, "a.avif").createNewFile()
        val first = inspect(emptyList())
        val new = File(temp.root, "after")
        assertTrue(old.renameTo(new))
        assertTrue(temp.root.setLastModified(1600000000000L))
        val next = inspect(first.changed)
        assertEquals(listOf(old.path), next.removed)
        assertEquals(setOf(new.path), next.mediaFolders)
        assertTrue(new.deleteRecursively())
        assertTrue(temp.root.setLastModified(1600000010000L))
        assertEquals(listOf(new.path), inspect(next.changed).removed)
    }

    @Test
    fun unreadableRootIsNotTreatedAsAnEmptySubtree() {
        val missing = File(temp.root, "unmounted").path
        val old = listOf(Branch(missing, temp.root.path, 1L, false), Branch("$missing/album", missing, 1L, true))
        val result = inspectTree(listOf(missing), old, false, { false }, { true }, isMedia = { true })
        assertEquals(setOf(missing), result.unavailable)
        assertTrue(result.removed.isEmpty())
    }

    @Test
    fun cancellationNeverEmitsPartialChangesOrDeletesUnvisitedFolders() {
        val before = listOf(Branch(temp.root.path, "", 0, false), Branch("/other", "", 0, true))
        temp.newFile("a.avif")
        var cancelled = false
        val result = inspectTree(listOf(temp.root.path), before, true, { cancelled }, { true }) {
            cancelled = true
            true
        }
        assertTrue(result.changed.isEmpty())
        assertTrue(result.removed.isEmpty())
        assertTrue(result.mediaFolders.isEmpty())
    }

    @Test
    fun exactFolderPrefixOnly() {
        assertEquals("/b/sub/x.jpg", remapChild("/a/sub/x.jpg", "/a", "/b"))
        assertNull(remapChild("/a2/x.jpg", "/a", "/b"))
        assertNull(remapChild("/A/x.jpg", "/a", "/b"))
    }

    @Test
    fun onlyMatchingCleanCheckpointsAreReusable() {
        assertTrue(reusableStamp(5, 5, true, false, false))
        assertFalse(reusableStamp(5, 6, true, false, false))
        assertFalse(reusableStamp(0, 0, true, false, false))
        assertFalse(reusableStamp(5, 5, false, false, false))
        assertFalse(reusableStamp(5, 5, true, true, false))
        assertFalse(reusableStamp(5, 5, true, false, true))
    }
}
