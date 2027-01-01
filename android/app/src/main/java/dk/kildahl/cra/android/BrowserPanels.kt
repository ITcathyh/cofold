package dk.kildahl.cra.android

import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView

internal fun BrowserUi.panelGroup(parent: LinearLayout, title: Int? = null): LinearLayout {
    val gap = if (parent.childCount == 0) 0 else dp(if (title == null) 12 else 20)
    if (title != null) {
        parent.addView(text(context.getString(title), 14, muted, true), lp().apply {
            marginStart = dp(12)
            topMargin = gap
            bottomMargin = dp(8)
        })
    }
    return column().apply {
        background = rounded(surface, 20)
        clipToOutline = true
        dividerDrawable = GradientDrawable().apply { setColor(line); setSize(-1, 1) }
        dividerPadding = dp(16)
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        parent.addView(this, lp().apply { if (title == null) topMargin = gap })
    }
}

internal fun BrowserUi.panelAction(image: Int, label: String, color: Int, action: () -> Unit) = row().apply {
    minimumHeight = dp(54)
    setPadding(dp(16), dp(8), dp(16), dp(8))
    addView(icon(image, null, 22, color), lp(24, 24))
    addView(text(label, 16, color), lp(0, -2, 1f).apply { marginStart = dp(14) })
    press(action)
}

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
    fun LinearLayout.item(image: Int, label: Int, action: () -> Unit) {
        addView(actionRow(image, getString(label), choose(action)))
    }
    fun library() {
        val choices = column()
        panelGroup(choices).apply {
            item(R.drawable.ic_bookmark, R.string.bookmarks) { showLibrary(R.string.bookmarks) }
            item(R.drawable.ic_book, R.string.reading_list) { showLibrary(R.string.reading_list) }
            item(R.drawable.ic_history, R.string.history) { showLibrary(R.string.history) }
            item(R.drawable.ic_archive, R.string.archive) { showLibrary(R.string.archive) }
        }
        dialog = sheet(getString(R.string.panels_library), ScrollView(context).apply { addView(choices) })
    }

    if (web && tab != null) {
        fun quick(image: Int, label: Int, description: Int = label, active: Boolean = false, action: () -> Unit) = row().apply {
            val stacked = resources.configuration.fontScale > 1.2f || resources.configuration.screenWidthDp < 350
            if (stacked) {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            minimumHeight = dp(60)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = rounded(if (active) tint else surface, 18)
            isSelected = active
            contentDescription = getString(description)
            addView(icon(image, null, 20, if (active) Color.WHITE else accent).apply {
                background = rounded(if (active) purple else tint, 12)
            }, lp(34, 34))
            addView(text(getString(label), 14, if (active) accent else ink, true).apply {
                if (stacked) gravity = Gravity.CENTER
            }, lp().apply { if (stacked) topMargin = dp(5) else marginStart = dp(10) })
            press(choose(action))
        }
        fun pair(left: View, right: View) {
            content.addView(row().apply {
                addView(left, lp(0, -1, 1f).apply { marginEnd = dp(8) })
                addView(right, lp(0, -1, 1f))
            }, lp().apply { if (content.childCount > 0) topMargin = dp(8) })
        }
        pair(quick(R.drawable.ic_reader, if (readerEnabled) R.string.exit_reader else R.string.reader_mode,
            active = readerEnabled) { toggleReaderMode() },
            quick(R.drawable.ic_copy, R.string.copy_link) { copyLink() })
        if (!isPrivate) {
            val saved = store.isBookmarked(url)
            val later = store.readingList.any { it.url == url }
            pair(quick(R.drawable.ic_bookmark, if (saved) R.string.panels_bookmarked else R.string.panels_bookmark,
                if (saved) R.string.panels_remove_bookmark else R.string.add_bookmark, saved) { toggleBookmark(url) },
                quick(R.drawable.ic_book, if (later) R.string.panels_saved else R.string.panels_read_later,
                    if (later) R.string.panels_remove_reading else R.string.save_later, later) { toggleReadingList(url) })
        }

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
        panelGroup(content).addView(nav, lp())
        panelGroup(content).apply {
            if (!isPrivate) {
                addView(panelAction(R.drawable.ic_pin, getString(if (tab.pinned) R.string.unpin_page else R.string.pin_page),
                    if (tab.pinned) accent else ink, choose { togglePin(tab) }).apply { isSelected = tab.pinned })
                item(R.drawable.ic_layers, R.string.move_page) { showSpaces(tab) }
            }
            addView(panelAction(R.drawable.ic_share, getString(R.string.share_page), ink, choose { shareCurrentPage() }))
        }
    }
    panelGroup(content).apply {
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
        shown = if (query.isEmpty()) all else candidates.matchingEntries(query)
        term = query
        return true
    }
}

private class LibraryRow(ui: BrowserUi) : LinearLayout(ui.context) {
    val badge = ui.text("", 18, ui.accent, true).apply { gravity = Gravity.CENTER }
    val title = ui.text("", 16, ui.ink, true)
    val detail = ui.text("", 13, ui.muted)
    val status = ui.text("", 13, ui.accent, true)
    val remove = ui.icon(R.drawable.ic_close, null, 18, ui.muted) {}

    init {
        with(ui) {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(2), dp(12))
            addView(badge, lp(40, 40))
            title.maxLines = 2
            title.ellipsize = TextUtils.TruncateAt.END
            detail.setSingleLine()
            detail.ellipsize = TextUtils.TruncateAt.END
            addView(column().apply {
                addView(title)
                addView(row().apply {
                    addView(status, lp(-2).apply { marginEnd = dp(8) })
                    addView(detail, lp(0, -2, 1f))
                }, lp().apply { topMargin = dp(3) })
            }, lp(0, -2, 1f).apply { marginStart = dp(12) })
            addView(remove, lp(48, 48))
        }
    }
}

