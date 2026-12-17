package org.fossify.gallery.helpers

import org.fossify.commons.helpers.*
import org.fossify.gallery.models.Directory
import org.junit.Assert.assertEquals
import org.junit.Test

class DirectorySortingTest {
    private fun folders() = mutableListOf(
        Directory().apply { path = "/B"; name = "B"; sortValue = "1"; mediaCnt = 100; size = 10; modified = 300; taken = 400 },
        Directory().apply { path = "/A"; name = "A"; sortValue = "2"; mediaCnt = 20; size = 1; modified = 200; taken = 200 }
    )

    @Test fun cachedValuesFromAnotherOrderCannotOverrideCurrentFields() {
        for (mode in listOf(SORT_BY_COUNT, SORT_BY_SIZE, SORT_BY_DATE_MODIFIED, SORT_BY_DATE_TAKEN, SORT_BY_PATH, SORT_BY_NAME)) {
            val items = folders()
            sortDirectories(items, mode)
            assertEquals("mode=$mode", "/A", items.first().path)
            sortDirectories(items, mode or SORT_DESCENDING)
            assertEquals("/B", items.first().path)
        }
    }

    @Test fun groupedFoldersUseTheCountShownOnScreen() {
        val items = folders()
        items.last().subfoldersMediaCount = 300
        sortDirectories(items, SORT_BY_COUNT)
        assertEquals("/B", items.first().path)
    }

    @Test fun numericTiesDoNotMoveBetweenRefreshes() {
        val items = folders().onEach { it.size = 0; it.sortValue = "" }
        sortDirectories(items, SORT_BY_SIZE)
        val paths = items.map { it.path }
        items.reverse()
        sortDirectories(items, SORT_BY_SIZE)
        assertEquals(paths, items.map { it.path })
    }
}
