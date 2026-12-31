package dk.kildahl.cra.android

import android.content.ContextWrapper
import java.io.File
import java.nio.file.Files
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
}
