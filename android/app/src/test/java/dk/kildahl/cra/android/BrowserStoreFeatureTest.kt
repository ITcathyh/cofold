package dk.kildahl.cra.android

import android.content.Context
import android.content.ContextWrapper
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BrowserStoreFeatureTest {
    @Test
    fun bookmarksAndReadingListAreDeduplicatedAndSearchable() {
        val store = newStore()

        val bookmark = assertNotNull(store.addBookmark("example.com/docs", "Docs"))
        store.addBookmark("https://example.com/docs", "Updated docs")
        assertEquals(1, store.bookmarks.size)
        assertEquals("Updated docs", store.bookmarks.single().title)
        assertTrue(store.isBookmarked("https://example.com/docs"))
        assertEquals(listOf(bookmark.id), store.searchBookmarks("updated").map { it.id })

        assertNotNull(store.addToReadingList("https://example.com/article", "An article"))
        store.addToReadingList("https://example.com/article", "Duplicate")
        assertEquals(1, store.readingList.size)
        assertTrue(store.markReadingListRead("https://example.com/article"))
        assertTrue(store.readingList.single().isRead)
        assertFalse(store.markReadingListRead("https://missing.example"))
    }

    @Test
    fun closeAllArchivesNormalTabsAndRestoreLastClosed() {
        val store = newStore()
        store.update(store.selectedId!!, "https://example.com", "Example")
        store.open("https://example.org", background = true)

        val closed = store.closeAll()

        assertEquals(2, closed)
        assertEquals(1, store.tabs.size)
        val restored = assertNotNull(store.restoreLastClosed())
        assertEquals("https://example.org", restored.url)
        assertEquals(2, store.tabs.size)
        assertTrue(store.archived.none { it.url == restored.url })
    }

    @Test
    fun bookmarksAndReadingListRejectLocalPages() {
        val store = newStore()

        assertEquals(null, store.addBookmark(BrowserSearch.homeUrl, "Home"))
        assertEquals(null, store.addToReadingList("file:///tmp/article.html", "Local"))
        assertTrue(store.bookmarks.isEmpty())
        assertTrue(store.readingList.isEmpty())
    }

    @Test
    fun invalidImportLeavesExistingBrowsingDataUntouched() {
        val store = newStore()
        store.addBookmark("https://example.com", "Example")

        assertFalse(store.importData("{invalid"))
        assertEquals(listOf("https://example.com"), store.bookmarks.map { it.url })
    }

    @Test
    fun pendingSaveFollowedBySynchronousSavePersistsTheLatestState() {
        val directory = Files.createTempDirectory("cofold-store-test").toFile()
        val context = object : ContextWrapper(null as Context?) {
            override fun getFilesDir() = directory
        }
        try {
            val store = BrowserStore(context)
            val tab = store.open("https://example.com", background = true)
            store.select(tab.id)
            store.addBookmark("https://latest.example", "Latest")
            store.close()

            val reloaded = BrowserStore(context)
            try {
                assertEquals(tab.id, reloaded.selectedId)
                assertEquals(listOf("https://latest.example"), reloaded.bookmarks.map { it.url })
            } finally {
                reloaded.close()
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun enteringSpacesReusesStartPagesAndNeverMovesExistingTabs() {
        val store = newStore()
        val today = store.selectedSpace
        val space = store.createSpace("Research")
        val page = store.open("https://example.com")
        val start = store.enterSpace(space.id, false)
        assertTrue(store.pages(space.id, false).isEmpty())
        assertEquals(page, store.enterSpace(today.id, false))
        assertEquals(start, store.enterSpace(space.id, false))
        assertEquals(today.id, page.spaceId)
        store.moveToSpace(page.id, space.id)
        assertEquals(page, store.enterSpace(space.id, false))
        assertTrue(store.pages(today.id, false).isEmpty())
        store.close()
    }

    @Test
    fun suggestionsPreferTheCurrentTabAndNeverCrossPrivacyModes() {
        val store = newStore()
        val first = store.open("https://example.com")
        val other = store.createSpace("Research")
        store.open(first.url, background = true, spaceId = other.id)
        store.addBookmark(first.url, "Duplicate")
        store.addBookmark("https://example.org", "Saved")
        store.addHistory(first.url, "Duplicate")
        store.addHistory("https://seen.example", "Visited")
        val secret = store.open("https://private.example", incognito = true)
        assertEquals(listOf(secret), store.suggestions("", true).map { it.tab })
        assertEquals(listOf(first.url, "https://example.org", "https://seen.example"),
            store.suggestions("EXAMPLE", false).map { it.url })
        assertEquals(first, store.suggestions("", false).first().tab)
        assertTrue(store.suggestions("Saved", true).isEmpty())
        assertTrue(store.suggestions("Visited", true).isEmpty())
        assertFalse(store.exportData().contains(secret.url))
        store.close()
    }

    @Test
    fun removingOneHistoryAndArchiveEntryPreservesOtherPages() {
        val store = newStore()
        val first = store.open("https://one.example")
        val second = store.open("https://two.example")
        for (page in listOf(first, second)) {
            store.addHistory(page.url, page.title)
            store.archive(page.id)
        }
        store.removeArchived(first.id)
        store.removeHistory(second.url)
        val copy = newStore()
        assertTrue(copy.importData(store.exportData()))
        assertEquals(first.url, copy.history.single().url)
        assertEquals(second.url, copy.archived.single().url)
        store.close()
        copy.close()
    }

    @Test
    fun returningFromSharedPrivateTabsRestoresTheOriginalRegularSpace() {
        val store = newStore()
        val today = store.selectedSpace
        val space = store.createSpace("Research")
        val privatePage = store.switchPrivacy()
        store.update(privatePage.id, "https://private.example", "Secret")
        assertEquals(today.id, store.switchPrivacy().spaceId)
        val start = store.enterSpace(space.id, false)
        assertEquals(privatePage, store.switchPrivacy())
        assertFalse(store.exportData().contains(privatePage.id))
        assertEquals(start, store.switchPrivacy())
        store.close()
    }

    private fun newStore(): BrowserStore {
        val directory = Files.createTempDirectory("cofold-store-test").toFile()
        val context = object : ContextWrapper(null as Context?) {
            override fun getFilesDir() = directory
        }
        return BrowserStore(context)
    }
}
