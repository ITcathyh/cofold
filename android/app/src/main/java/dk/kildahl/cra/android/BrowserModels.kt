package dk.kildahl.cra.android

import android.content.Context
import java.io.DataInputStream
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.InflaterInputStream
import org.json.JSONArray
import org.json.JSONObject

sealed interface LibraryEntry {
    val url: String
    val title: String
}

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    override var url: String = BrowserSearch.homeUrl,
    override var title: String = "New tab",
    var lastActive: Long = System.currentTimeMillis(),
    var incognito: Boolean = false,
    var spaceId: String = BrowserSpace.defaultId,
    var pinned: Boolean = false,
) : LibraryEntry

data class BrowserSpace(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var color: Int,
) {
    companion object {
        const val defaultId = "default-space"

        fun default() = BrowserSpace(defaultId, "Today", 0xFF5144A4.toInt())
    }
}

data class AddressSuggestion(val url: String, val title: String, val tab: BrowserTab?, val bookmark: Boolean)

data class HistoryEntry(
    override val url: String,
    override val title: String,
    val visitedAt: Long = System.currentTimeMillis(),
) : LibraryEntry

data class Bookmark(
    val id: String = UUID.randomUUID().toString(),
    override val url: String,
    override val title: String,
    val addedAt: Long = System.currentTimeMillis(),
) : LibraryEntry

data class ReadingListEntry(
    val id: String = UUID.randomUUID().toString(),
    override val url: String,
    override val title: String,
    val addedAt: Long = System.currentTimeMillis(),
    var isRead: Boolean = false,
) : LibraryEntry

object BrowserSearch {
    const val homeUrl = "about:cofold"

    fun destination(input: String, engine: SearchEngine = SearchEngine.DuckDuckGo): String =
        addressOrNull(input)?.url ?: engine.search(input.trim())

    internal data class Address(val url: String, val host: String? = null)

    // Preview the same destination as Go without building a search URL on each keystroke.
    internal fun addressOrNull(input: String): Address? {
        val value = input.trim()
        if (value.isEmpty() || value.startsWith("javascript:", ignoreCase = true)) return Address(homeUrl)
        if (value.startsWith("about:")) return Address(value)
        if (value.contains(' ')) return null
        // A Chinese keyboard can insert full-width punctuation into an otherwise valid address.
        val address = if (value.contains("://")) value else value.replace('。', '.').replace('．', '.')
            .replace('：', ':').replace('／', '/')
        if ('.' !in address && !address.contains("localhost", ignoreCase = true)) return null
        val withScheme = when {
            address.startsWith("https://", true) -> "https://" + address.substring(8)
            address.startsWith("http://", true) -> "http://" + address.substring(7)
            address.contains("://") -> address
            else -> "https://$address"
        }
        val host = runCatching { URI(withScheme).host }.getOrNull() ?: return null
        return if ('.' in host || host.equals("localhost", ignoreCase = true)) Address(withScheme, host) else null
    }

    fun display(url: String): String {
        if (url.startsWith("about:")) return ""
        return runCatching { URI(url).host?.removePrefix("www.") }.getOrNull() ?: url
    }
}

private const val HISTORY_LIMIT = 500

class BrowserStore(context: Context) {
    private val directory = File(context.filesDir, "cofold")
    private val sessionFile = File(directory, "session.json")
    private val historyFile = File(directory, "history.json")

    val tabs: MutableList<BrowserTab> = mutableListOf()
    val archived: MutableList<BrowserTab> = mutableListOf()
    val spaces: MutableList<BrowserSpace> = mutableListOf()
    val history: MutableList<HistoryEntry> = mutableListOf()
    val bookmarks: MutableList<Bookmark> = mutableListOf()
    val readingList: MutableList<ReadingListEntry> = mutableListOf()
    var selectedId: String? = null
        private set
    private var regularSelection: String? = null

    // A pending batch has one owner. Once detached, only the writer can see its copies.
    private data class Session(
        var selectedId: String?,
        val spaces: List<BrowserSpace>,
        val tabs: MutableList<BrowserTab>,
        val archived: SavedList<BrowserTab>,
        val bookmarks: SavedList<Bookmark>,
        val readingList: SavedList<ReadingListEntry>,
    )

