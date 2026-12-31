package dk.kildahl.cra.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class BrowserSurfacesTest {
    @Test
    fun librarySearchKeepsItsSnapshotWhenHistoryChangesDuringTyping() {
        val first = HistoryEntry("https://first.example", "Atlas")
        val second = HistoryEntry("https://aTLaS.example/maps", "Maps")
        val third = HistoryEntry("https://third.example", "地图")
        val history = mutableListOf(first, second, third)
        val filter = LibraryFilter(history)
        history.clear()

        filter.search("  atL ")
        assertEquals(listOf(first, second), filter.shown)
        filter.search("atLas.e")
        assertEquals(listOf(second), filter.shown)
        filter.search("atLas.extra")
        assertEquals(emptyList(), filter.shown)
        filter.search("atL")
        assertEquals(listOf(first, second), filter.shown)
        filter.search("地图")
        assertEquals(listOf(third), filter.shown)
        filter.search(" ")
        assertEquals(listOf(first, second, third), filter.shown)
    }

    @Test
    fun pinningRetainsOrderAndDoesNotReorderTheStore() {
        val tabs = List(5) { BrowserTab(id = it.toString()) }
        assertSame(tabs, tabs.pinnedFirst())
        tabs[1].pinned = true
        tabs[3].pinned = true
        assertEquals(listOf("1", "3", "0", "2", "4"), tabs.pinnedFirst().map { it.id })
        assertEquals(listOf("0", "1", "2", "3", "4"), tabs.map { it.id })
    }
}