internal fun MainActivity.showLibrary(kind: Int): Unit = with(ui) {
    lateinit var dialog: Dialog
    val (searchHint, emptyHint, symbol) = when (kind) {
        R.string.bookmarks -> Triple(R.string.panels_search_bookmarks, R.string.panels_empty_bookmarks, R.drawable.ic_bookmark)
        R.string.reading_list -> Triple(R.string.panels_search_reading, R.string.panels_empty_reading, R.drawable.ic_book)
        R.string.history -> Triple(R.string.panels_search_history, R.string.panels_empty_history, R.drawable.ic_history)
        else -> Triple(R.string.panels_search_archive, R.string.panels_empty_archive, R.drawable.ic_archive)
    }
    fun snapshot() = LibraryFilter(when (kind) {
        R.string.bookmarks -> store.bookmarks
        R.string.reading_list -> store.readingList
        R.string.history -> store.history
        else -> store.archived
    })
    val search = field(getString(searchHint)).apply {
        background = null
        setPaddingRelative(dp(14), dp(6), dp(8), dp(6))
        val magnifier = context.getDrawable(R.drawable.ic_search)!!.mutate().apply {
            setBounds(0, 0, dp(20), dp(20))
            setTint(muted)
        }
        setCompoundDrawablesRelative(magnifier, null, null, null)
        compoundDrawablePadding = dp(10)
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }
    val clearSearch = icon(R.drawable.ic_close, getString(R.string.panels_clear_search), 18, muted) {
        search.text.clear()
    }.apply { visibility = View.GONE }
    val controls = row().apply {
        addView(row().apply {
            background = rounded(surface, 24)
            addView(search, lp(0, -2, 1f))
            addView(clearSearch, lp(48, 48))
        }, lp(0, -2, 1f))
    }
    val heading = text("", 17, ink, true).apply {
        gravity = Gravity.CENTER
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val tip = text(getString(emptyHint), 15, muted).apply {
        gravity = Gravity.CENTER
        maxWidth = dp(340)
        setLineSpacing(0f, 1.2f)
    }
    val emblem = icon(symbol, null, 28, accent).apply { background = rounded(tint, 21) }
    val empty = ScrollView(context).apply {
        addView(column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14), dp(22), dp(14), dp(30))
            addView(emblem, lp(56, 56).apply { bottomMargin = dp(14) })
            addView(heading, lp())
            addView(tip, lp(-2).apply { topMargin = dp(7) })
        })
    }
    val list = ListView(context).apply {
        background = rounded(surface, 20)
        clipToOutline = true
        divider = ColorDrawable(line)
        dividerHeight = 1
    }
    val results = FrameLayout(context).apply {
        minimumHeight = dp(88)
        addView(list, -1, -2)
        addView(empty, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        // Keep the search field still as rows disappear, within the space left by the keyboard.
        list.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            if (bottom - top > minimumHeight) minimumHeight = bottom - top
        }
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
        emblem.visibility = if (noEntries) View.VISIBLE else View.GONE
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
    val clearAll = button(getString(R.string.panels_clear_all)) {
        AlertDialog.Builder(dialog.context)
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
            }.show().getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(danger)
    }.apply {
        setTextColor(danger)
        setPadding(dp(8), 0, dp(8), 0)
    }
    controls.addView(clearAll, lp(-2).apply { marginStart = dp(6) })
    list.adapter = object : BaseAdapter() {
        override fun getCount() = entries.shown.size
        override fun getItem(position: Int) = entries.shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = getItem(position)
            val cell = convertView as? LibraryRow ?: LibraryRow(ui)
            val site = BrowserSearch.display(item.url)
            val name = item.title.ifBlank { site }
            styleSiteBadge(cell.badge, site, 14)
            cell.title.text = name
            cell.status.visibility = if (item is ReadingListEntry || item is BrowserTab) View.VISIBLE else View.GONE
            cell.detail.text = when (item) {
                is Bookmark -> site
                is ReadingListEntry -> {
                    cell.status.setText(if (item.isRead) R.string.panels_read else R.string.panels_unread)
                    cell.status.setTextColor(if (item.isRead) muted else accent)
                    site
                }
                is HistoryEntry -> {
                    val age = if (entries.openedAt - item.visitedAt < DateUtils.MINUTE_IN_MILLIS) {
                        getString(R.string.home_just_now)
                    } else DateUtils.getRelativeTimeSpanString(item.visitedAt, entries.openedAt, DateUtils.MINUTE_IN_MILLIS)
                    getString(R.string.home_visit, site, age)
                }
                is BrowserTab -> {
                    cell.status.setText(R.string.panels_restore)
                    val space = store.spaces.find { it.id == item.spaceId } ?: store.spaces.first()
                    "${spaceLabel(space)} · $site"
                }
            }
            cell.press {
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
            val hasInput = !text.isNullOrEmpty()
            clearSearch.visibility = if (hasInput) View.VISIBLE else View.GONE
            clearAll.visibility = if (hasInput) View.GONE else View.VISIBLE
            if (entries.search(text.toString())) updateList()
            list.setSelection(0)
        }
        override fun afterTextChanged(text: Editable?) = Unit
    })
    refresh()
    val content = column().apply {
        addView(controls, lp().apply { bottomMargin = dp(10) })
        addView(results, lp())
    }
    dialog = sheet(getString(kind), content)
}
