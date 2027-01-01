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
    fun pagesCannotLaunchAppsWithoutATapInTheActiveMainFrame() {
        for (scheme in listOf("example", "intent", "tel", "mailto")) {
            assertEquals(LinkAction.Ignore, webLinkAction(scheme, mainFrame = false, gesture = false, active = true))
            assertEquals(LinkAction.Ignore, webLinkAction(scheme, mainFrame = false, gesture = true, active = true))
            assertEquals(LinkAction.Ignore, webLinkAction(scheme, mainFrame = true, gesture = false, active = true))
            assertEquals(LinkAction.Ignore, webLinkAction(scheme, mainFrame = true, gesture = true, active = false))
            assertEquals(LinkAction.OpenExternal, webLinkAction(scheme, mainFrame = true, gesture = true, active = true))
        }
    }

    @Test
    fun webViewLinksStayInThePageEvenWithoutATap() {
        for (scheme in listOf(null, "http", "HTTPS", "about", "data", "blob", "javascript")) {
            assertEquals(LinkAction.Load, webLinkAction(scheme, mainFrame = false, gesture = false, active = true), scheme)
            assertEquals(LinkAction.Load, webLinkAction(scheme, mainFrame = true, gesture = true, active = true), scheme)
        }
    }

    @Test
    fun pagesCannotHandLocalResourcesToAnotherApp() {
        for (scheme in listOf("file", "content", "android.resource")) {
            assertEquals(LinkAction.Ignore, webLinkAction(scheme, mainFrame = true, gesture = true, active = true), scheme)
        }
    }

    @Test
    fun anIntentCannotWrapAPageOrLocalResourceForAnotherApp() {
        for (scheme in listOf(null, "intent", "file", "content", "android.resource", "about", "blob", "data", "javascript")) {
            assertFalse(appTargetAllowed(scheme), scheme)
        }
        assertTrue(appTargetAllowed("tel"))
        assertTrue(appTargetAllowed("example"))
    }

    @Test
    fun missingAppsCanFallBackOnlyToAWebAddress() {
        for (url in listOf("https://example.org/item?x=1#part", "http://127.0.0.1:8080/test")) {
            assertEquals(url, webFallback(url))
        }
        for (url in listOf(null, "https://", "https:missing", "//example.org", "intent://item", "javascript:alert(1)",
            "file:///private", "content://private", "data:text/plain,test")) {
            assertEquals(null, webFallback(url), url)
        }
    }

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
    fun requestFilterMatchesUriRulesForMixedAuthoritiesAndInvalidInput() {
        val rules = listOf("doubleclick.net", "googlesyndication.com", "googleadservices.com", "adnxs.com",
            "adsrvr.org", "taboola.com", "outbrain.com", "scorecardresearch.com", "amazon-adsystem.com", "criteo.com")
        for (domain in rules) {
            for (prefix in listOf("http://", "https://img.", "HTTPS://", "//user:pass@", "https://a..", "https://not")) {
                for (suffix in listOf("", "/a", "?p=1", "#a", ":443/a", "@safe.example", ".example", "/%zz", "/a b")) {
                    val url = prefix + domain.uppercase() + suffix
                    val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull()
                    assertEquals(host == domain || host?.endsWith(".$domain") == true, AdBlocker.blocks(url), url)
                }
            }
        }
        assertFalse(AdBlocker.blocks("https://example.com/?next=https://doubleclick.net"))
        assertTrue(AdBlocker.blocks("https://safe.example@ads.doubleclick.net:8080"))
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
