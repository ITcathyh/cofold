package dk.kildahl.cra.android

import android.content.ContextWrapper
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class BrowserStoreTestContext(private val root: File) : ContextWrapper(null) {
    override fun getFilesDir(): File = root
}

class BrowserModelsTest {
    @Test
    fun addressWithSchemeStaysAUrl() {
        assertEquals("https://example.com/docs", BrowserSearch.destination("https://example.com/docs"))
    }

    @Test
    fun chineseKeyboardPunctuationInAnAddressDoesNotTurnItIntoASearch() {
        assertEquals("https://example.com/Start", BrowserSearch.destination("HTTPS：／／example。com／Start"))
        assertEquals("http://localhost:8010/test.html", BrowserSearch.destination("HTTP：／／localhost：8010／test。html"))
        assertTrue(BrowserSearch.destination("今天。明天").endsWith("%E4%BB%8A%E5%A4%A9%E3%80%82%E6%98%8E%E5%A4%A9"))
    }

    @Test
    fun bareDomainGetsHttps() {
        assertEquals("https://example.com", BrowserSearch.destination("example.com"))
    }

    @Test
    fun wordsBecomePrivateSearchUrl() {
        val result = BrowserSearch.destination("swift web browser")
        assertTrue(result.startsWith("https://duckduckgo.com/?q="))
        assertTrue(result.contains("swift+web+browser"))
    }

    @Test
    fun trackerRuleMatchesSubdomainsOnly() {
        assertTrue(AdBlocker.blocks("https://cdn.doubleclick.net/script.js"))
        assertTrue(!AdBlocker.blocks("https://doubleclick.net.example.org/script.js"))
    }

    @Test
    fun addressBarDisplayUsesTheOriginWithoutWwwPrefix() {
        assertEquals("example.com", BrowserSearch.display("https://www.example.com/docs?q=swift"))
    }

    @Test
    fun addressBarDisplayKeepsLocalPagesEmpty() {
        assertEquals("", BrowserSearch.display("about:cofold"))
    }

    @Test
    fun homeUrlIsAValidTabDestination() {
        assertEquals(BrowserSearch.homeUrl, BrowserSearch.destination(BrowserSearch.homeUrl))
    }

    @Test
    fun deletingSpaceMovesItsTabsToToday() {
        val root = Files.createTempDirectory("cofold-store").toFile()
        try {
            val store = BrowserStore(BrowserStoreTestContext(root))
            val work = store.createSpace("Work")
            val tab = store.open("https://work.example", spaceId = work.id)
            assertTrue(store.deleteSpace(work.id))
            assertEquals(BrowserSpace.defaultId, store.tabs.first { it.id == tab.id }.spaceId)
            assertFalse(store.deleteSpace(BrowserSpace.defaultId))
        } finally {
            root.deleteRecursively()
        }
    }
}
