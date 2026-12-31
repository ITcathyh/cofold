package dk.kildahl.cra.android

import android.app.AlertDialog
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView

internal fun MainActivity.showMenu(): Unit = with(ui) {
    lateinit var dialog: Dialog
    val content = column()
    val tab = store.selected
    val url = currentWebView?.url ?: tab?.url.orEmpty()
    val web = !onHome
    val newTabLabel = if (isPrivate) R.string.new_private_tab else R.string.new_tab
    fun choose(action: () -> Unit): () -> Unit = {
        dialog.dismiss()
        action()
    }
    fun group(container: LinearLayout = content) = column().apply {
        background = rounded(surface, 21)
        clipToOutline = true
        container.addView(this, lp().apply { bottomMargin = dp(12) })
    }
    fun LinearLayout.item(image: Int, label: Int, action: () -> Unit) {
        if (childCount > 0) addView(View(context).apply { setBackgroundColor(line) }, lp().apply { height = 1 })
        addView(actionRow(image, getString(label), choose(action)))
    }
    fun library() {
        val choices = column()
        group(choices).apply {
            item(R.drawable.ic_bookmark, R.string.bookmarks) { showLibrary(R.string.bookmarks) }
            item(R.drawable.ic_book, R.string.reading_list) { showLibrary(R.string.reading_list) }
            item(R.drawable.ic_history, R.string.history) { showLibrary(R.string.history) }
            item(R.drawable.ic_archive, R.string.archive) { showLibrary(R.string.archive) }
        }
        dialog = sheet(getString(R.string.panels_library), ScrollView(context).apply { addView(choices) })
    }

    if (web && tab != null) {
        val tools = row().apply { gravity = Gravity.TOP }
        fun quick(image: Int, label: Int, description: Int = label, active: Boolean = false, action: () -> Unit) {
            val color = if (active) accent else ink
            val tile = column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                contentDescription = getString(description)
                setOnClickListener {
                    dialog.dismiss()
                    action()
                }
                addView(icon(image, null, 23, color).apply {
                    background = rounded(if (active) tint else soft, 18)
                }, lp(54, 51))
                addView(text(getString(label), 13, color).apply {
                    gravity = Gravity.CENTER
                }, lp().apply { topMargin = dp(6) })
            }
            tools.addView(tile, lp(0, -2, 1f))
        }
        quick(R.drawable.ic_reader, if (readerEnabled) R.string.exit_reader else R.string.reader_mode,
            active = readerEnabled) { toggleReaderMode() }
        if (!isPrivate) {
            val saved = store.isBookmarked(url)
            val later = store.readingList.any { it.url == url }
            quick(R.drawable.ic_bookmark, if (saved) R.string.panels_bookmarked else R.string.panels_bookmark,
                if (saved) R.string.panels_remove_bookmark else R.string.add_bookmark, saved) { toggleBookmark(url) }
            quick(R.drawable.ic_book, if (later) R.string.panels_saved else R.string.panels_read_later,
                if (later) R.string.panels_remove_reading else R.string.save_later, later) { toggleReadingList(url) }
        }
        quick(R.drawable.ic_copy, R.string.copy_link) { copyLink() }
        content.addView(tools, lp().apply { bottomMargin = dp(17) })

        val nav = row()
        fun navigate(image: Int, label: Int, enabled: Boolean = true, action: () -> Unit) {
            nav.addView(icon(image, getString(label), action = choose(action)).apply {
                isEnabled = enabled
                if (!enabled) alpha = 0.35f
            }, lp(0, 52, 1f))
        }
        navigate(R.drawable.ic_back, R.string.back) { back() }
        navigate(R.drawable.ic_forward, R.string.forward, currentWebView?.canGoForward() == true) {
            currentWebView?.goForward()
        }
        navigate(R.drawable.ic_home, R.string.home) { goHome() }
        navigate(R.drawable.ic_plus, newTabLabel) { showSearch(true) }
        navigate(R.drawable.ic_tabs, R.string.tabs) { showTabs() }
        group().addView(nav, lp())
        group().apply {
            if (!isPrivate) {
                item(R.drawable.ic_pin, if (tab.pinned) R.string.unpin_page else R.string.pin_page) { togglePin(tab) }
                item(R.drawable.ic_layers, R.string.move_page) { showSpaces(tab) }
            }
            item(R.drawable.ic_share, R.string.share_page) { shareCurrentPage() }
        }
    }
    group().apply {
        if (!web) item(R.drawable.ic_plus, newTabLabel) { showSearch(true) }
        if (isPrivate) {
            item(R.drawable.ic_tabs, R.string.regular_tabs) { switchPrivacy() }
        } else {
            item(R.drawable.ic_private, R.string.new_private_tab) { newPrivateTab() }
            item(R.drawable.ic_book, R.string.panels_library) { library() }
            item(R.drawable.ic_layers, R.string.spaces) { showSpaces() }
        }
        item(R.drawable.ic_settings, R.string.settings) { showSettings() }
    }
    val title = if (web) BrowserSearch.display(url) else getString(R.string.app_name)
    dialog = sheet(title, ScrollView(context).apply { addView(content) })
}

