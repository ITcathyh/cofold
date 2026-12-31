package dk.kildahl.cra.android

import android.content.Context
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
    private const val searchUrl = "https://duckduckgo.com/?q="

    fun destination(input: String): String {
        val value = input.trim()
        if (value.isEmpty()) return homeUrl
        if (value == homeUrl || value.startsWith("about:")) return value
        if (value.startsWith("javascript:", ignoreCase = true)) return homeUrl
        // A Chinese keyboard can insert full-width punctuation into an otherwise valid address.
        val address = if (value.contains("://")) value else value.replace('。', '.').replace('．', '.')
            .replace('：', ':').replace('／', '/')
        val withScheme = when {
            address.startsWith("https://", true) -> "https://" + address.substring(8)
            address.startsWith("http://", true) -> "http://" + address.substring(7)
            address.contains("://") -> address
            else -> "https://$address"
        }
        val parsed = runCatching { URI(withScheme) }.getOrNull()
        val looksLikeHost = parsed?.host?.contains('.') == true ||
            parsed?.host?.equals("localhost", ignoreCase = true) == true
        return if (looksLikeHost && !value.contains(' ')) withScheme
        else searchUrl + URLEncoder.encode(value, StandardCharsets.UTF_8.toString())
    }

    fun display(url: String): String {
        if (url.startsWith("about:")) return ""
        return runCatching { URI(url).host?.removePrefix("www.") }.getOrNull() ?: url
    }
}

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
        val archived: List<BrowserTab>,
        val bookmarks: List<Bookmark>,
        val readingList: List<ReadingListEntry>,
    )

    private val saveExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "CofoldStoreSave").apply { isDaemon = true }
    }
    private val saveLock = Any()
    private var pendingSave: ScheduledFuture<*>? = null
    private var saveDeadline = 0L
    private var pendingSession: Session? = null
    private var pendingHistory: List<HistoryEntry>? = null
    private var lastSession: Session? = null
    private var lastHistory: List<HistoryEntry>? = null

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
        for (tab in tabs) {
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
        val results = best.mapTo(ArrayList(limit)) { AddressSuggestion(it.url, it.title, it, false) }
        if (privateMode || results.size == limit) return results

        fun add(url: String, title: String, bookmark: Boolean) {
            if (url.startsWith("about:") || (!term.matches(title) && !term.matches(url))) return
            if (results.none { it.url == url }) results += AddressSuggestion(url, title, null, bookmark)
        }
        for (entry in bookmarks) {
            add(entry.url, entry.title, true)
            if (results.size == limit) return results
        }
        for (entry in history) {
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
        closing.filterNot { it.incognito || it.url.startsWith("about:") }.forEach { archived.add(0, it) }
        tabs.removeAll(closing.toSet())
        if (tabs.isEmpty()) tabs += BrowserTab(spaceId = spaceId ?: BrowserSpace.defaultId)
        if (selectedWasClosed || selectedId == null || tabs.none { it.id == selectedId }) selectedId = tabs.last().id
        save()
        return closing.size
    }

    fun restoreLastClosed(): BrowserTab? = archived.firstOrNull()?.let { restore(it.id) }

    fun searchHistory(query: String): List<HistoryEntry> {
        val term = query.trim()
        if (term.isEmpty()) return history.toList()
        return history.filter { it.title.contains(term, ignoreCase = true) || it.url.contains(term, ignoreCase = true) }
    }

    fun searchBookmarks(query: String): List<Bookmark> {
        val term = query.trim()
        if (term.isEmpty()) return bookmarks.toList()
        return bookmarks.filter { it.title.contains(term, ignoreCase = true) || it.url.contains(term, ignoreCase = true) }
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
        for (tab in others) removeTab(tab.id, archive = !tab.incognito, persist = false)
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
        while (history.size > 500) history.removeAt(history.lastIndex)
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
            .put("history", historyJson(history))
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
                writeAtomically(sessionFile, session.json().toString())
                lastSession = session
            }
        }
        if (visits != null && visits != lastHistory) {
            runCatching {
                writeAtomically(historyFile, historyJson(visits).toString())
                lastHistory = visits
            }
        }
    }

    private fun persistedSelection() = if (selected?.incognito == true) regularSelection else selectedId

    private fun sessionSnapshot() = Session(
        persistedSelection(),
        spaces.map { it.copy() },
        tabs.mapNotNullTo(ArrayList()) { if (it.incognito) null else it.copy() },
        archived.map { it.copy() },
        bookmarks.toList(),
        readingList.map { it.copy() },
    )

    private fun Session.json(): JSONObject = JSONObject().put("selectedId", selectedId)
        .put("spaces", spaces.toJson { space ->
            JSONObject().put("id", space.id).put("name", space.name).put("color", space.color)
        })
        .put("tabs", tabs.toJson(::tabJson))
        .put("archived", archived.toJson(::tabJson))
        .put("bookmarks", bookmarks.toJson(::bookmarkJson))
        .put("readingList", readingList.toJson(::readingListJson))

    private fun historyJson(visits: List<HistoryEntry>) = visits.toJson { item ->
        JSONObject().put("url", item.url).put("title", item.title).put("visitedAt", item.visitedAt)
    }

    private fun tabJson(tab: BrowserTab): JSONObject = JSONObject()
        .put("id", tab.id)
        .put("url", tab.url)
        .put("title", tab.title)
        .put("lastActive", tab.lastActive)
        .put("incognito", tab.incognito)
        .put("spaceId", tab.spaceId)
        .put("pinned", tab.pinned)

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

    private fun writeAtomically(file: File, contents: String) {
        val temporary = File(file.parentFile, "${file.name}.tmp")
        temporary.writeText(contents)
        if (!temporary.renameTo(file)) file.writeText(contents)
    }
}

private class SuggestionQuery(private val term: String) {
    private val first = term.firstOrNull() ?: '\u0000'
    private val lower = first.lowercaseChar()
    private val upper = first.uppercaseChar()

    fun matches(value: String): Boolean {
        if (term.isEmpty()) return true
        if (first.code >= 128) return value.contains(term, ignoreCase = true)
        for (index in 0..value.length - term.length) {
            // Only rule out ASCII mismatches. Even an ASCII query can match e.g. İ or K.
            val char = value[index]
            if (char.code < 128 && char != lower && char != upper) continue
            if (value.regionMatches(index, term, 0, term.length, ignoreCase = true)) return true
        }
        return false
    }
}

private fun <T> Iterable<T>.toJson(transform: (T) -> JSONObject): JSONArray = JSONArray().also { array ->
    for (item in this) array.put(transform(item))
}
