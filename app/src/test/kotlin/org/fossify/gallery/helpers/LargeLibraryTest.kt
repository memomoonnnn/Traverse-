package org.fossify.gallery.helpers

import org.fossify.gallery.models.Directory
import org.fossify.gallery.models.Medium
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureNanoTime

// JVM microbenchmarks. Input creation and disk I/O are excluded. Timings are diagnostic only.
class LargeLibraryTest {
    @Test
    fun groupSiblingsAndPrioritizeNewFolder() {
        for (count in listOf(100, 1_000, 5_000)) {
            val dirs = List(count) { index ->
                Directory().apply {
                    path = "/albums/$index"
                    mediaCnt = 100
                }
            }
            val cached = dirs.mapTo(LinkedHashSet()) { it.path }
            val discovered = cached.toList() + "/albums/new"
            benchmark("grouping and scan order", count) {
                val order = directoryScanOrder(discovered, cached, false)
                assertEquals("/albums/new", order.first())
                val parent = groupDirectories(dirs, "", false) {}.single()
                assertEquals(count, parent.subfoldersCount)
                assertEquals(count * 100, parent.subfoldersMediaCount)
                assertEquals(count, groupDirectories(dirs, "/albums", false) {}.size)
            }
        }
    }

    @Test
    fun comparePathsAndRestoreViewerAfterInsertion() {
        for (count in listOf(10_000, 100_000, 500_000)) {
            val before = List(count) { index -> Medium().apply { path = "/album/$index.avif" } }
            val after = listOf(Medium().apply { path = "/album/new.avif" }) + before
            benchmark("path set, diff and viewer", count) {
                val paths = after.mediaPaths()
                assertEquals(count + 1, paths.size)
                val missing = missingMediaPaths(before.asSequence().map { it.path }, paths) {
                    error("Existing entries should not need a filesystem check")
                }
                assertTrue(missing.isEmpty())
                assertEquals(count, viewerPosition(after, before.last().path, before.lastIndex))
            }
        }
    }

    @Test
    fun compareListAndSetLookup() {
        val count = 10_000
        val old = List(count) { index -> Medium().apply { path = "/album/$index.avif" } }
        val updated = List(count) { index -> Medium().apply { path = "/album/${index + 1}.avif" } }
        benchmark("original list lookup", count) {
            val paths = updated.map { it.path }
            assertEquals(1, old.count { it.path !in paths })
        }
        benchmark("set lookup", count) {
            val paths = updated.mediaPaths()
            assertEquals(1, old.count { it.path !in paths })
        }
    }

    private fun benchmark(label: String, count: Int, block: () -> Unit) {
        block()
        val samples = List(5) { measureNanoTime(block) }.sorted()
        println("$label, n=$count, median_ms=${samples[2] / 1_000_000.0}")
    }
}