internal class LibraryFilter(entries: List<LibraryEntry>) {
    // A page can finish loading and update history while the sheet is open.
    val all = entries.toList()
    val openedAt = System.currentTimeMillis()
    private var term = ""
    var shown = all
        private set

    fun search(input: String): Boolean {
        val query = input.trim()
        if (query == term) return false
        val candidates = if (query.startsWith(term)) shown else all
        shown = if (query.isEmpty()) all else candidates.filter {
            it.title.contains(query, true) || it.url.contains(query, true)
        }
        term = query
        return true
    }
}

private class LibraryRow(ui: BrowserUi) : LinearLayout(ui.context) {
    val badge = ui.text("", 17, ui.accent, true).apply {
        gravity = Gravity.CENTER
        background = ui.rounded(ui.tint, 11)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val title = ui.text("", 15, ui.ink, true)
    val detail = ui.text("", 13, ui.muted)
    val restore = ui.text(context.getString(R.string.panels_restore), 13, ui.accent)
    val remove = ui.icon(R.drawable.ic_close, null, 18, ui.muted) {}

    init {
        with(ui) {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(8), dp(2), dp(8))
            addView(badge, lp(34, 34))
            val labels = column()
            for (label in listOf(title, detail)) {
                label.setSingleLine()
                label.ellipsize = TextUtils.TruncateAt.END
                labels.addView(label, lp())
            }
            addView(labels, lp(0, -2, 1f).apply { leftMargin = dp(11); rightMargin = dp(5) })
            addView(restore, lp(-2))
            addView(remove, lp(48, 48))
        }
    }
}