    // Only the writer accesses encoded bytes. The three lists retain at most 384 KiB in total.
    private data class SavedList<T>(val items: List<T>) {
        private var encoded: ByteArray? = null
        private var expandedSize = 0

        fun encode(transform: (List<T>) -> String): ByteArray {
            encoded?.let { bytes ->
                if (expandedSize == 0) return bytes
                runCatching {
                    DataInputStream(InflaterInputStream(bytes.inputStream())).use { input ->
                        val result = ByteArray(expandedSize)
                        input.readFully(result)
                        check(input.read() == -1)
                        return result
                    }
                }
                encoded = null
            }
            val data = transform(items).toByteArray()
            val limit = 128 * 1024
            if (data.size <= limit) {
                encoded = data
            } else if (expandedSize == 0) {
                // Try once per list. Failure only disables reuse, never the plain JSON write.
                expandedSize = data.size
                encoded = runCatching { compress(data, limit) }.getOrNull()
            }
            return data
        }

        private fun compress(data: ByteArray, limit: Int): ByteArray? {
            val compressor = Deflater(Deflater.BEST_SPEED)
            try {
                compressor.setInput(data)
                compressor.finish()
                val buffer = ByteArray(limit)
                val length = compressor.deflate(buffer)
                return if (compressor.finished()) buffer.copyOf(length) else null
            } finally {
                compressor.end()
            }
        }
    }

