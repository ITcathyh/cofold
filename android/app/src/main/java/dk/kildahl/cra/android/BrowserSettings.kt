package dk.kildahl.cra.android

import android.app.AlertDialog
import android.app.Dialog
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.widget.ScrollView
import android.widget.Switch

internal fun MainActivity.showSpaces(moving: BrowserTab? = null) = with(ui) {
    lateinit var dialog: Dialog
    val content = column()
    store.spaces.forEach { space ->
        val selected = space.id == (moving?.spaceId ?: currentSpace.id)
        content.addView(actionRow(if (selected) R.drawable.ic_check else R.drawable.ic_layers, spaceLabel(space)) {
            dialog.dismiss()
            if (moving == null) switchSpace(space) else moveTab(moving, space)
        }.apply { if (selected) background = rounded(tint, 16) })
    }
    content.addView(actionRow(R.drawable.ic_plus, getString(R.string.new_space)) {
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
    name.imeOptions = EditorInfo.IME_ACTION_DONE
    name.setOnEditorActionListener { _, _, _ -> create(); true }
    val form = row().apply {
        addView(name, lp(0, 52, 1f))
        addView(button(getString(R.string.create), ::create).apply {
            setTextColor(android.graphics.Color.WHITE)
            background = rounded(purple, 26)
        }, lp(84, 52).apply { marginStart = dp(10) })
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
    fun setting(label: Int, value: Boolean, change: (Boolean) -> Unit) {
        content.addView(Switch(context).apply {
            text = getString(label)
            textSize = 16f
            setTextColor(ink)
            setPadding(dp(14), dp(4), dp(14), dp(4))
            minimumHeight = dp(54)
            isChecked = value
            setOnCheckedChangeListener { _, enabled -> change(enabled) }
        })
    }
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
    setting(R.string.block_trackers, preferences.blockingEnabled) { preferences.blockingEnabled = it }
    setting(R.string.desktop_site, preferences.desktopSite, ::setDesktop)
    setting(R.string.lock_private, preferences.privateTabsLocked) {
        dialog.dismiss()
        changePrivateLock(it)
    }
    content.addView(actionRow(R.drawable.ic_globe, getString(R.string.set_default)) {
        dialog.dismiss()
        requestDefaultBrowser()
    })
    content.addView(actionRow(R.drawable.ic_share, getString(R.string.export_data)) {
        dialog.dismiss()
        transferData(true)
    }.apply { contentDescription = getString(R.string.export_data) })
    content.addView(actionRow(R.drawable.ic_down, getString(R.string.import_data)) {
        dialog.dismiss()
        transferData(false)
    })
    content.addView(actionRow(R.drawable.ic_trash, getString(R.string.clear_data)) {
        dialog.dismiss()
        AlertDialog.Builder(this@showSettings).setTitle(R.string.clear_data)
            .setMessage(R.string.clear_data_confirm)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.clear) { _, _ ->
                store.clearHistory()
                store.clearArchived()
                CookieManager.getInstance().removeAllCookies(null)
                refreshSurfaces()
                showNotice(getString(R.string.cleared_data))
            }.show()
    })
    dialog = sheet(getString(R.string.settings), ScrollView(context).apply { addView(content) })
}
