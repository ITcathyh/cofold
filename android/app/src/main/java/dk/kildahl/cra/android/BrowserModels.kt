package dk.kildahl.cra.android

import android.content.Context
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    var url: String = BrowserSearch.homeUrl,
    var title: String = "New tab",
    var lastActive: Long = System.currentTimeMillis(),
    var incognito: Boolean = false,
    var spaceId: String = BrowserSpace.defaultId,
    var pinned: Boolean = false,
)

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

data class HistoryEntry(
    val url: String,
    val title: String,
    val visitedAt: Long = System.currentTimeMillis(),
)

object BrowserSearch {
    const val homeUrl = "about:cofold"
    private const val searchUrl = "https://duckduckgo.com/?q="

    fun destination(input: String): String {
        val value = input.trim()
        if (value.isEmpty()) return homeUrl
        if (value == homeUrl || value.startsWith("about:")) return value
        if (value.startsWith("javascript:", ignoreCase = true)) return homeUrl
        val withScheme = if (value.contains("://")) value else "https://$value"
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
    var selectedId: String? = null
        private set

    init {
        directory.mkdirs()
        load()
        if (spaces.isEmpty()) spaces += BrowserSpace.default()
        if (tabs.isEmpty()) tabs += BrowserTab()
        if (selectedId == null || tabs.none { it.id == selectedId }) selectedId = tabs.first().id
        save()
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
        selectedId = id
        tab.lastActive = System.currentTimeMillis()
        save()
        return tab
    }

    fun update(id: String, url: String? = null, title: String? = null) {
        val tab = tabs.firstOrNull { it.id == id } ?: return
        if (!url.isNullOrBlank() && (url == BrowserSearch.homeUrl || !url.startsWith("about:"))) tab.url = url
        if (!title.isNullOrBlank()) tab.title = title
        save()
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

    fun close(id: String): BrowserTab? {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return selected
        val wasSelected = selectedId == id
        tabs.removeAt(index)
        if (tabs.isEmpty()) tabs += BrowserTab()
        if (wasSelected) selectedId = tabs[index.coerceAtMost(tabs.lastIndex)].id
        save()
        return selected
    }

    fun archive(id: String): BrowserTab? {
        val tab = tabs.firstOrNull { it.id == id } ?: return selected
        tabs.remove(tab)
        if (!tab.incognito) archived.removeAll { it.url == tab.url && it.title == tab.title }
        if (!tab.incognito) archived.add(0, tab)
        if (tabs.isEmpty()) tabs += BrowserTab()
        if (selectedId == id) selectedId = tabs.first().id
        save()
        return selected
    }

    fun restore(id: String): BrowserTab? {
        val tab = archived.firstOrNull { it.id == id } ?: return selected
        archived.remove(tab)
        tabs.add(0, tab.copy(lastActive = System.currentTimeMillis()))
        selectedId = tab.id
        save()
        return tab
    }

    fun addHistory(url: String, title: String) {
        if (url.isBlank() || url.startsWith("about:") || url.startsWith("file:")) return
        history.removeAll { it.url == url }
        history.add(0, HistoryEntry(url, title.ifBlank { BrowserSearch.display(url) }))
        while (history.size > 500) history.removeAt(history.lastIndex)
        saveHistory()
    }

    fun clearHistory() {
        history.clear()
        saveHistory()
    }

    fun clearArchived() {
        archived.clear()
        save()
    }

    fun exportData(): String {
        val root = JSONObject().put("version", 1)
            .put("session", sessionJson())
            .put("history", history.toJson { item ->
                JSONObject().put("url", item.url).put("title", item.title).put("visitedAt", item.visitedAt)
            })
        return root.toString(2)
    }

    fun importData(contents: String): Boolean {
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
        }.getOrDefault(false)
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
        }
        runCatching {
            val saved = JSONArray(historyFile.readText())
            for (index in 0 until saved.length()) {
                val item = saved.getJSONObject(index)
                history += HistoryEntry(item.getString("url"), item.optString("title"), item.optLong("visitedAt"))
            }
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

    private fun save() {
        runCatching {
            directory.mkdirs()
            writeAtomically(sessionFile, sessionJson().toString())
        }
    }

    private fun sessionJson(): JSONObject {
        return JSONObject().put("selectedId", selectedId)
                .put("spaces", spaces.toJson { space ->
                    JSONObject().put("id", space.id).put("name", space.name).put("color", space.color)
                })
                .put("tabs", tabs.filterNot { it.incognito }.toJson(::tabJson))
                .put("archived", archived.toJson(::tabJson))
    }

    private fun saveHistory() {
        runCatching {
            writeAtomically(historyFile, history.toJson { item ->
                JSONObject().put("url", item.url).put("title", item.title).put("visitedAt", item.visitedAt)
            }.toString())
        }
    }

    private fun tabJson(tab: BrowserTab): JSONObject = JSONObject()
        .put("id", tab.id)
        .put("url", tab.url)
        .put("title", tab.title)
        .put("lastActive", tab.lastActive)
        .put("incognito", tab.incognito)
        .put("spaceId", tab.spaceId)
        .put("pinned", tab.pinned)

    private fun writeAtomically(file: File, contents: String) {
        val temporary = File(file.parentFile, "${file.name}.tmp")
        temporary.writeText(contents)
        if (!temporary.renameTo(file)) file.writeText(contents)
    }
}

private fun <T> Iterable<T>.toJson(transform: (T) -> JSONObject): JSONArray = JSONArray().also { array ->
    for (item in this) array.put(transform(item))
}
