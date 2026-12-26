package org.fossify.gallery.index

import org.junit.Assert.*
import org.junit.Test

class DuplicateCatalogTest {
    private fun file(path: String, time: Long, size: Long = 10, favorite: Boolean = false) =
        CleanupItem(path, FileStamp(size, time, 1, 2, 3), 1, favorite)
    private val a = file("/A/a", 3)
    private val b = file("/B/b", 1)
    private val c = file("/C/c", 2)
    private val pair = DuplicateGroup(listOf(b, a, file("/A/other", 4)), "pair")
    private val triple = DuplicateGroup(listOf(b.copy(path = "/B/c"), c, file("/A/third", 5)), "triple")
    private fun catalog(groups: List<DuplicateGroup>, marks: Map<String, Boolean> = emptyMap()) =
        DuplicateCatalog(DuplicateSnapshot(DuplicateRun(1, 1, "", 0), CleanupReport(groups = groups),
            mapOf("/A" to 4, "/B" to 5), marks))

    @Test fun overlapNeverInflatesGlobalTotalsOrExpandsIntoPairs() {
        val result = catalog(listOf(pair, triple))
        assertEquals(40L, result.bytes)
        assertEquals(6, result.count)
        val internal = result.albums(DuplicateSection.INTERNAL).single()
        assertEquals(listOf("/A"), internal.albums)
        assertEquals(2, internal.groups.single().files.size)
        assertEquals(10L, internal.bytes)
        val match = result.albums(DuplicateSection.PAIR).single()
        assertEquals(listOf("/A", "/B"), match.albums)
        assertEquals(mapOf("/A" to .5, "/B" to .2), match.fractions)
        assertEquals(listOf("/A", "/B", "/C"), result.albums(DuplicateSection.MULTIPLE).single().albums)
    }

    @Test fun projectionKeepsLocalCopyAndNeverSelectsFavorites() {
        val choice = DuplicateSelection()
        val group = catalog(listOf(pair)).albums(DuplicateSection.INTERNAL).single().groups.single()
        choice.keepByTime(listOf(group), true)
        assertEquals(setOf(a.path), choice.paths)
        assertFalse(choice.set(group, group.files.last(), true))
        val favorite = a.copy(favorite = true)
        choice.keepAlbums(listOf(DuplicateGroup(listOf(favorite, b, c), "group")), setOf("/C"))
        assertEquals(setOf(b.path), choice.paths)
        choice.restore(listOf(pair), setOf(b.path, a.path, "/A/other"))
        assertTrue(choice.paths.isEmpty())
    }

    @Test fun albumPreservationKeepsEveryLocalCopyAndSupportsMultipleKeepers() {
        val choice = DuplicateSelection()
        choice.keepAlbums(listOf(pair, triple), setOf("/A", "/C"))
        assertEquals(setOf("/B/b", "/B/c"), choice.paths)
        assertEquals(20L, choice.bytes)
        choice.keepAlbums(listOf(pair), emptySet())
        assertTrue(choice.paths.isEmpty())
    }

    @Test fun sortUsesChosenSideAndSizePerCopy() {
        val other = DuplicateGroup(listOf(file("/A/z", 1, 12), file("/B/z", 7, 12)), "other")
        val groups = listOf(other, pair)
        assertEquals(pair, groups.ordered(CopyOrder.MODIFIED, true, "/A").first())
        assertEquals(other, groups.ordered(CopyOrder.MODIFIED, true, "/B").first())
        assertEquals(other, groups.ordered(CopyOrder.SIZE, true, null).first())
        assertEquals(pair, groups.ordered(CopyOrder.NAME, false, "/A").first())
    }

    @Test fun ignoreHidesAllProjectionsUntilMembershipChanges() {
        val mark = mapOf(pair.identity() to true)
        val hidden = catalog(listOf(pair), mark)
        assertTrue(hidden.albums(DuplicateSection.INTERNAL).isEmpty())
        assertTrue(hidden.all.isEmpty())
        assertEquals(pair, hidden.ignored.single())
        assertEquals(1, catalog(listOf(pair.copy(files = pair.files + c)), mark).all.size)
    }

    @Test fun manyGroupsWithMatchingFoldersShareOneCombination() {
        val groups = List(5000) { i ->
            DuplicateGroup(listOf(file("/A/$i", i.toLong()), file("/B/$i", 1)), i.toString())
        }
        val matches = catalog(groups).albums(DuplicateSection.PAIR)
        assertEquals(5000, matches.single().groups.size)
    }

    @Test fun markingAndFilteringAreSharedByAllViewsOfTheSameCopies() {
        val result = catalog(listOf(pair, triple), mapOf(pair.identity() to false))
        val internal = result.albums(DuplicateSection.INTERNAL).single().groups
        assertEquals(1, result.filter(internal, ReviewFilter.REVIEWED).size)
        assertEquals(listOf(triple), result.filter(result.all, ReviewFilter.PENDING))
        assertTrue(result.filter(internal, ReviewFilter.PENDING).isEmpty())
    }

    @Test fun dateBatchDoesNotResetDecisionsOnOtherDates() {
        val choice = DuplicateSelection()
        choice.keepAlbums(listOf(pair), setOf("/A"))
        choice.keepAlbums(listOf(triple), setOf("/A", "/C"))
        assertEquals(setOf(b.path, "/B/c"), choice.paths)
        choice.keepByTime(listOf(pair), newest = false)
        assertEquals(setOf("/A/a", "/A/other", "/B/c"), choice.paths)
        assertEquals(30L, choice.bytes)
    }

    @Test fun draggingTwiceIsIdempotentAndSkipsTheLastCopyAndFavorites() {
        val choice = DuplicateSelection()
        val protected = c.copy(favorite = true)
        val group = DuplicateGroup(listOf(a, b, protected), "digest")
        repeat(2) { group.files.forEach { choice.set(group, it, true) } }
        assertEquals(setOf(a.path, b.path), choice.paths)
        assertEquals(20L, choice.bytes)
        group.files.forEach { choice.set(group, it, false) }
        assertEquals(0L, choice.bytes)
        pair.files.forEach { choice.set(pair, it, true) }
        assertEquals(2, choice.paths.size)
        assertNotNull(pair.keeper(choice.paths))
    }
}
