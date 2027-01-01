package dk.kildahl.cra.android

import android.app.AlertDialog
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch

private fun BrowserUi.choice(label: String, selected: Boolean, image: Int? = null, action: () -> Unit) = row().apply {
    val color = if (selected) accent else ink
    minimumHeight = dp(if (image == null) 48 else 56)
    setPadding(dp(16), dp(8), dp(16), dp(8))
    isSelected = selected
    if (selected) setBackgroundColor(tint)
    if (image != null) addView(icon(image, null, 21, color), lp(24, 24).apply { marginEnd = dp(14) })
    addView(text(label, 16, color, selected), lp(0, -2, 1f))
    if (selected) addView(icon(R.drawable.ic_check, null, 20, accent), lp(24, 24).apply { marginStart = dp(8) })
    press(action)
}

internal fun MainActivity.showSpaces(moving: BrowserTab? = null) = with(ui) {
    lateinit var dialog: Dialog
    val content = column()
    val spaces = panelGroup(content)
    store.spaces.forEachIndexed { index, space ->
        val selected = space.id == (moving?.spaceId ?: currentSpace.id)
        spaces.addView(choice(spaceLabel(space), selected, spaceIcon(index)) {
            dialog.dismiss()
            if (moving == null) switchSpace(space) else moveTab(moving, space)
        })
    }
    panelGroup(content).addView(panelAction(R.drawable.ic_plus, getString(R.string.new_space), accent) {
        dialog.dismiss()
        createSpace(moving)
    })
    dialog = sheet(getString(if (moving == null) R.string.spaces else R.string.move_page),
        ScrollView(context).apply { addView(content) })
}

internal fun MainActivity.createSpace(moving: BrowserTab? = null) = with(ui) {
    lateinit var dialog: Dialog
    val name = field(getString(R.string.space_name))
    fun create() {
        val value = name.text.toString().trim()
        if (value.isEmpty() || store.spaces.any { spaceLabel(it).equals(value, true) }) {
            name.error = getString(R.string.invalid_space)
            return
        }
        dialog.dismiss()
        val space = store.createSpace(value)
        if (moving == null) switchSpace(space) else moveTab(moving, space)
    }
    name.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    name.setOnEditorActionListener { _, _, _ -> create(); true }
    val form = row().apply {
        addView(name, lp(0, -2, 1f))
        addView(button(getString(R.string.create), ::create).apply {
            setPadding(dp(18), dp(6), dp(18), dp(6))
            minHeight = dp(50)
            setTextColor(Color.WHITE)
            background = rounded(purple, 26)
        }, lp(-2).apply { marginStart = dp(10) })
    }
    dialog = sheet(getString(R.string.new_space), form, name)
}

internal fun MainActivity.showPageSecurity() {
    val view = currentWebView ?: return
    val secure = view.url?.startsWith("https://") == true && view.certificate != null
    val content = ui.column().apply {
        addView(ui.text(view.url.orEmpty(), 15, ui.accent))
        addView(ui.text(getString(if (secure) R.string.encrypted else R.string.not_encrypted), 15, ui.muted),
            ui.lp().apply { topMargin = ui.dp(12) })
    }
    ui.sheet(getString(if (secure) R.string.secure_connection else R.string.insecure_connection),
        ScrollView(this).apply { addView(content) })
}

