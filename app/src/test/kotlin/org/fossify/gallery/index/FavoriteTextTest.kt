package org.fossify.gallery.index

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class FavoriteTextTest {
    @Test
    fun legacyBackupPreservesUnicodeWhitespaceAndDistinctParents() {
        val source = "\uFEFF/storage/a/同 名.avif\r\n\r\n/storage/b/同 名.avif\r\n/storage/c/ x.jpg \n/storage/a/同 名.avif"
        val parsed = readFavoriteText(source.byteInputStream())
        assertEquals(listOf("/storage/a/同 名.avif", "/storage/b/同 名.avif", "/storage/c/ x.jpg "), parsed.paths.toList())
        assertEquals(1, parsed.skipped)
        val out = ByteArrayOutputStream()
        writeFavoriteText(out, parsed.paths)
        assertEquals("/storage/a/同 名.avif\n/storage/b/同 名.avif\n/storage/c/ x.jpg \n", out.toString("UTF-8"))
        assertEquals(parsed.paths, readFavoriteText(out.toByteArray().inputStream()).paths)
    }

    @Test
    fun invalidLinesAreNotResolvedRelativeToTheApp() {
        val bad = "relative.jpg\ncontent://media/123\n/a/../b.jpg\n/a/./b.jpg\n/a/\n//file\n/bad\u0000.jpg\n  \n"
        assertEquals(FavoriteImport(emptySet(), 7), readFavoriteText(bad.byteInputStream()))
    }

    @Test
    fun repeatedImportKeepsOfflinePathsAndUnrelatedExistingFavorites() {
        val parsed = readFavoriteText("/phone/x.jpg\n/card/x.jpg\n/old.jpg\n/old.jpg".byteInputStream())
        val db = mutableSetOf("/old.jpg", "/other.jpg")
        val merge = { parsed.merge(setOf("/phone/x.jpg")) { paths -> paths.map { if (db.add(it)) 1L else -1L } } }
        assertEquals(ImportResult(1, 1, 2), merge())
        assertEquals(ImportResult(0, 0, 4), merge())
        assertEquals(setOf("/phone/x.jpg", "/card/x.jpg", "/old.jpg", "/other.jpg"), db)
    }

    @Test
    fun scanningImportedFavoritesIsLazyAndCancellableEvenWithMissingPaths() {
        val parsed = readFavoriteText((1..12001).joinToString("\n") { "/card/$it.avif" }.byteInputStream())
        var checked = 0
        var visits = 0
        val files = favoriteFiles(parsed.paths, { checked >= 25 }, { checked = it }) { file ->
            visits++
            file.name == "1.avif"
        }
        assertEquals(0, visits)
        assertEquals(listOf("/card/1.avif"), files.map { it.path })
        assertEquals(25, checked)
        assertEquals(25, visits)
    }

    @Test
    fun largeImportUsesBoundedBatches() {
        val parsed = readFavoriteText((1..12001).joinToString("\n") { "/a/$it.jpg" }.byteInputStream())
        val result = parsed.merge(emptySet()) { batch ->
            assertTrue(batch.size in 1..500)
            batch.map { 1L }
        }
        assertEquals(ImportResult(0, 12001, 0), result)
    }
}
