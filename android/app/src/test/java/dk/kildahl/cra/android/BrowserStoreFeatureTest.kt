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

    private fun newStore(): BrowserStore {
        val directory = Files.createTempDirectory("cofold-store-test").toFile()
        val context = object : ContextWrapper(null as Context?) {
            override fun getFilesDir() = directory
        }
        return BrowserStore(context)
    }
}
