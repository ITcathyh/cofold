package dk.kildahl.cra.android

import android.content.ContextWrapper
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONArray
import org.json.JSONObject

class BrowserPersistenceTest {
    private fun withStore(test: (BrowserStore, File) -> Unit) {
        val root = Files.createTempDirectory("cofold-persistence").toFile()
        val context = object : ContextWrapper(null) {
            override fun getFilesDir() = root
        }
        val store = BrowserStore(context)
        try {
            test(store, File(root, "cofold"))
        } finally {
            store.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun removingAPendingVisitNeverPublishesOrRewritesUnchangedHistory() = withStore { store, directory ->
        val history = File(directory, "history.json")
        store.addHistory("https://saved.example", "Saved")
        store.flushSaves()
        val saved = history.readText()
        assertTrue(history.setLastModified(1_000L))
        val originalTime = history.lastModified()

        store.addHistory("https://temporary.example", "Temporary")
        store.removeHistory("https://temporary.example")
        store.flushSaves()

        assertEquals(saved, history.readText())
        assertEquals(originalTime, history.lastModified())
    }

    @Test
    fun backgroundWriterPublishesTheLatestVisitWithoutAnExplicitFlush() = withStore { store, directory ->
        val tab = store.selected!!
        store.update(tab.id, "https://latest.example", "Loading")
        store.update(tab.id, title = "Ready")
        store.addHistory(tab.url, tab.title)

        val history = File(directory, "history.json")
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!history.exists() && System.nanoTime() < deadline) Thread.sleep(10)

        assertTrue(history.exists())
        assertEquals("Ready", JSONArray(history.readText()).getJSONObject(0).getString("title"))
        val session = JSONObject(File(directory, "session.json").readText())
        assertEquals("Ready", session.getJSONArray("tabs").getJSONObject(0).getString("title"))
    }

    @Test
    fun structuralSaveAndCloseDrainTheLatestSessionAndHistory() = withStore { store, directory ->
        val first = store.selected!!
        val second = store.open("https://second.example")
        val session = File(directory, "session.json")
        val history = File(directory, "history.json")

        store.update(first.id, "https://first.example", "Loading")
        store.select(first.id)
        store.update(second.id, title = "Second")
        store.update(first.id, title = "First")
        store.addHistory(first.url, first.title)
        store.togglePinned(first.id)

        val saved = JSONObject(session.readText())
        assertEquals(first.id, saved.getString("selectedId"))
        val tabs = saved.getJSONArray("tabs")
        assertTrue(tabs.getJSONObject(0).getBoolean("pinned"))
        assertEquals("First", tabs.getJSONObject(0).getString("title"))
        assertEquals("Second", tabs.getJSONObject(1).getString("title"))
        assertEquals(first.url, JSONArray(history.readText()).getJSONObject(0).getString("url"))

        store.select(second.id)
        store.update(second.id, title = "Final")
        store.addHistory(second.url, second.title)
        store.close()
        val closed = JSONObject(session.readText())
        assertEquals(second.id, closed.getString("selectedId"))
        assertEquals("Final", closed.getJSONArray("tabs").getJSONObject(1).getString("title"))
        assertEquals("Final", JSONArray(history.readText()).getJSONObject(0).getString("title"))
    }

    @Test
    fun delayedWritesUseDetachedValuesAndExcludePrivatePages() = withStore { store, directory ->
        val first = store.selected!!
        val secret = store.switchPrivacy()
        store.update(secret.id, "https://secret.example", "Secret")
        store.update(first.id, "https://first.example", "Loading")
        store.update(first.id, title = "Saved")
        first.title = "Unsaved"
        store.flushSaves()

        val saved = File(directory, "session.json").readText()
        assertFalse(saved.contains(secret.id))
        assertFalse(saved.contains("secret.example"))
        val session = JSONObject(saved)
        assertEquals(first.id, session.getString("selectedId"))
        assertEquals("Saved", session.getJSONArray("tabs").getJSONObject(0).getString("title"))
    }

    @Test
    fun selectingANewTabDuringAPendingSaveIncludesItsSnapshot() = withStore { store, directory ->
        store.update(store.selectedId!!, title = "First")
        val second = BrowserTab(url = "https://added.example")
        store.tabs += second
        store.select(second.id)
        store.flushSaves()

        val session = JSONObject(File(directory, "session.json").readText())
        assertEquals(second.id, session.getString("selectedId"))
        assertEquals(second.url, session.getJSONArray("tabs").getJSONObject(1).getString("url"))
    }

    @Test
    fun closeOthersKeepsPlaceholdersAndArchivesTheLastMatchingPageFirst() = withStore { store, directory ->
        val home = store.selected!!
        val work = store.createSpace("Work")
        val otherSpace = store.open("https://work.example", spaceId = work.id)
        val secret = store.open("https://secret.example", incognito = true)
        val old = store.open("https://repeat.example", spaceId = home.spaceId)
        store.archive(old.id)
        store.open(old.url, spaceId = home.spaceId)
        val differentTitle = store.open(old.url)
        store.update(differentTitle.id, title = "Another title")
        val other = store.open("https://other.example")
        val last = store.open(old.url)
        val keep = store.open("https://keep.example")

        store.closeOthers(store.pages(home.spaceId, false).filter { it.id != keep.id })

        assertEquals(listOf(home, otherSpace, secret, keep), store.tabs)
        assertEquals(keep.id, store.selectedId)
        assertEquals(listOf(last, other, differentTitle), store.archived)
        val session = JSONObject(File(directory, "session.json").readText())
        assertEquals(3, session.getJSONArray("tabs").length())
        assertEquals(last.id, session.getJSONArray("archived").getJSONObject(0).getString("id"))
    }

    @Test
    fun confirmingCloseOthersKeepsPagesOpenedAfterThePrompt() = withStore { store, _ ->
        val closing = store.open("https://before.example")
        val keep = store.open("https://keep.example")
        val others = store.pages(keep.spaceId, false).filter { it.id != keep.id }
        val incoming = store.open("https://incoming.example")

        store.closeOthers(others)

        assertEquals(listOf(closing), store.archived)
        assertEquals(incoming.id, store.selectedId)
        assertTrue(keep in store.tabs && incoming in store.tabs)
    }

    @Test
    fun closeOtherPrivatePagesSpansSpacesAndNeverArchivesThem() = withStore { store, directory ->
        val regular = store.selected!!
        val work = store.createSpace("Work")
        val blank = store.switchPrivacy()
        store.open("https://one.example", incognito = true)
        val keep = store.open("https://keep.example", incognito = true, spaceId = work.id)
        store.open("https://two.example", incognito = true, background = true)

        store.closeOthers(store.pages(work.id, true).filter { it.id != keep.id })

        assertEquals(listOf(regular, blank, keep), store.tabs)
        assertTrue(store.archived.isEmpty())
        assertEquals(keep.id, store.selectedId)
        assertFalse(File(directory, "session.json").readText().contains(".example"))
    }

    @Test
    fun sessionMatchesExportAcrossNavigationLibraryEditsAndReload() = withStore { store, directory ->
        val page = store.open("https://example.org/京都")
        val title = "京都 \uD83D\uDE00\n\t\u0000\\\"</script>"
        val bookmark = store.addBookmark(page.url, title)!!
        val reading = store.addToReadingList(page.url, title)!!
        val archived = store.open("https://archive.example")
        store.archive(archived.id)
        val file = File(directory, "session.json")
        fun checkSaved() {
            store.flushSaves()
            val saved = JSONObject(file.readText())
            val exported = JSONObject(store.exportData()).getJSONObject("session")
            assertEquals(exported.toString(), saved.toString())
        }
        store.update(page.id, title = title)
        checkSaved()
        store.markReadingListRead(reading.url)
        store.addBookmark(bookmark.url, "Renamed")
        store.update(page.id, title = "Next")
        checkSaved()

        val context = object : ContextWrapper(null) {
            override fun getFilesDir() = directory.parentFile
        }
        val reloaded = BrowserStore(context)
        try {
            assertEquals(store.tabs, reloaded.tabs)
            assertEquals(store.archived, reloaded.archived)
            assertEquals(store.bookmarks, reloaded.bookmarks)
            assertEquals(store.readingList, reloaded.readingList)
        } finally {
            reloaded.close()
        }
        store.clearArchived()
        store.clearBookmarks()
        store.clearReadingList()
        store.update(page.id, title = "Cleared")
        checkSaved()
    }

    @Test
    fun failedSessionWriteDoesNotPublishOrReuseStaleLibraryData() = withStore { store, directory ->
        val page = store.selected!!
        val file = File(directory, "session.json")
        val temp = File(directory, "session.json.tmp")
        store.addBookmark("https://old.example", "Old")
        val before = file.readText()
        assertTrue(temp.mkdir())
        store.addBookmark("https://new.example", "New")
        assertEquals(before, file.readText())
        assertTrue(temp.delete())
        store.flushSaves()
        assertEquals(2, JSONObject(file.readText()).getJSONArray("bookmarks").length())
        store.update(page.id, title = "Next")
        store.flushSaves()
        val saved = JSONObject(file.readText()).getJSONArray("bookmarks")
        assertEquals(listOf("New", "Old"), List(saved.length()) { saved.getJSONObject(it).getString("title") })
    }

    @Test
    fun closeOthersUsesPromptOrderAndSkipsAlreadyClosedPages() = withStore { store, _ ->
        val first = store.open("https://repeat.example")
        val second = store.open("https://repeat.example")
        val closed = store.open("https://closed.example")
        val third = store.open("https://third.example")
        val keep = store.open("https://keep.example")
        store.close(closed.id)
        store.closeOthers(listOf(second, third, closed, first))
        assertEquals(listOf(first, third), store.archived)
        assertEquals(keep.id, store.selectedId)
    }

    @Test
    fun revisitsAndRemovalKeepOnlyTheLatestHistoryInOrder() = withStore { store, directory ->
        val file = File(directory, "history.json")
        val url = "https://repeat.example"
        store.addHistory(url, "Old")
        store.addHistory("https://keep.example", "Keep")
        store.flushSaves()
        store.addHistory(url, "京都\n\"Quoted\"")
        store.flushSaves()
        val history = JSONArray(file.readText())
        assertEquals(2, history.length())
        assertEquals("京都\n\"Quoted\"", history.getJSONObject(0).getString("title"))
        assertEquals("Keep", history.getJSONObject(1).getString("title"))
        store.removeHistory(url)
        assertFalse(file.readText().contains(url))
        store.clearHistory()
        assertEquals("[]", file.readText())
    }

    @Test
    fun closeAllKeepsDuplicatePagesInReverseOrderAndLeavesOtherSpacesSelected() = withStore { store, _ ->
        val home = store.selected!!
        val first = store.open("https://repeat.example")
        val second = store.open(first.url)
        store.open("https://private.example", incognito = true)
        val keep = store.open("https://keep.example", spaceId = store.createSpace("Work").id)
        assertEquals(4, store.closeAll(home.spaceId))
        assertEquals(listOf(second, first), store.archived)
        assertEquals(listOf(keep), store.tabs)
        assertEquals(keep.id, store.selectedId)
    }

    @Test
    fun failedPublishDiscardsTemporaryHistoryAndAllowsRetry() = withStore { store, directory ->
        val file = File(directory, "history.json")
        assertTrue(file.mkdir())
        store.addHistory("https://first.example", "First")
        store.flushSaves()
        assertFalse(File(directory, "history.json.tmp").exists())
        assertTrue(file.delete())
        store.addHistory("https://second.example", "Second")
        store.flushSaves()
        assertEquals(2, JSONArray(file.readText()).length())
    }

    @Test
    fun failedRenameKeepsThePreviousHistoryUntilRetry() = withStore { store, directory ->
        val saved = File(directory, "history.json")
        store.addHistory("https://first.example", "First")
        store.flushSaves()
        val original = saved.readText()

        // On the JVM rename uses the directory path, while opening a stream would overwrite saved.
        val blocked = object : File(directory, "blocked") {
            override fun getPath(): String = saved.path
        }
        assertTrue(File(directory, "blocked").mkdir())
        val target = BrowserStore::class.java.getDeclaredField("historyFile").apply { isAccessible = true }
        target.set(store, blocked)
        store.addHistory("https://second.example", "Second")
        store.flushSaves()
        assertEquals(original, saved.readText())
        assertFalse(File(directory, "blocked.tmp").exists())

        target.set(store, saved)
        store.flushSaves()
        assertEquals(2, JSONArray(saved.readText()).length())
    }

    @Test
    fun largeListsRoundTripAndClearEvenWhenTheyExceedTheCacheBudget() = withStore { store, directory ->
        val random = Random(42)
        val repeated = "京都".repeat(100)
        repeat(500) { i ->
            val url = "https://example.org/$i"
            val varied = buildString { repeat(500) { append(random.nextInt(32, 127).toChar()) } }
            store.bookmarks += Bookmark("b$i", url, varied)
            store.archived += BrowserTab("t$i", url, repeated)
            store.readingList += ReadingListEntry("r$i", url, repeated)
            store.history += HistoryEntry(url, repeated)
        }
        store.addHistory("https://latest.example", "Latest")
        store.update(store.selectedId!!, title = "First")
        store.flushSaves()
        store.update(store.selectedId!!, title = "Second")
        store.flushSaves()

        val context = object : ContextWrapper(null) {
            override fun getFilesDir() = directory.parentFile
        }
        val reloaded = BrowserStore(context)
        try {
            assertEquals(store.tabs, reloaded.tabs)
            assertEquals(store.archived, reloaded.archived)
            assertEquals(store.bookmarks, reloaded.bookmarks)
            assertEquals(store.readingList, reloaded.readingList)
            assertEquals(store.history, reloaded.history)
            reloaded.clearArchived()
            reloaded.clearBookmarks()
            reloaded.clearReadingList()
            reloaded.clearHistory()
            val saved = JSONObject(File(directory, "session.json").readText())
            for (key in listOf("archived", "bookmarks", "readingList")) {
                assertEquals(0, saved.getJSONArray(key).length())
            }
            assertEquals("[]", File(directory, "history.json").readText())
        } finally {
            reloaded.close()
        }
    }
}