internal fun MainActivity.showSettings() = with(ui) {
    lateinit var dialog: Dialog
    val content = column()
    val search = panelGroup(content, R.string.search)
    var collapse: (() -> Unit)? = null
    fun engineSetting(title: Int, followDefault: Boolean) {
        fun current() = if (followDefault) preferences.lookupEngine else preferences.searchEngine
        fun name(engine: SearchEngine?) = getString(engine?.label ?: R.string.follow_search_engine)
        val choices = column().apply { visibility = View.GONE }
        val value = text(name(current()), 14, accent, true)
        val arrow = icon(R.drawable.ic_down, null, 18, muted)
        val header = row().apply {
            setPadding(dp(16), dp(11), dp(16), dp(11))
            addView(column().apply {
                addView(text(getString(title), 16))
                addView(value, lp().apply { topMargin = dp(3) })
            }, lp(0, -2, 1f))
            addView(arrow, lp(24, 24).apply { marginStart = dp(10) })
        }
        header.press {
            val wasOpen = choices.visibility == View.VISIBLE
            collapse?.invoke()
            if (wasOpen) return@press
            choices.visibility = View.VISIBLE
            arrow.rotation = 180f
            collapse = {
                choices.visibility = View.GONE
                choices.removeAllViews()
                arrow.rotation = 0f
                collapse = null
            }
            val engines = if (followDefault) listOf(null) + SearchEngine.entries else SearchEngine.entries
            for (engine in engines) {
                choices.addView(choice(name(engine), current() == engine) {
                    if (engine == null || followDefault) preferences.lookupEngine = engine
                    else preferences.searchEngine = engine
                    value.text = name(engine)
                    collapse?.invoke()
                })
            }
        }
        search.addView(column().apply {
            addView(header)
            addView(choices)
        })
    }
    engineSetting(R.string.default_search_engine, false)
    engineSetting(R.string.lookup_search_engine, true)

    fun switchColors(on: Int, off: Int) = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(on, off)
    )
    val thumb = switchColors(if (dark) accent else purple, Color.WHITE)
    val track = switchColors(accent, muted).withAlpha(104)
    fun LinearLayout.setting(label: Int, value: Boolean, change: (Boolean) -> Unit) {
        addView(Switch(context).apply {
            text = getString(label)
            textSize = 16f
            setTextColor(ink)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            minimumHeight = dp(56)
            switchPadding = dp(12)
            thumbTintList = thumb
            trackTintList = track
            isChecked = value
            setOnCheckedChangeListener { _, enabled -> change(enabled) }
        })
    }
    panelGroup(content, R.string.panels_appearance).apply {
        setting(R.string.bottom_address, preferences.addressBarAtBottom) {
            preferences.addressBarAtBottom = it
            refreshSurfaces()
        }
        setting(R.string.compact_toolbar, preferences.compactToolbar) {
            preferences.compactToolbar = it
            refreshSurfaces()
        }
        setting(R.string.dark_appearance, preferences.darkAppearance) {
            preferences.darkAppearance = it
            dialog.dismiss()
            refreshSurfaces()
        }
    }
    panelGroup(content, R.string.panels_browsing_privacy).apply {
        setting(R.string.block_trackers, preferences.blockingEnabled) { preferences.blockingEnabled = it }
        setting(R.string.lock_private, preferences.privateTabsLocked) {
            dialog.dismiss()
            changePrivateLock(it)
        }
        setting(R.string.desktop_site, preferences.desktopSite, ::setDesktop)
        addView(actionRow(R.drawable.ic_globe, getString(R.string.set_default)) {
            dialog.dismiss()
            requestDefaultBrowser()
        })
    }
    panelGroup(content, R.string.panels_data).apply {
        addView(actionRow(R.drawable.ic_data_export, getString(R.string.export_data)) {
            dialog.dismiss()
            transferData(true)
        }.apply { contentDescription = getString(R.string.export_data) })
        addView(actionRow(R.drawable.ic_data_import, getString(R.string.import_data)) {
            dialog.dismiss()
            transferData(false)
        })
        addView(panelAction(R.drawable.ic_trash, getString(R.string.clear_data), danger) {
            AlertDialog.Builder(dialog.context).setTitle(R.string.clear_data)
                .setMessage(R.string.clear_data_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.clear) { _, _ ->
                    dialog.dismiss()
                    store.clearHistory()
                    store.clearArchived()
                    CookieManager.getInstance().removeAllCookies(null)
                    refreshSurfaces()
                    showNotice(getString(R.string.cleared_data))
                }.show().getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(danger)
        })
    }
    dialog = sheet(getString(R.string.settings), ScrollView(context).apply { addView(content) })
}
