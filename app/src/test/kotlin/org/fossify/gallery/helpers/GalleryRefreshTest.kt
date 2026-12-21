package org.fossify.gallery.helpers

import org.fossify.commons.helpers.FAVORITES
import org.fossify.gallery.models.Directory
import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GalleryRefreshTest {
    private fun photo(name: String) = Medium().apply {
        this.name = name
        path = "/pictures/$name"
    }

    private fun folder(path: String, count: Int = 1) = Directory().apply {
        this.path = path
        mediaCnt = count
        tmb = "$path/cover.jpg"
    }

    @Test
    fun lateRefreshRetainsSwipedPhotoAfterInsertionAndReorder() {
        val before = listOf(photo("A"), photo("B"), photo("C"))
        val opened = viewerPosition(before, "/pictures/A", -1)
        val swiped = opened + 2
        val after = listOf(photo("new"), photo("C"), photo("A"), photo("B"))
        assertEquals(1, viewerPosition(after, before[swiped].path, swiped))
    }

    @Test
    fun removedPhotoFallsBackToNearestIndex() {
        val after = listOf(photo("A"), photo("C"), photo("D"))
        assertEquals(1, viewerPosition(after, "/pictures/B", 1))
        assertEquals(2, viewerPosition(after, "/pictures/E", 3))
        assertEquals(0, viewerPosition(after, "/missing", -1))
        assertEquals(-1, viewerPosition(emptyList(), "/missing", 0))
    }

    @Test
    fun deletedPhotoUsesOldNeighbourEvenWithConcurrentReordering() {
        val before = listOf(photo("a"), photo("b"), photo("c"), photo("d"))
        val after = listOf(photo("d"), photo("B"), photo("a"))
        assertEquals(0, refreshedPosition(before, 1, after))
        assertEquals(2, refreshedPosition(before, 3, listOf(photo("new"), photo("b"), photo("c"))))
        assertEquals(-1, refreshedPosition(before, 2, emptyList()))
    }

    @Test
    fun indexResetCannotRedirectViewerToReusedIds() {
        val before = listOf(photo("a").apply { id = 1L }, photo("b").apply { id = 2L })
        val after = listOf(photo("b").apply { id = 1L }, photo("a").apply { id = 2L })
        assertEquals(0, refreshedPosition(before, 1, after))
        assertEquals(1, refreshedPosition(before, 1, listOf(photo("a"), photo("new")), "/pictures/new"))
    }

    @Test
    fun launchesCannotShareMutableMediaOrConsumeAnUnrelatedTicket() {
        val grid = photo("a")
        val ticket = ViewerHandoff.prepare(listOf(ThumbnailSection("today"), grid))
        assertEquals(null, ViewerHandoff.take("wrong"))
        grid.path = "edited"
        val viewer = ViewerHandoff.take(ticket)!!
        assertEquals("/pictures/a", viewer.single().path)
        viewer.first().name = "renamed"
        assertEquals("a", grid.name)
        assertEquals(null, ViewerHandoff.take(ticket))
    }

    @Test
    fun portraitAndCaseSensitiveNamesResolveCorrectly() {
        val media = listOf(photo("a"), photo("A"), photo("cover"))
        assertEquals(1, viewerPosition(media, "/pictures/A", 0))
        assertEquals(2, viewerPosition(media, "/portrait", -1, setOf("cover")))
    }

    @Test
    fun newFoldersComeFirstAndVirtualAlbumsAreUnique() {
        val cached = linkedSetOf("/old", FAVORITES, RECYCLE_BIN)
        val candidates = listOf("/old", "/new", "/new", RECYCLE_BIN, FAVORITES)
        assertEquals(listOf("/new", "/old", FAVORITES), directoryScanOrder(candidates, cached, false).toList())
        assertEquals(listOf("/new", "/old", FAVORITES, RECYCLE_BIN), directoryScanOrder(candidates, cached, true).toList())
    }

    @Test
    fun virtualParentCountsEachPhotoOnce() {
        val dirs = listOf(folder("/albums/a", 2), folder("/albums/b", 3))
        val parent = groupDirectories(dirs, "", true) {}.single()
        assertEquals("/albums", parent.path)
        assertFalse(parent.containsMediaFilesDirectly)
        assertEquals(2, parent.subfoldersCount)
        assertEquals(5, parent.subfoldersMediaCount)
        assertEquals(dirs, groupDirectories(dirs, "/albums", true) {})
    }

    @Test
    fun siblingNamesDoNotMatchAsPrefixesAndNestedTotalsAreStable() {
        val dirs = listOf(folder("/p/1"), folder("/p/10", 2), folder("/p/10/sub", 3), folder("/p/10/sub/deep", 4))
        repeat(2) {
            val shown = groupDirectories(dirs, "/p", false) {}
            assertEquals(listOf("/p/1", "/p/10"), shown.map { it.path })
            assertEquals(listOf(1, 9), shown.map { it.subfoldersMediaCount })
            assertEquals(listOf(1, 3), shown.map { it.subfoldersCount })
        }
    }

    @Test
    fun virtualAlbumsOnlyAppearAtRoot() {
        val dirs = listOf(folder("/p/a"), folder(FAVORITES), folder(RECYCLE_BIN))
        assertEquals(3, groupDirectories(dirs, "", true) {}.size)
        assertEquals("/p/a", groupDirectories(dirs, "/p", true) {}.single().path)
    }

    @Test
    fun onlyDeepRepeatedAppDataFoldersAreExcluded() {
        val dirs = List(51) { folder("/sd/Android/data/app/stickers/$it") } +
            List(50) { folder("/sd/Android/data/app/keep/$it") } +
            List(100) { folder("/sd/pictures/$it") }
        assertEquals(listOf("/Android/data/app/stickers/"), repeatedDataFolders(dirs, "/sd"))
    }

    @Test
    fun onlyUnmatchedPathsAreCheckedAndFilteredFilesSurvive() {
        val checked = mutableListOf<String>()
        val missing = missingMediaPaths(sequenceOf("shown", "filtered", "gone"), setOf("shown")) {
            checked.add(it)
            it == "filtered"
        }
        assertEquals(listOf("filtered", "gone"), checked)
        assertEquals(listOf("gone"), missing)
    }

    @Test
    fun metadataAndHeadersDoNotChangeFileIdentity() {
        val media = listOf(ThumbnailSection("today"), photo("A"), photo("A").apply { size = 10 })
        assertEquals(setOf("/pictures/A"), media.mediaPaths())
    }
}
