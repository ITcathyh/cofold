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
        assertEquals(1, store.tabs.size)
        assertTrue(store.archived.none { it.url == restored.url })
    }

    @Test
    fun exportAndImportPreserveBookmarksAndReadingList() {
        val source = newStore()
        source.addBookmark("https://example.com", "Example")
        source.addToReadingList("https://example.org", "Reading")
        source.markReadingListRead("https://example.org")

        val imported = newStore()
        assertTrue(imported.importData(source.exportData()))

        assertEquals(listOf("https://example.com"), imported.bookmarks.map { it.url })
        assertEquals(listOf("https://example.org"), imported.readingList.map { it.url })
        assertTrue(imported.readingList.single().isRead)
    }

    private fun newStore(): BrowserStore {
        val directory = Files.createTempDirectory("cofold-store-test").toFile()
        val context = object : ContextWrapper(null as Context?) {
            override fun getFilesDir() = directory
        }
        return BrowserStore(context)
    }
}
