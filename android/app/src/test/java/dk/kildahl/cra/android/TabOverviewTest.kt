package dk.kildahl.cra.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TabOverviewTest {
    private val tabs = List(64) { BrowserTab(id = it.toString()) }

    @Test
    fun reopeningLargeSpaceShowsTheActiveRowWithContext() {
        assertEquals(58, tabs.overviewAnchor("61", columns = 2, visibleRows = 3))
        assertEquals(60, tabs.overviewAnchor("63", columns = 5, visibleRows = 1))
    }

    @Test
    fun anchorUsesDisplayedOrderAfterPinning() {
        tabs.last().pinned = true
        val ordered = tabs.pinnedFirst()
        assertEquals(0, ordered.overviewAnchor("63", columns = 2, visibleRows = 2))
        assertEquals(4, ordered.overviewAnchor("3", columns = 2, visibleRows = 1))
    }

    @Test
    fun noSelectionOrAnAlreadyVisibleTabStartsAtTheTop() {
        assertEquals(0, tabs.overviewAnchor(null, columns = 3, visibleRows = 2))
        assertEquals(0, tabs.overviewAnchor("5", columns = 3, visibleRows = 2))
        assertEquals(0, emptyList<BrowserTab>().overviewAnchor("8", columns = 3, visibleRows = 1))
    }

    @Test
    fun filteringMatchesTitleAndAddressWithoutChangingPinnedOrder() {
        tabs[0].title = "Tokyo"
        tabs[5].url = "https://Tokyo.example/maps"
        tabs[5].pinned = true
        val ordered = tabs.pinnedFirst()
        assertEquals(listOf("5", "0"), ordered.matchingTabs("toKYo").map { it.id })
        assertTrue(ordered.matchingTabs("osaka").isEmpty())
        assertSame(ordered, ordered.matchingTabs(""))
    }

    @Test
    fun swipeNeedsMoreThanHalfTheCardAndNeverClosesPrivateTabs() {
        val tab = tabs.first()
        assertFalse(tab.swipedAway(80f, 0f, 160))
        assertFalse(tab.swipedAway(85f, 100f, 160))
        assertTrue(tab.swipedAway(-81f, 15f, 160))
        assertTrue(tab.swipedAway(81f, 15f, 160))
        assertFalse(tab.swipedAway(81f, 15f, 220))
        tab.incognito = true
        assertFalse(tab.swipedAway(-200f, 0f, 160))
    }
}
