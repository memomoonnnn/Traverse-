package org.fossify.gallery.index

import org.fossify.gallery.models.Medium
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FavoriteLookupTest {
    private fun row(path: String): FileRow {
        val file = File(path)
        return FileRow(1, file.parent, Medium().apply {
            this.path = path
            name = file.name
            parentPath = file.parent
            isFavorite = false
        })
    }

    @Test fun importedAlbumUsesIndexInsteadOfReopeningEveryFile() {
        val paths = (1..16993).mapTo(linkedSetOf()) { "/dir${it % 80}/$it.avif" }
        var batches = 0
        var checks = 0
        val result = resolveFavorites(paths, { false }, { true }, { checks++; true }) { batch ->
            assertTrue(batch.size in 1..500)
            batches++
            batch.reversed().map(::row)
        }
        result.fill({ false }, { fail("No partial result needed") }) { _, _ -> error("Unexpected disk read") }
        assertEquals(0, result.remaining.size)
        assertEquals(34, batches)
        assertEquals(80, checks)
        assertEquals(paths.toList(), result.items.map { it.path })
        assertTrue(result.items.all { it.isFavorite })
    }

    @Test fun onlyMissesAndChangedParentsNeedDiskChecks() {
        val paths = linkedSetOf("/ok/a.jpg", "/locked/b.jpg", "/ok/.hidden.jpg", "/ok/c.jpg", "/changed/d.jpg", "/offline/e.jpg")
        val result = resolveFavorites(paths, { false }, {
            it.parent != "/locked" && !it.name.startsWith(".")
        }, { it == "/ok" }) { batch ->
            batch.filterNot { it.startsWith("/offline") }.map(::row)
        }
        assertEquals(listOf("/ok/a.jpg", "/ok/c.jpg"), result.items.map { it.path })
        assertEquals(setOf("/changed/d.jpg", "/offline/e.jpg"), result.remaining)
        assertEquals(6, paths.size)
    }

    @Test fun showIndexedItemsBeforeSlowFallbackAndKeepSnapshotIndependent() {
        val lookup = FavoriteLookup(arrayListOf(row("/a/1").medium), setOf("/b/2"))
        var preview: List<Medium>? = null
        lookup.fill({ false }, { preview = it }) { paths, _ ->
            assertEquals("/a/1", preview?.single()?.path)
            paths.map { row(it).medium }
        }
        lookup.items.first().gridPosition = 7
        assertEquals(0, preview?.single()?.gridPosition)
        assertEquals(2, lookup.items.size)
    }

    @Test fun coldStartPublishesFirstReadableBatchAndStopsOnExit() {
        val paths = (1..16993).mapTo(linkedSetOf()) { "/a/$it.avif" }
        val lookup = FavoriteLookup(arrayListOf(), paths)
        var exit = false
        var reads = 0
        lookup.fill({ exit }, { items ->
            assertTrue(items.size in 1..100)
            exit = true
        }) { batch, offset ->
            assertEquals(reads, offset)
            reads += batch.size
            if (offset == 0) emptyList() else batch.map { row(it).medium }
        }
        assertTrue(exit)
        assertTrue(reads < paths.size)
    }

    @Test fun stopDoesNotQueueMoreQueries() {
        var batches = 0
        val paths = (1..16993).mapTo(linkedSetOf()) { "/a/$it.jpg" }
        resolveFavorites(paths, { batches > 0 }, { true }, { true }) { batch ->
            batches++
            batch.map(::row)
        }
        assertEquals(1, batches)
    }
}
