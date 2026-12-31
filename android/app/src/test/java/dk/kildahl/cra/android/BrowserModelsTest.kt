package dk.kildahl.cra.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BrowserModelsTest {
    @Test
    fun addressWithSchemeStaysAUrl() {
        assertEquals("https://example.com/docs", BrowserSearch.destination("https://example.com/docs"))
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
}
