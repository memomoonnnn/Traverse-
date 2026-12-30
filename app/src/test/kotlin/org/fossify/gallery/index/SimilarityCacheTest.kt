package org.fossify.gallery.index

import org.junit.Assert.*
import org.junit.Test

class SimilarityCacheTest {
    private val stamp = FileStamp(1000, 2, 3, 4, 5)
    private val image = CleanupItem("/a/a.avif", stamp, 1, false)

    @Test fun invalidateReplacedOrMovedFiles() {
        val row = ImageRow(1, "a.avif", image.path, 1000, image.imageVersion(), 1.5, ByteArray(256))
        assertNotNull(row.cached(image.copy(favorite = true).imageVersion()))
        assertNull(row.cached(image.copy(stamp = stamp.copy(changed = 4)).imageVersion()))
        assertNull(row.cached(image.copy(stamp = stamp.copy(inode = 6)).imageVersion()))
        assertNull(row.cached(image.copy(path = "/b/a.avif").imageVersion()))
        assertNull(row.copy(colors = ByteArray(32)).cached(image.imageVersion()))
    }

    @Test fun scoresAreSymmetricButSpecificToBothVersionsAndResolution() {
        val key = scoreIdentity("a", "b", Detail.FINE)
        assertEquals(key, scoreIdentity("b", "a", Detail.FINE))
        assertNotEquals(key, scoreIdentity("a", "b", Detail.QUICK))
        assertNotEquals(key, scoreIdentity("a", "c", Detail.FINE))
    }
}
