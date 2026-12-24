package org.fossify.gallery.index

import java.io.File
import org.fossify.gallery.helpers.TYPE_GIFS
import org.fossify.gallery.helpers.TYPE_IMAGES
import org.fossify.gallery.helpers.TYPE_VIDEOS
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LargeFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun thresholdIsInclusiveAndUses64BitSizes() {
        val filter = LargeFilter(4096)
        val row = StorageRow(1, "/a", "/a/test", 4_294_967_296L, TYPE_VIDEOS)
        assertTrue(filter.accepts(row))
        assertFalse(filter.accepts(row.copy(size = row.size - 1)))
        assertThrows(IllegalArgumentException::class.java) { LargeFilter(0) }
    }

    @Test fun imageFilterIncludesAnimationAndExcludesVideos() {
        val gif = StorageRow(1, "/a", "/a/test", 100_000_000, TYPE_GIFS)
        val video = gif.copy(type = TYPE_VIDEOS)
        val images = LargeFilter(kind = MediaKind.IMAGES)
        assertTrue(images.accepts(gif))
        assertFalse(images.accepts(video))
        assertTrue(LargeFilter(kind = MediaKind.VIDEOS).accepts(video))
        assertFalse(LargeFilter(kind = MediaKind.VIDEOS).accepts(gif))
    }

    @Test fun onlyExplicitlySelectedNonFavoritesCanMove() {
        val a = CleanupItem("a", FileStamp(1, 2, 3, 4, 5), TYPE_IMAGES, false)
        val b = a.copy(path = "b", favorite = true)
        val c = a.copy(path = "c")
        assertEquals(listOf(a), largeRequests(listOf(a, b, c), setOf("a", "b", "unknown")).map { it.item })
    }

    @Test fun moveRequiresUnchangedSourceAndVerifiedBackup() {
        val file = temp.newFile("video").canonicalFile.apply { writeText("video") }
        val bin = File(temp.root, "bin/video")
        val stamp = FileStamp(5, 2, 3, 4, 5)
        val request = TrashRequest(CleanupItem(file.path, stamp, TYPE_VIDEOS, false))
        assertFalse(copyToBin(request, bin, { stamp.copy(changed = 8) }, {}, { true }, { true }))
        assertTrue(file.isFile)
        assertTrue(copyToBin(request, bin, { stamp }, {}, { true }, { true }))
        assertFalse(file.exists())
        assertEquals("video", bin.readText())
    }
}
