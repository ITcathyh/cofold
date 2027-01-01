package dk.kildahl.cra.android

import android.content.ContextWrapper
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class BrowserSuggestionsTest {
    @Test
    fun rankingMatchesStableSortAcrossSpacesTiesAndDuplicateUrls() = withStore { store ->
        val other = BrowserSpace(name = "Work", color = 0)
        store.spaces += other
        repeat(128) { i ->
            store.tabs += BrowserTab(
                url = "https://site.test/${i % 13}",
                title = if (i % 3 == 0) "Needle $i" else "Page $i",
                lastActive = (i / 8).toLong(),
                spaceId = if (i % 4 == 0) other.id else BrowserSpace.defaultId,
                incognito = i % 5 == 0,
            )
        }
        store.tabs += BrowserTab(url = "about:hidden", title = "Needle", lastActive = Long.MAX_VALUE)
        checkQueries(store, "", "  ", "e", " NEEDLE ", "Page", "site.test/1", "missing")
        store.selected!!.spaceId = other.id
        store.tabs.reverse()
        checkQueries(store, "", "e", "Needle", "Page")
    }

    @Test
    fun repeatedSearchSeesChangesAndOnlyDeduplicatesMatchingEntries() = withStore { store ->
        val tab = store.selected!!
        tab.url = "https://one.test"
        tab.title = "Unrelated"
        store.tabs += BrowserTab(url = tab.url, title = "Match", lastActive = 0)
        store.bookmarks += Bookmark(url = tab.url, title = "Match bookmark")
        store.bookmarks += Bookmark(url = "https://two.test", title = "Unrelated")
        store.history += HistoryEntry("https://two.test", "Match history")
        store.history += HistoryEntry("https://three.test", "Match history")
        checkQueries(store, "match", "missing")
        tab.title = "Match tab"
        checkQueries(store, "match")
        tab.url = "https://missing.test"
        store.tabs[1].incognito = true
        store.bookmarks[1] = store.bookmarks[1].copy(title = "Match bookmark")
        store.history[1] = HistoryEntry("https://four.test", "Missing")
        checkQueries(store, "match", "missing", "")
    }

    @Test
    fun multilingualMatchesUsePlatformCaseRulesAndScanPastLongMisses() = withStore { store ->
        repeat(500) { i ->
            store.bookmarks += Bookmark(url = "https://saved.test/$i", title = "Saved $i")
            store.history += HistoryEntry("https://seen.test/$i", "History $i")
        }
        store.bookmarks += Bookmark(url = "https://foo.test/Σ", title = "İzmir ı Übung 中文 😄")
        store.history += HistoryEntry("https://bar.test/K", "ſtraße 𐐀")
        checkQueries(store, " iZm ", "ı", "üB", "中文", "😄", "ς", "/k", "K", "stra", "ß", "𐐨", "absent", "s", "")
    }

    @Test
    fun libraryAndSuggestionsFindMixedCaseWordsAroundRepeatedDigitsAndIdeographs() = withStore { store ->
        val names = listOf(
            "9-9-K9-map", "地東京 地İ地京", "京𐐀-京", "名ſ2/首页", "第3章 第31章", "a1a1a1b", "\ud801𐐨地",
        )
        for ((i, title) in names.withIndex()) {
            val url = "https://example.org/$i/地/$i"
            store.bookmarks += Bookmark(url = url, title = title)
            store.history += HistoryEntry(url, title)
        }
        val queries = arrayOf(
            " k9-M ", "i地京", "𐐨-京", "名s2/首", "第31章", "1a1B", "/地/2", "9-9-", "京", "3", "x3", "𐐨地X", "",
        )
        checkQueries(store, *queries)
        val library = LibraryFilter(store.history)
        for (query in queries) {
            val term = query.trim()
            fun matches(entry: LibraryEntry) = entry.title.contains(term, true) || entry.url.contains(term, true)
            val visits = store.history.filter(::matches)
            library.search(query)
            assertEquals(visits, library.shown, query)
            assertEquals(visits, store.searchHistory(query), query)
            assertEquals(store.bookmarks.filter(::matches), store.searchBookmarks(query), query)
        }
    }

    private fun checkQueries(store: BrowserStore, vararg queries: String) {
        for (privateMode in listOf(false, true)) {
            for (query in queries) {
                val expected = reference(store, query.trim(), privateMode)
                val actual = store.suggestions(query, privateMode)
                assertEquals(expected, actual, "query=$query private=$privateMode")
                expected.indices.forEach { assertSame(expected[it].tab, actual[it].tab) }
            }
        }
    }

    private fun reference(store: BrowserStore, term: String, privateMode: Boolean): List<AddressSuggestion> {
        val space = store.selectedSpace.id
        val tabs = store.tabs.filter { it.incognito == privateMode }.sortedWith(
            compareByDescending<BrowserTab> { it.spaceId == space }.thenByDescending { it.lastActive },
        )
        val candidates = tabs.map { AddressSuggestion(it.url, it.title, it, false) }.toMutableList()
        if (!privateMode) {
            candidates += store.bookmarks.map { AddressSuggestion(it.url, it.title, null, true) }
            candidates += store.history.map { AddressSuggestion(it.url, it.title, null, false) }
        }
        return candidates.filter {
            !it.url.startsWith("about:") && (it.title.contains(term, true) || it.url.contains(term, true))
        }.distinctBy { it.url }.take(6)
    }

    private fun withStore(test: (BrowserStore) -> Unit) {
        val directory = Files.createTempDirectory("cofold-suggestions").toFile()
        val store = BrowserStore(object : ContextWrapper(null) {
            override fun getFilesDir() = directory
        })
        try {
            test(store)
        } finally {
            store.close()
            directory.deleteRecursively()
        }
    }
}
