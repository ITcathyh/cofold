package dk.kildahl.cra.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AddressPreviewTest {
    @Test
    fun webAddressesPreviewTheDestinationHostWithoutCredentialsOrQuery() {
        for ((input, host, url) in listOf(
            Triple(" example.com ", "example.com", "https://example.com"),
            Triple("HTTPS：／／www。example．com／Start", "www.example.com", "https://www.example.com/Start"),
            Triple("HTTP://LOCALHOST:8000/a", "LOCALHOST", "http://LOCALHOST:8000/a"),
            Triple("127.0.0.1:80", "127.0.0.1", "https://127.0.0.1:80"),
            Triple("https://me:pwd@site.test/?key=abc", "site.test", "https://me:pwd@site.test/?key=abc"),
            Triple("www.google.com/search?q=maps", "www.google.com", "https://www.google.com/search?q=maps"),
            Triple("ftp://site.test/a", "site.test", "ftp://site.test/a"),
        )) {
            assertEquals(BrowserSearch.Address(url, host), BrowserSearch.addressOrNull(input))
            for (engine in SearchEngine.entries) assertEquals(url, BrowserSearch.destination(input, engine))
        }
    }

    @Test
    fun onlySearchesGoToTheChosenEngineAndKeepOriginalPunctuation() {
        for (input in listOf("  new tab  ", "今天。明天", "example.com page", "site", "localhostX", "https://invalid..test", "a.test/%zz")) {
            assertNull(BrowserSearch.addressOrNull(input))
            for (engine in SearchEngine.entries) {
                assertEquals(engine.search(input.trim()), BrowserSearch.destination(input, engine))
            }
        }
    }

    @Test
    fun localDestinationsHaveNoHostAndNeverSearch() {
        for ((input, url) in listOf("   " to BrowserSearch.homeUrl, "JavaScript:alert(1)" to BrowserSearch.homeUrl,
            "about:blank" to "about:blank")) {
            assertEquals(BrowserSearch.Address(url), BrowserSearch.addressOrNull(input))
            assertEquals(url, BrowserSearch.destination(input))
        }
    }
}
