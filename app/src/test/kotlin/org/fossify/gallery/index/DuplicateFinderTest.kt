package org.fossify.gallery.index

import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DuplicateFinderTest {
    @get:Rule val temp = TemporaryFolder()
    private val cache = hashMapOf<String, FileDigest>()
    private val rows = arrayListOf<StorageRow>()
    private var skipped = 0
    private var inspected = 0
    private var writes = 0
    private val favorites = hashSetOf<String>()
    private val changes = hashMapOf<String, Long>()

    private fun add(name: String, bytes: ByteArray = "image".toByteArray()): File {
        val file = temp.newFile(name).canonicalFile.apply { writeBytes(bytes) }
        rows.add(StorageRow(rows.size.toLong() + 1, file.parent.orEmpty(), file.path, file.length(), 1))
        return file
    }

    private fun current(file: File): FileStamp? {
        val row = rows.find { it.full_path == file.path } ?: return null
        if (!file.isFile) return null
        return FileStamp(file.length(), file.lastModified(), changes[file.path] ?: 1, 1, row.fileKey)
    }

    private fun find(checkActive: () -> Unit = {}) = DuplicateFinder(
        { paths -> paths.mapNotNull(cache::get) },
        { batch -> writes += batch.size; batch.forEach { cache[it.path] = it } },
        { row ->
            inspected++
            current(File(row.full_path))?.let { CleanupItem(row.full_path, it, row.type, row.full_path in favorites) }
        }, ::current, checkActive, { skipped++ }
    ).find(rows.sortedByDescending { it.size }.asSequence())

    @Test fun onlyMatchingSizesAreReadAndOnlyMatchingPrefixesAreFullyHashed() {
        val bytes = ByteArray(100_000) { 6 }
        add("unique", byteArrayOf(1))
        val a = add("a", bytes)
        val b = add("文件 x", bytes)
        val c = add("c", bytes.clone().apply { this[lastIndex]++ })
        val d = add("d", bytes.clone().apply { this[0]++ })
        assertEquals(listOf(a.path, b.path), find().single().files.map { it.path })
        assertEquals(4, inspected)
        assertNull(cache.getValue(d.path).sha256)
        assertNotEquals(cache.getValue(a.path).sha256, cache.getValue(c.path).sha256)
    }

    @Test fun cacheSurvivesRestartButChangedFileWithPreservedTimeIsRechecked() {
        add("a")
        val b = add("b")
        find()
        assertEquals(2, writes)
        assertEquals(1, find().size)
        assertEquals(2, writes)
        val original = b.lastModified()
        b.writeText("other")
        b.setLastModified(original)
        changes[b.path] = 2
        assertTrue(find().isEmpty())
        assertEquals(3, writes)
    }

    @Test fun cancelledScanFlushesCompleteResultsAndResumes() {
        repeat(405) { add("copy$it") }
        assertThrows(CancellationException::class.java) {
            find { if (inspected == 20) throw CancellationException() }
        }
        assertEquals(19, cache.size)
        assertEquals(405, find().single().files.size)
        assertEquals(405, writes)
    }

    @Test fun changesDuringFullReadCannotBeReportedOrCachedAsComplete() {
        val bytes = ByteArray(300_000) { 2 }
        val a = add("a", bytes)
        add("b", bytes)
        var steps = 0
        val groups = find {
            // After both prefixes, simulate an external writer changing the first file.
            if (inspected == 2 && ++steps == 4) changes[a.path] = 7
        }
        assertTrue(groups.isEmpty())
        assertNull(cache[a.path]?.sha256)
        assertEquals(1, skipped)
    }

    @Test fun missingFilesAndShortReadsAreNeverComparedAsCompleteFiles() {
        add("a")
        val b = add("b")
        assertThrows(IOException::class.java) { checksum(b, b.length() + 1, {}) }
        assertThrows(IOException::class.java) { checksum(b, b.length() - 1, {}) }
        assertTrue(b.delete())
        assertTrue(find().isEmpty())
        assertEquals(1, skipped)
    }

    @Test fun favoritesAreProtectedAndEveryGroupNeedsAKeeper() {
        val a = add("a")
        val b = add("b")
        val c = add("c")
        favorites.addAll(listOf(b.path, c.path))
        val groups = find()
        assertTrue(groups.single().files.first().favorite)
        assertEquals(5L, groups.single().savings)
        assertEquals(a.path, groups.requests(setOf(a.path, b.path)).single().item.path)
        assertTrue(groups.requests(setOf(a.path, b.path, c.path)).isEmpty())
        assertTrue(groups.requests(setOf(b.path)).isEmpty())
    }

    private val bin get() = File(temp.root, "bin/backup")

    private fun request(): TrashRequest {
        add("keep")
        val source = add("source")
        return find().requests(setOf(source.path)).single()
    }

    @Test fun successfulMoveVerifiesBackupBeforeRemovingOriginal() {
        val request = request()
        assertTrue(copyToBin(request, bin, ::current, {}, { true }, {
            assertEquals("image", bin.readText())
            assertTrue(File(request.item.path).exists())
            true
        }))
        assertFalse(File(request.item.path).exists())
        assertEquals("image", File(requireNotNull(request.keeper).path).readText())
        assertEquals("image", bin.readText())
    }

    @Test fun replacedKeeperWithSameSizeAndTimestampStopsMove() {
        val request = request()
        File(requireNotNull(request.keeper).path).apply { writeText("other"); setLastModified(requireNotNull(request.keeper).stamp.modified) }
        assertFalse(copyToBin(request, bin, ::current, {}, { true }, { true }))
        assertTrue(File(request.item.path).exists())
        assertFalse(bin.exists())
    }

    @Test fun existingBackupIsNeverOverwritten() {
        val request = request()
        bin.parentFile?.mkdirs()
        bin.writeText("older")
        assertFalse(copyToBin(request, bin, ::current, {}, { true }, { true }))
        assertEquals("older", bin.readText())
        assertTrue(File(request.item.path).exists())
    }

    @Test fun revokedAccessNewFavoriteAndCancellationLeaveSourceIntact() {
        val request = request()
        var calls = 0
        assertFalse(copyToBin(request, bin, ::current, {}, { ++calls == 1 }, { true }))
        assertFalse(copyToBin(request, bin, ::current, {}, { true }, { false }))
        assertThrows(CancellationException::class.java) {
            copyToBin(request, bin, ::current, { throw CancellationException() }, { true }, { true })
        }
        assertFalse(bin.exists())
        assertTrue(File(request.item.path).exists())
    }

    @Test fun similarMoveNeedsLiveReferenceAndVerifiesTheActualBackup() {
        val a = add("a", "jpeg".toByteArray())
        val b = add("b", "avif".toByteArray())
        fun item(file: File) = CleanupItem(file.path, current(file)!!, 1, false)
        val request = TrashRequest(item(a), similarKeeper = item(b))
        assertTrue(request.protectedBy(setOf(a.parent!!)))
        changes[b.path] = 9
        assertFalse(copyToBin(request, bin, ::current, {}, { true }, { true }))
        assertTrue(a.exists())
        changes.clear()
        assertTrue(copyToBin(request, bin, ::current, {}, { true }, { true }))
        assertEquals("jpeg", bin.readText())
        assertEquals("avif", b.readText())
    }
}