    private val saveExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "CofoldStoreSave").apply { isDaemon = true }
    }
    private val saveLock = Any()
    private var pendingSave: ScheduledFuture<*>? = null
    private var saveDeadline = 0L
    private var pendingSession: Session? = null
    private var pendingHistory: List<HistoryEntry>? = null
    @Volatile private var lastSession: Session? = null
    private var lastHistory: List<HistoryEntry>? = null
    private var historyRows: Map<HistoryEntry, String> = emptyMap()

    init {
        directory.mkdirs()
        var needsSessionSave = !sessionFile.exists()
        load()
        if (spaces.isEmpty()) {
            spaces += BrowserSpace.default()
            needsSessionSave = true
        }
        if (tabs.isEmpty()) {
            tabs += BrowserTab()
            needsSessionSave = true
        }
        if (selectedId == null || tabs.none { it.id == selectedId }) {
            selectedId = tabs.first().id
            needsSessionSave = true
        }
        if (needsSessionSave) save()
    }

    val selected: BrowserTab?
        get() = tabs.firstOrNull { it.id == selectedId }

    val selectedSpace: BrowserSpace
        get() = spaces.firstOrNull { it.id == selected?.spaceId } ?: spaces.first()

    fun open(
        url: String = BrowserSearch.homeUrl,
        incognito: Boolean = false,
        background: Boolean = false,
        spaceId: String = selectedSpace.id,
    ): BrowserTab {
        val tab = BrowserTab(url = BrowserSearch.destination(url), incognito = incognito, spaceId = spaceId)
        tabs += tab
        if (!background) selectedId = tab.id
        save()
        return tab
    }

    fun select(id: String): BrowserTab? {
        val tab = tabs.firstOrNull { it.id == id } ?: return null
        if (selectedId == id) return tab
        selectedId = id
        tab.lastActive = System.currentTimeMillis()
        scheduleSessionSave(tab)
        return tab
    }

    fun update(id: String, url: String? = null, title: String? = null) {
        val tab = tabs.firstOrNull { it.id == id } ?: return
        var changed = false
        if (!url.isNullOrBlank() && (url == BrowserSearch.homeUrl || !url.startsWith("about:")) && tab.url != url) {
            tab.url = url
            changed = true
        }
        if (!title.isNullOrBlank() && tab.title != title) {
            tab.title = title
            changed = true
        }
        if (changed && !tab.incognito) scheduleSessionSave(tab)
    }

    private fun BrowserTab.isPageIn(spaceId: String, privateMode: Boolean) =
        !url.startsWith("about:") && incognito == privateMode && (privateMode || this.spaceId == spaceId)

    fun pages(spaceId: String, privateMode: Boolean) = tabs.filter { it.isPageIn(spaceId, privateMode) }

    fun pageCount(spaceId: String, privateMode: Boolean) = tabs.count { it.isPageIn(spaceId, privateMode) }

    // A space without pages has a reusable start tab, never a moved copy of the previous page.
    fun enterSpace(spaceId: String, privateMode: Boolean): BrowserTab {
        val candidates = pages(spaceId, privateMode)
        val target = candidates.firstOrNull { it.id == selectedId } ?: candidates.maxByOrNull { it.lastActive }
            ?: tabs.firstOrNull { it.spaceId == spaceId && it.incognito == privateMode && it.url == BrowserSearch.homeUrl }
        return target?.let { select(it.id) } ?: open(incognito = privateMode, spaceId = spaceId)
    }

    fun switchPrivacy(): BrowserTab {
        if (selected?.incognito == true) {
            return regularSelection?.let(::select) ?: enterSpace(selectedSpace.id, false)
        }
        regularSelection = selectedId
        return enterSpace(selectedSpace.id, true)
    }

    fun suggestions(query: String, privateMode: Boolean): List<AddressSuggestion> {
        val limit = 6
        val spaceId = selectedSpace.id
        val term = SuggestionQuery(query.trim())
        fun precedes(tab: BrowserTab, other: BrowserTab): Boolean {
            val local = tab.spaceId == spaceId
            return if (local != (other.spaceId == spaceId)) local else tab.lastActive > other.lastActive
        }

        // Keep only the best matching tab per URL. Strict comparison preserves input order on ties.
        val best = ArrayList<BrowserTab>(limit)
        for (i in tabs.indices) {
            val tab = tabs[i]
            if (tab.incognito != privateMode || tab.url.startsWith("about:")) continue
            if (best.size == limit && !precedes(tab, best.last())) continue
            if (!term.matches(tab.title) && !term.matches(tab.url)) continue
            var duplicate = 0
            while (duplicate < best.size && best[duplicate].url != tab.url) duplicate++
            if (duplicate < best.size) {
                if (!precedes(tab, best[duplicate])) continue
                best.removeAt(duplicate)
            } else if (best.size == limit) best.removeAt(best.lastIndex)
            var index = best.size
            while (index > 0 && precedes(tab, best[index - 1])) index--
            best.add(index, tab)
        }
        val results = ArrayList<AddressSuggestion>(limit)
        for (i in best.indices) {
            val tab = best[i]
            results += AddressSuggestion(tab.url, tab.title, tab, false)
        }
        if (privateMode || results.size == limit) return results

        fun add(url: String, title: String, bookmark: Boolean) {
            if (url.startsWith("about:") || (!term.matches(title) && !term.matches(url))) return
            if (results.none { it.url == url }) results += AddressSuggestion(url, title, null, bookmark)
        }
        for (i in bookmarks.indices) {
            val entry = bookmarks[i]
            add(entry.url, entry.title, true)
            if (results.size == limit) return results
        }
        for (i in history.indices) {
            val entry = history[i]
            add(entry.url, entry.title, false)
            if (results.size == limit) break
        }
        return results
    }

    fun togglePinned(id: String) {
        tabs.firstOrNull { it.id == id }?.let {
            it.pinned = !it.pinned
            save()
        }
    }

    fun moveToSpace(id: String, spaceId: String) {
        if (spaces.none { it.id == spaceId }) return
        tabs.firstOrNull { it.id == id }?.let {
            if (it.spaceId == spaceId) return
            it.spaceId = spaceId
            save()
        }
    }

    fun createSpace(name: String, color: Int = 0xFF5144A4.toInt()): BrowserSpace {
        val space = BrowserSpace(name = name.trim().ifEmpty { "New space" }, color = color)
        spaces += space
        save()
        return space
    }

    fun renameSpace(id: String, name: String): BrowserSpace? {
        val space = spaces.firstOrNull { it.id == id } ?: return null
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == space.name) return space
        space.name = trimmed
        save()
        return space
    }

    fun deleteSpace(id: String): Boolean {
        if (id == BrowserSpace.defaultId || spaces.none { it.id == id }) return false
        val defaultSpace = spaces.firstOrNull { it.id == BrowserSpace.defaultId }
            ?: BrowserSpace.default().also { spaces.add(0, it) }
        tabs.filter { it.spaceId == id }.forEach { it.spaceId = defaultSpace.id }
        spaces.removeAll { it.id == id }
        save()
        return true
    }

    fun addBookmark(url: String, title: String = ""): Bookmark? {
        val normalized = webDestination(url) ?: return null
        bookmarks.firstOrNull { it.url == normalized }?.let {
            if (title.isNotBlank() && it.title != title) {
                bookmarks[bookmarks.indexOf(it)] = it.copy(title = title)
                save()
            }
            return it
        }
        return Bookmark(url = normalized, title = title.ifBlank { BrowserSearch.display(normalized) })
            .also { bookmarks.add(0, it); save() }
    }

    fun removeBookmark(url: String): Boolean {
        val removed = bookmarks.removeAll { it.url == url }
        if (removed) save()
        return removed
    }

    fun isBookmarked(url: String): Boolean = bookmarks.any { it.url == url }

    fun addToReadingList(url: String, title: String = ""): ReadingListEntry? {
        val normalized = webDestination(url) ?: return null
        readingList.firstOrNull { it.url == normalized }?.let { return it }
        return ReadingListEntry(url = normalized, title = title.ifBlank { BrowserSearch.display(normalized) })
            .also { readingList.add(0, it); save() }
    }

    fun removeFromReadingList(url: String): Boolean {
        val removed = readingList.removeAll { it.url == url }
        if (removed) save()
        return removed
    }

    fun markReadingListRead(url: String, read: Boolean = true): Boolean {
        val item = readingList.firstOrNull { it.url == url } ?: return false
        if (item.isRead == read) return true
        item.isRead = read
        save()
        return true
    }

    fun closeAll(spaceId: String? = null): Int {
        val closing = tabs.filter { spaceId == null || it.spaceId == spaceId }
        if (closing.isEmpty()) return 0
        val selectedWasClosed = closing.any { it.id == selectedId }
        archived.addAll(0, closing.asReversed().filterNot { it.incognito || it.url.startsWith("about:") })
        if (spaceId == null) tabs.clear() else tabs.removeAll { it.spaceId == spaceId }
        if (tabs.isEmpty()) tabs += BrowserTab(spaceId = spaceId ?: BrowserSpace.defaultId)
        if (selectedWasClosed || selectedId == null || tabs.none { it.id == selectedId }) selectedId = tabs.last().id
        save()
        return closing.size
    }

    fun restoreLastClosed(): BrowserTab? = archived.firstOrNull()?.let { restore(it.id) }

    fun searchHistory(query: String): List<HistoryEntry> {
        val term = query.trim()
        if (term.isEmpty()) return history.toList()
        return history.matchingEntries(term)
    }

    fun searchBookmarks(query: String): List<Bookmark> {
        val term = query.trim()
        if (term.isEmpty()) return bookmarks.toList()
        return bookmarks.matchingEntries(term)
    }

    private fun webDestination(input: String): String? {
        val raw = input.trim()
        if (raw.contains("://") && !raw.startsWith("http://", ignoreCase = true) &&
            !raw.startsWith("https://", ignoreCase = true)
        ) return null
        return BrowserSearch.destination(raw).takeIf {
            it.startsWith("http://") || it.startsWith("https://")
        }
    }

    fun close(id: String): BrowserTab? = removeTab(id, archive = false)

    fun archive(id: String): BrowserTab? = removeTab(id, archive = true)

    fun closeOthers(others: List<BrowserTab>) {
        if (others.isEmpty()) return
        val remaining = tabs.associateByTo(HashMap()) { it.id }
        if (remaining.size != tabs.size || selectedId !in remaining || others.any { it.id == selectedId }) {
            // Selection changes during the prompt and duplicate imported IDs need sequential removal.
            for (tab in others) removeTab(tab.id, archive = !tab.incognito, persist = false)
        } else {
            val closing = others.mapNotNull { request ->
                remaining.remove(request.id)?.takeUnless { request.incognito || it.incognito }
            }
            tabs.removeAll { it.id !in remaining }
            val seen = HashSet<Pair<String, String>>()
            val newest = closing.asReversed().filter { seen.add(it.url to it.title) }
            if (newest.isNotEmpty()) {
                archived.removeAll { (it.url to it.title) in seen }
                archived.addAll(0, newest)
            }
        }
        save()
    }

    private fun removeTab(id: String, archive: Boolean, persist: Boolean = true): BrowserTab? {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return selected
        val tab = tabs.removeAt(index)
        if (archive && !tab.incognito) {
            archived.removeAll { it.url == tab.url && it.title == tab.title }
            archived.add(0, tab)
        }
        if (tabs.isEmpty()) tabs += BrowserTab()
        if (selectedId == id) {
            selectedId = if (archive) tabs.first().id else tabs[index.coerceAtMost(tabs.lastIndex)].id
        }
        if (!persist) return null
        save()
        return selected
    }

    fun restore(id: String): BrowserTab? {
        val tab = archived.firstOrNull { it.id == id } ?: return selected
        archived.remove(tab)
        val spaceId = if (spaces.any { it.id == tab.spaceId }) tab.spaceId else BrowserSpace.defaultId
        val restored = tab.copy(lastActive = System.currentTimeMillis(), spaceId = spaceId)
        tabs.add(0, restored)
        selectedId = restored.id
        save()
        return restored
    }

    fun addHistory(url: String, title: String) {
        if (url.isBlank() || url.startsWith("about:") || url.startsWith("file:")) return
        val normalizedTitle = title.ifBlank { BrowserSearch.display(url) }
        history.removeAll { it.url == url }
        history.add(0, HistoryEntry(url, normalizedTitle))
        while (history.size > HISTORY_LIMIT) history.removeAt(history.lastIndex)
        scheduleHistorySave()
    }

    fun removeHistory(url: String) {
        if (history.removeAll { it.url == url }) saveHistory()
    }

    fun removeArchived(id: String) {
        if (archived.removeAll { it.id == id }) save()
    }

    fun clearBookmarks() {
        bookmarks.clear()
        save()
    }

    fun clearReadingList() {
        readingList.clear()
        save()
    }

    fun clearHistory() {
        if (history.isEmpty()) return
        history.clear()
        saveHistory()
    }

    fun clearArchived() {
        if (archived.isEmpty()) return
        archived.clear()
        save()
    }

    fun exportData(): String {
        flushSaves()
        val root = JSONObject().put("version", 2)
            .put("session", sessionSnapshot().json())
            .put("history", history.toJson(::historyEntryJson))
            .put("bookmarks", bookmarks.toJson(::bookmarkJson))
            .put("readingList", readingList.toJson(::readingListJson))
        return root.toString(2)
    }

    fun importData(contents: String): Boolean {
        flushSaves()
        val previousTabs = tabs.toList()
        val previousArchived = archived.toList()
        val previousSpaces = spaces.toList()
        val previousHistory = history.toList()
        val previousBookmarks = bookmarks.toList()
        val previousReadingList = readingList.toList()
        val previousSelectedId = selectedId
        return runCatching {
            val root = JSONObject(contents)
            val session = root.optJSONObject("session") ?: root
            tabs.clear()
            archived.clear()
            spaces.clear()
            history.clear()
            selectedId = session.optString("selectedId").takeIf { it.isNotBlank() }
            readSpaces(session.optJSONArray("spaces"))
            readTabs(session.optJSONArray("tabs"), tabs)
            readTabs(session.optJSONArray("archived"), archived)
            readBookmarks(session.optJSONArray("bookmarks") ?: root.optJSONArray("bookmarks"))
            readReadingList(session.optJSONArray("readingList") ?: root.optJSONArray("readingList"))
            tabs.removeAll { it.incognito }
            archived.removeAll { it.incognito }
            val savedHistory = root.optJSONArray("history")
            if (savedHistory != null) {
                for (index in 0 until savedHistory.length()) {
                    val item = savedHistory.getJSONObject(index)
                    history += HistoryEntry(item.getString("url"), item.optString("title"), item.optLong("visitedAt"))
                }
            }
            if (spaces.isEmpty()) spaces += BrowserSpace.default()
            if (tabs.isEmpty()) tabs += BrowserTab()
            if (selectedId == null || tabs.none { it.id == selectedId }) selectedId = tabs.first().id
            save()
            saveHistory()
            true
        }.getOrElse {
            tabs.clear()
            tabs.addAll(previousTabs)
            archived.clear()
            archived.addAll(previousArchived)
            spaces.clear()
            spaces.addAll(previousSpaces)
            history.clear()
            history.addAll(previousHistory)
            bookmarks.clear()
            bookmarks.addAll(previousBookmarks)
            readingList.clear()
            readingList.addAll(previousReadingList)
            selectedId = previousSelectedId
            false
        }
    }

    fun visibleTabs(): List<BrowserTab> = tabs.sortedWith(
        compareByDescending<BrowserTab> { it.pinned }.thenByDescending { it.lastActive },
    )

    fun tabsInSpace(spaceId: String): List<BrowserTab> = tabs.filter { it.spaceId == spaceId }

    private fun load() {
        runCatching {
            val root = JSONObject(sessionFile.readText())
            selectedId = root.optString("selectedId").takeIf { it.isNotBlank() }
            readSpaces(root.optJSONArray("spaces"))
            readTabs(root.optJSONArray("tabs"), tabs)
            readTabs(root.optJSONArray("archived"), archived)
            readBookmarks(root.optJSONArray("bookmarks"))
            readReadingList(root.optJSONArray("readingList"))
            lastSession = sessionSnapshot()
        }
        runCatching {
            val saved = JSONArray(historyFile.readText())
            for (index in 0 until saved.length()) {
                val item = saved.getJSONObject(index)
                history += HistoryEntry(item.getString("url"), item.optString("title"), item.optLong("visitedAt"))
            }
            lastHistory = history.toList()
        }
    }

    private fun readSpaces(array: JSONArray?) {
        if (array == null) return
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            spaces += BrowserSpace(item.getString("id"), item.getString("name"), item.optInt("color"))
        }
    }

    private fun readTabs(array: JSONArray?, destination: MutableList<BrowserTab>) {
        if (array == null) return
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            destination += BrowserTab(
                id = item.getString("id"),
                url = item.optString("url", BrowserSearch.homeUrl),
                title = item.optString("title", "New tab"),
                lastActive = item.optLong("lastActive", System.currentTimeMillis()),
                incognito = item.optBoolean("incognito"),
                spaceId = item.optString("spaceId", BrowserSpace.defaultId),
                pinned = item.optBoolean("pinned"),
            )
        }
    }

    private fun readBookmarks(array: JSONArray?) {
        if (array == null) return
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            val url = item.optString("url")
            if (url.startsWith("http://") || url.startsWith("https://")) {
                bookmarks += Bookmark(
                    id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    url = url,
                    title = item.optString("title", BrowserSearch.display(url)),
                    addedAt = item.optLong("addedAt", System.currentTimeMillis()),
                )
            }
        }
    }

    private fun readReadingList(array: JSONArray?) {
        if (array == null) return
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            val url = item.optString("url")
            if (url.startsWith("http://") || url.startsWith("https://")) {
                readingList += ReadingListEntry(
                    id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    url = url,
                    title = item.optString("title", BrowserSearch.display(url)),
                    addedAt = item.optLong("addedAt", System.currentTimeMillis()),
                    isRead = item.optBoolean("isRead"),
                )
            }
        }
    }

    fun flushSaves() {
        // Queue behind any in-flight write, even if it has already taken the pending batch.
        if (!saveExecutor.isShutdown) saveExecutor.submit { writePending() }.get()
    }

    fun close() {
        flushSaves()
        saveExecutor.shutdown()
    }

    private fun scheduleSessionSave(tab: BrowserTab) {
        synchronized(saveLock) {
            val session = pendingSession
            val index = session?.tabs?.indexOfFirst { it.id == tab.id } ?: -1
            if (session == null || (!tab.incognito && index < 0)) {
                pendingSession = sessionSnapshot()
            } else {
                session.selectedId = persistedSelection()
                if (!tab.incognito) session.tabs[index] = tab.copy()
            }
            scheduleSave()
        }
    }

    private fun scheduleHistorySave() {
        synchronized(saveLock) {
            pendingHistory = history.toList()
            scheduleSave()
        }
    }

    private fun scheduleSave() {
        val delay = TimeUnit.MILLISECONDS.toNanos(150)
        saveDeadline = System.nanoTime() + delay
        if (pendingSave == null && !saveExecutor.isShutdown) scheduleTimer(delay)
    }

    private fun scheduleTimer(delay: Long) {
        pendingSave = saveExecutor.schedule({ writePending(deferred = true) }, delay, TimeUnit.NANOSECONDS)
    }

    private fun save() {
        synchronized(saveLock) { pendingSession = sessionSnapshot() }
        flushSaves()
    }

    private fun saveHistory() {
        synchronized(saveLock) { pendingHistory = history.toList() }
        flushSaves()
    }

    private fun writePending(deferred: Boolean = false) {
        val session: Session?
        val visits: List<HistoryEntry>?
        synchronized(saveLock) {
            val remaining = saveDeadline - System.nanoTime()
            if (deferred && remaining > 0) {
                scheduleTimer(remaining)
                return
            }
            if (!deferred) pendingSave?.cancel(false)
            pendingSave = null
            session = pendingSession
            visits = pendingHistory
            pendingSession = null
            pendingHistory = null
        }
        if (session != null && session != lastSession) {
            runCatching {
                directory.mkdirs()
                session.write()
                lastSession = session
            }.onFailure {
                synchronized(saveLock) { if (pendingSession == null) pendingSession = session }
            }
        }
        if (visits != null && visits != lastHistory) {
            runCatching {
                writeHistory(visits)
                lastHistory = visits
            }.onFailure {
                synchronized(saveLock) { if (pendingHistory == null) pendingHistory = visits }
            }
        }
    }

    private fun writeHistory(visits: List<HistoryEntry>) {
        var remaining = 64 * 1024
        val rows = HashMap<HistoryEntry, String>(visits.size.coerceAtMost(HISTORY_LIMIT))
        val contents = visits.joinToString(",", "[", "]") { entry ->
            val text = historyRows[entry] ?: historyEntryJson(entry).toString()
            if (text.length <= remaining && rows.size < HISTORY_LIMIT) {
                rows[entry] = text
                remaining -= text.length
            }
            text
        }
        writeAtomically(historyFile, contents.toByteArray())
        historyRows = rows
    }

    private fun persistedSelection() = if (selected?.incognito == true) regularSelection else selectedId

    private fun sessionSnapshot(): Session {
        val last = lastSession
        return Session(
            persistedSelection(),
            spaces.map { it.copy() },
            tabs.mapNotNullTo(ArrayList(tabs.size)) { if (it.incognito) null else it.copy() },
            last?.archived?.takeIf { it.items == archived } ?: SavedList(archived.map { it.copy() }),
            last?.bookmarks?.takeIf { it.items == bookmarks } ?: SavedList(bookmarks.toList()),
            last?.readingList?.takeIf { it.items == readingList } ?: SavedList(readingList.map { it.copy() }),
        )
    }

    private fun Session.headerJson(): JSONObject = JSONObject().put("selectedId", selectedId)
        .put("spaces", spaces.toJson { space ->
            JSONObject().put("id", space.id).put("name", space.name).put("color", space.color)
        })

    private fun Session.json(): JSONObject = headerJson()
        .put("tabs", tabs.toJson(::tabJson))
        .put("archived", archived.items.toJson(::tabJson))
        .put("bookmarks", bookmarks.items.toJson(::bookmarkJson))
        .put("readingList", readingList.items.toJson(::readingListJson))

    private fun Session.write() {
        val header = headerJson().toString().dropLast(1)
        writeAtomically(
            sessionFile,
            "$header,\"tabs\":".toByteArray(), tabsJson(tabs).toByteArray(),
            ",\"archived\":".toByteArray(), archived.encode(::tabsJson),
            ",\"bookmarks\":".toByteArray(), bookmarks.encode { it.toJson(::bookmarkJson).toString() },
            ",\"readingList\":".toByteArray(), readingList.encode { it.toJson(::readingListJson).toString() },
            "}".toByteArray(),
        )
    }

    private inline fun BrowserTab.fields(put: (String, Any) -> Unit) {
        put("id", id)
        put("url", url)
        put("title", title)
        put("lastActive", lastActive)
        put("incognito", incognito)
        put("spaceId", spaceId)
        put("pinned", pinned)
    }

    private fun tabJson(tab: BrowserTab): JSONObject = JSONObject().apply {
        tab.fields { key, value -> put(key, value) }
    }

    private fun tabsJson(tabs: List<BrowserTab>): String = buildString(tabs.size * 160) {
        append('[')
        tabs.forEachIndexed { index, tab ->
            if (index != 0) append(',')
            var separator = '{'
            tab.fields { key, value ->
                append(separator).append('"').append(key).append("\":")
                separator = ','
                if (value is String) append(JSONObject.quote(value)) else append(value)
            }
            append('}')
        }
        append(']')
    }

    private fun historyEntryJson(item: HistoryEntry) =
        JSONObject().put("url", item.url).put("title", item.title).put("visitedAt", item.visitedAt)

    private fun bookmarkJson(bookmark: Bookmark): JSONObject = JSONObject()
        .put("id", bookmark.id)
        .put("url", bookmark.url)
        .put("title", bookmark.title)
        .put("addedAt", bookmark.addedAt)

    private fun readingListJson(item: ReadingListEntry): JSONObject = JSONObject()
        .put("id", item.id)
        .put("url", item.url)
        .put("title", item.title)
        .put("addedAt", item.addedAt)
        .put("isRead", item.isRead)

    private fun writeAtomically(file: File, vararg parts: ByteArray) {
        val temporary = File(file.parentFile, "${file.name}.tmp")
        var renamed = false
        try {
            temporary.outputStream().use { stream ->
                for (part in parts) stream.write(part)
            }
            renamed = temporary.renameTo(file)
            check(renamed)
        } finally {
            if (!renamed && temporary.isFile) temporary.delete()
        }
    }
}