internal fun MainActivity.showLibrary(kind: Int): Unit = with(ui) {
    lateinit var dialog: Dialog
    val (searchHint, emptyHint) = when (kind) {
        R.string.bookmarks -> R.string.panels_search_bookmarks to R.string.panels_empty_bookmarks
        R.string.reading_list -> R.string.panels_search_reading to R.string.panels_empty_reading
        R.string.history -> R.string.panels_search_history to R.string.panels_empty_history
        else -> R.string.panels_search_archive to R.string.panels_empty_archive
    }
    fun snapshot() = LibraryFilter(when (kind) {
        R.string.bookmarks -> store.bookmarks
        R.string.reading_list -> store.readingList
        R.string.history -> store.history
        else -> store.archived
    })
    val controls = row()
    val search = field(getString(searchHint)).apply { contentDescription = hint }
    controls.addView(search, lp(0, 50, 1f))
    val empty = column().apply {
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(24), dp(16), dp(30))
    }
    val symbol = icon(R.drawable.ic_book, null, 30, accent)
    val heading = text("", 17, ink, true)
    val tip = text(getString(emptyHint), 14, muted).apply { gravity = Gravity.CENTER }
    empty.addView(symbol, lp(48, 48))
    empty.addView(heading, lp(-2))
    empty.addView(tip, lp().apply { topMargin = dp(7) })
    val list = ListView(context).apply {
        background = rounded(surface, 21)
        clipToOutline = true
        divider = ColorDrawable(line)
        dividerHeight = 1
    }
    var entries = snapshot()
    fun updateList() {
        val noResults = entries.shown.isEmpty()
        list.visibility = if (noResults) View.GONE else View.VISIBLE
        empty.visibility = if (noResults) View.VISIBLE else View.GONE
        (list.adapter as BaseAdapter).notifyDataSetChanged()
    }
    fun refresh() {
        val noEntries = entries.all.isEmpty()
        controls.visibility = if (noEntries) View.GONE else View.VISIBLE
        symbol.setImageResource(if (noEntries) R.drawable.ic_book else R.drawable.ic_search)
        heading.setText(if (noEntries) R.string.panels_empty else R.string.no_matches)
        tip.visibility = if (noEntries) View.VISIBLE else View.GONE
        entries.search(search.text.toString())
        updateList()
    }
    fun changed() {
        entries = snapshot()
        refresh()
        refreshSurfaces()
    }
    controls.addView(button(getString(R.string.clear)) {
        AlertDialog.Builder(context)
            .setMessage(getString(R.string.panels_confirm_clear, getString(kind)))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.clear) { _, _ ->
                when (kind) {
                    R.string.bookmarks -> store.clearBookmarks()
                    R.string.reading_list -> store.clearReadingList()
                    R.string.history -> store.clearHistory()
                    R.string.archive -> store.clearArchived()
                }
                changed()
            }.show()
    }.apply { setTextColor(danger) }, lp(-2, 48))
    list.adapter = object : BaseAdapter() {
        override fun getCount() = entries.shown.size
        override fun getItem(position: Int) = entries.shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = getItem(position)
            val cell = convertView as? LibraryRow ?: LibraryRow(ui)
            val site = BrowserSearch.display(item.url)
            val name = item.title.ifBlank { site }
            cell.badge.text = site.take(1).uppercase()
            cell.title.text = name
            cell.detail.text = when (item) {
                is Bookmark -> site
                is ReadingListEntry -> {
                    val status = getString(if (item.isRead) R.string.panels_read else R.string.panels_unread)
                    "$site · $status"
                }
                is HistoryEntry -> {
                    val age = DateUtils.getRelativeTimeSpanString(item.visitedAt, entries.openedAt, DateUtils.MINUTE_IN_MILLIS)
                    "$site · $age"
                }
                is BrowserTab -> {
                    val space = store.spaces.find { it.id == item.spaceId } ?: store.spaces.first()
                    "${spaceLabel(space)} · $site"
                }
            }
            cell.restore.visibility = if (item is BrowserTab) View.VISIBLE else View.GONE
            cell.setOnClickListener {
                dialog.dismiss()
                if (item is BrowserTab) {
                    restoreTab(item)
                } else {
                    if (item is ReadingListEntry) store.markReadingListRead(item.url)
                    openSaved(item.url)
                }
            }
            cell.remove.contentDescription = getString(R.string.panels_remove, name)
            cell.remove.setOnClickListener {
                when (item) {
                    is Bookmark -> store.removeBookmark(item.url)
                    is ReadingListEntry -> store.removeFromReadingList(item.url)
                    is HistoryEntry -> store.removeHistory(item.url)
                    is BrowserTab -> store.removeArchived(item.id)
                }
                changed()
            }
            return cell
        }
    }
    search.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {
            if (entries.search(text.toString())) updateList()
            list.setSelection(0)
        }
        override fun afterTextChanged(text: Editable?) = Unit
    })
    refresh()
    val content = column().apply {
        addView(controls, lp().apply { bottomMargin = dp(10) })
        addView(list, lp())
        addView(empty, lp())
    }
    dialog = sheet(getString(kind), content)
}