internal fun <T : LibraryEntry> List<T>.matchingEntries(term: String): List<T> {
    val query = SuggestionQuery(term)
    val results = ArrayList<T>()
    for (i in indices) {
        val entry = this[i]
        if (query.matches(entry.title) || query.matches(entry.url)) results += entry
    }
    return results
}

private class SuggestionQuery(private val term: String) {
    // ASCII nonletters and CJK ideographs must match exactly. Avoid fixed offsets
    // for surrogates because regionMatches may compare code points across them.
    private val anchor = if (term.any { it.isSurrogate() }) -1 else term.indexOfLast {
        it.isIdeograph() || (it.code < 128 && !it.isLetter())
    }
    // Match the platform's uppercase-then-lowercase comparison (e.g. ſ, İ, K).
    private val lower = (term.firstOrNull() ?: '\u0000').uppercaseChar().lowercaseChar()
    private val upper = lower.uppercaseChar()

    private fun Char.isIdeograph() = this in '\u3400'..'\u9fff'

    private fun matchesAtAnchor(value: String): Boolean {
        if (term.length > value.length) return false
        val char = term[anchor]
        var position = value.indexOf(char, anchor)
        while (position >= 0) {
            if (value.regionMatches(position - anchor, term, 0, term.length, ignoreCase = true)) return true
            position = value.indexOf(char, position + 1)
        }
        return false
    }

    fun matches(value: String): Boolean {
        if (term.isEmpty()) return true
        if (anchor >= 0) return matchesAtAnchor(value)
        for (index in 0..value.length - term.length) {
            val char = value[index]
            if (char.code < 128) {
                if (char != lower && char != upper) continue
            } else if (char.isIdeograph() && char != lower) continue
            if (value.regionMatches(index, term, 0, term.length, ignoreCase = true)) return true
        }
        return false
    }
}

private fun <T> Iterable<T>.toJson(transform: (T) -> JSONObject): JSONArray = JSONArray().also { array ->
    for (item in this) array.put(transform(item))
}
