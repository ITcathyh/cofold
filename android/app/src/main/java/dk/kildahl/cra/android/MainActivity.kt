package dk.kildahl.cra.android

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.app.KeyguardManager
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream

class MainActivity : Activity() {
    private companion object {
        const val filePickerRequestCode = 2001
        const val importRequestCode = 2002
        const val exportRequestCode = 2003
        const val webPermissionRequestCode = 2005
        const val privateUnlockRequestCode = 2006
    }
    private lateinit var store: BrowserStore
    private lateinit var preferences: AppPreferences
    private lateinit var root: FrameLayout
    private lateinit var webHost: FrameLayout
    private lateinit var homeSurface: View
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var address: EditText
    private lateinit var securityButton: TextView
    private lateinit var tabButton: TextView
    private lateinit var homeButton: TextView
    private lateinit var menuButton: TextView
    private lateinit var backButton: TextView
    private lateinit var forwardButton: TextView
    private lateinit var clearAddressButton: TextView
    private lateinit var loadingProgress: ProgressBar
    private var tabOverlay: View? = null
    private var currentWebView: WebView? = null
    private val webViews = mutableMapOf<String, WebView>()
    private var readerEnabled = false
    private var privateTabsUnlocked = true
    private var privateUnlockDialog: AlertDialog? = null
    private var pendingFilePicker: android.webkit.ValueCallback<Array<Uri>>? = null
    private var pendingWebPermission: android.webkit.PermissionRequest? = null
    private var pendingLaunchUrl: String? = null
    private var mobileUserAgent = ""
    private val desktopUserAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131 Safari/537.36"

    private var background = Color.rgb(247, 245, 242)
    private var surface = Color.rgb(255, 252, 248)
    private var ink = Color.rgb(33, 28, 53)
    private var muted = Color.rgb(119, 111, 131)
    private val accent = Color.rgb(81, 68, 164)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = background
        window.navigationBarColor = background
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        store = BrowserStore(this)
        preferences = AppPreferences(this)
        setAppearance(preferences.darkAppearance)
        buildInterface()
        showSelectedTab()
        if (preferences.onboardingShown) {
            handleLaunchIntent(intent)
        } else {
            pendingLaunchUrl = launchUrl(intent)
            showOnboarding()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            if (preferences.onboardingShown) handleLaunchIntent(intent) else pendingLaunchUrl = launchUrl(intent)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == filePickerRequestCode) {
            val result = if (resultCode == RESULT_OK && data?.data != null) arrayOf(data.data!!) else null
            pendingFilePicker?.onReceiveValue(result)
            pendingFilePicker = null
        } else if (requestCode == importRequestCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()?.let { contents ->
                val imported = store.importData(contents)
                if (imported) disposeAllWebViews()
                Toast.makeText(this, if (imported) "Data imported" else "Could not import that file", Toast.LENGTH_SHORT).show()
                if (imported) showSelectedTab()
            }
        } else if (requestCode == exportRequestCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runCatching {
                contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(store.exportData()) }
            }.onSuccess {
                Toast.makeText(this, "Data exported", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this, "Could not export data", Toast.LENGTH_SHORT).show()
            }
        } else if (requestCode == privateUnlockRequestCode) {
            privateUnlockDialog?.dismiss()
            privateUnlockDialog = null
            if (resultCode == RESULT_OK) {
                privateTabsUnlocked = true
                currentWebView?.visibility = View.VISIBLE
                showSelectedTab()
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == webPermissionRequestCode) {
            val request = pendingWebPermission
            pendingWebPermission = null
            if (request != null && grantResults.isNotEmpty() && grantResults.all { it == android.content.pm.PackageManager.PERMISSION_GRANTED }) {
                showWebPermissionDialog(request)
            } else {
                request?.deny()
            }
        }
    }

    override fun onPause() {
        if (::preferences.isInitialized && preferences.privateTabsLocked && store.selected?.incognito == true) {
            privateTabsUnlocked = false
            currentWebView?.visibility = View.GONE
        }
        super.onPause()
        currentWebView?.let { view ->
            store.update(view.tag as? String ?: return, view.url, view.title)
        }
        store.flushSaves()
    }

    override fun onResume() {
        super.onResume()
        if (::store.isInitialized && ::preferences.isInitialized && preferences.privateTabsLocked &&
            store.selected?.incognito == true && !privateTabsUnlocked && privateUnlockDialog?.isShowing != true
        ) {
            showPrivateUnlock()
        }
    }

    override fun onDestroy() {
        disposeAllWebViews()
        if (::store.isInitialized) store.close()
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (tabOverlay != null) {
            hideTabs()
            return
        }
        val selected = store.selected ?: return super.onBackPressed()
        val page = currentWebView
        if (page != null && page.canGoBack()) {
            page.goBack()
        } else if (!selected.url.startsWith("about:")) {
            disposeWebView(selected.id)
            store.archive(selected.id)
            showSelectedTab()
        } else {
            showTabs()
        }
    }

    private fun buildInterface() {
        root = FrameLayout(this).apply { setBackgroundColor(this@MainActivity.background) }
        setContentView(root)

        webHost = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        root.addView(webHost, FrameLayout.LayoutParams(-1, -1))

        homeSurface = buildHomeSurface()
        root.addView(homeSurface, FrameLayout.LayoutParams(-1, -1))

        topBar = buildTopBar()
        bottomBar = buildBottomBar()
        loadingProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            contentDescription = "Page loading"
            progressDrawable = rounded(accent, 2f, Color.TRANSPARENT)
        }
        root.addView(topBar, anchoredParams(height = 56, gravity = Gravity.TOP))
        root.addView(loadingProgress, anchoredParams(height = 2, gravity = Gravity.TOP).apply {
            topMargin = dp(55)
            leftMargin = dp(12)
            rightMargin = dp(12)
        })
        root.addView(bottomBar, anchoredParams(height = 64, gravity = Gravity.BOTTOM))
        applyContentInsets()
        applyAppearanceToViews()
    }

    private fun applyContentInsets() {
        val addressHeight = toolbarAddressHeight()
        val bottomHeight = toolbarBottomHeight()
        val contentTop = if (preferences.addressBarAtBottom) 0 else dp(addressHeight)
        val contentBottom = dp(bottomHeight + if (preferences.addressBarAtBottom) addressHeight else 0)
        (webHost.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = contentTop
            bottomMargin = contentBottom
        }.also { webHost.layoutParams = it }
        (homeSurface.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = contentTop
            bottomMargin = contentBottom
        }.also { homeSurface.layoutParams = it }
        (topBar.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = if (preferences.addressBarAtBottom) Gravity.BOTTOM else Gravity.TOP
            topMargin = 0
            bottomMargin = if (preferences.addressBarAtBottom) dp(bottomHeight) else 0
            height = dp(addressHeight)
        }.also { topBar.layoutParams = it }
        (bottomBar.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = Gravity.BOTTOM
            height = dp(bottomHeight)
        }.also { bottomBar.layoutParams = it }
        val topPadding = if (preferences.compactToolbar) 4 else 8
        val bottomPadding = if (preferences.compactToolbar) 6 else 8
        topBar.setPadding(dp(12), dp(topPadding), dp(12), dp(topPadding))
        bottomBar.setPadding(dp(12), dp(bottomPadding), dp(12), dp(bottomPadding))
        (loadingProgress.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = if (preferences.addressBarAtBottom) Gravity.BOTTOM else Gravity.TOP
            topMargin = if (preferences.addressBarAtBottom) 0 else dp(addressHeight - 1)
            bottomMargin = if (preferences.addressBarAtBottom) dp(bottomHeight + addressHeight - 1) else 0
        }.also { loadingProgress.layoutParams = it }
    }

    private fun toolbarAddressHeight(): Int = if (preferences.compactToolbar) 48 else 56

    private fun toolbarBottomHeight(): Int = if (preferences.compactToolbar) 56 else 64

    private fun contentAnchoredParams(): FrameLayout.LayoutParams = anchoredParams(height = -1, gravity = Gravity.TOP).apply {
        topMargin = if (preferences.addressBarAtBottom) 0 else dp(toolbarAddressHeight())
        bottomMargin = dp(toolbarBottomHeight() + if (preferences.addressBarAtBottom) toolbarAddressHeight() else 0)
    }

    private fun buildTopBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(this@MainActivity.background)
        }
        backButton = iconButton("‹", "Back") { currentWebView?.goBack() }
        forwardButton = iconButton("›", "Forward") { currentWebView?.goForward() }
        bar.addView(backButton, LinearLayout.LayoutParams(dp(36), -1))
        bar.addView(forwardButton, LinearLayout.LayoutParams(dp(36), -1))
        securityButton = iconButton("⌕", "Page security") { showPageSecurity() }
        bar.addView(securityButton, LinearLayout.LayoutParams(dp(34), -1))

        address = EditText(this).apply {
            setSingleLine(true)
            hint = getString(R.string.search_or_enter_address)
            textSize = 15f
            setTextColor(ink)
            setHintTextColor(muted)
            setPadding(dp(16), 0, dp(12), 0)
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            background = rounded(surface, 24f, Color.TRANSPARENT)
            setOnEditorActionListener { _, action, event ->
                if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                    navigateFromAddress()
                    true
                } else false
            }
            setOnFocusChangeListener { _, focused ->
                val selectedUrl = currentWebView?.url ?: store.selected?.url.orEmpty()
                if (focused) {
                    // Keep the compact origin view at rest, then expose the full URL while editing.
                    val fullUrl = selectedUrl.takeUnless { it.startsWith("about:") }.orEmpty()
                    if (text.toString() != fullUrl) setText(fullUrl)
                    if (text.isNotEmpty()) selectAll()
                    clearAddressButton.visibility = View.VISIBLE
                } else if (!selectedUrl.startsWith("about:")) {
                    setText(BrowserSearch.display(selectedUrl))
                    setSelection(length())
                    clearAddressButton.visibility = View.GONE
                } else {
                    setText("")
                    clearAddressButton.visibility = View.GONE
                }
            }
        }
        bar.addView(address, LinearLayout.LayoutParams(0, -1, 1f))

        clearAddressButton = iconButton("×", "Clear address") {
            address.text.clear()
            address.requestFocus()
            showKeyboard(address)
        }.apply { visibility = View.GONE }
        bar.addView(clearAddressButton, LinearLayout.LayoutParams(dp(40), -1))

        val reload = iconButton("↻", "Reload") {
            currentWebView?.reload() ?: address.requestFocus()
        }
        bar.addView(reload, LinearLayout.LayoutParams(dp(42), -1))
        return bar
    }

    private fun buildBottomBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(surface, 26f, 0x22000000)
        }
        tabButton = textButton("1", "Tabs") { showTabs() }
        homeButton = textButton("⌂", "Home") { goHome() }
        menuButton = textButton("•••", "Menu") { showMenu() }
        val plus = textButton("+", "New tab") { openNewTab() }
        bar.addView(tabButton, LinearLayout.LayoutParams(dp(64), -1))
        bar.addView(homeButton, LinearLayout.LayoutParams(dp(64), -1))
        bar.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(plus, LinearLayout.LayoutParams(dp(64), -1))
        bar.addView(menuButton, LinearLayout.LayoutParams(dp(64), -1))
        return bar
    }

    private fun buildHomeSurface(): View {
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(32), dp(24), dp(24))
        }
        val logo = TextView(this).apply {
            text = "Cofold"
            textSize = 36f
            setTextColor(ink)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        content.addView(logo, LinearLayout.LayoutParams(-1, -2))
        content.addView(label("Follow links. Keep your place.", 16f, muted), marginParams(top = 4))
        content.addView(label("A private browser for the pages you return to.", 14f, muted), marginParams(top = 2))

        val search = Button(this).apply {
            text = "Search the web"
            textSize = 16f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = rounded(accent, 24f, Color.TRANSPARENT)
            setOnClickListener { address.requestFocus(); showKeyboard(address) }
        }
        content.addView(search, marginParams(top = 28, height = 52))

        val quickActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val privateTab = textButton("Private", "New private tab") { openNewTab(incognito = true) }.apply {
            textSize = 14f
            background = rounded(surface, 20f, 0x18000000)
        }
        val openTabs = textButton("All tabs", "Tabs") { showTabs() }.apply {
            textSize = 14f
            background = rounded(surface, 20f, 0x18000000)
        }
        val history = textButton("History", "View browsing history") { showHistory() }.apply {
            textSize = 14f
            background = rounded(surface, 20f, 0x18000000)
        }
        quickActions.addView(privateTab, LinearLayout.LayoutParams(0, dp(44), 1f))
        quickActions.addView(openTabs, marginParams(start = 8, width = 0, height = 44).apply { weight = 1f })
        quickActions.addView(history, marginParams(start = 8, width = 0, height = 44).apply { weight = 1f })
        content.addView(quickActions, marginParams(top = 12, height = 44))
        content.addView(label("Privacy controls stay on this device", 13f, muted), marginParams(top = 18))

        content.addView(label("Spaces", 18f, ink), marginParams(top = 32))
        val spaceScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val spaces = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        store.spaces.forEach { space -> spaces.addView(spaceChip(space)) }
        val addSpace = textButton("+ New", "Create space") { createSpace() }
        spaces.addView(addSpace, marginParams(start = 8, width = 88, height = 42))
        spaceScroll.addView(spaces)
        content.addView(spaceScroll, marginParams(top = 10, height = 52))

        val pinned = store.tabs.filter { it.pinned }
        content.addView(label("Pinned", 18f, ink), marginParams(top = 26))
        if (pinned.isEmpty()) {
            content.addView(label("Pin a page from the menu and it will stay here.", 14f, muted), marginParams(top = 8))
        } else {
            pinned.forEach { tab -> content.addView(pageRow(tab, allowClose = false)) }
        }

        content.addView(label("Favorites", 18f, ink), marginParams(top = 26))
        if (store.bookmarks.isEmpty()) {
            content.addView(label("Bookmark a page from the menu to keep it here.", 14f, muted), marginParams(top = 8))
        } else {
            store.bookmarks.take(4).forEach { bookmark ->
                content.addView(savedPageRow(bookmark.title, bookmark.url), marginParams(top = 4))
            }
        }

        content.addView(label("Reading list", 18f, ink), marginParams(top = 26))
        if (store.readingList.isEmpty()) {
            content.addView(label("Save an article from the menu to read it later.", 14f, muted), marginParams(top = 8))
        } else {
            store.readingList.take(4).forEach { item ->
                content.addView(savedPageRow(item.title, item.url, if (item.isRead) "Read" else "Unread"), marginParams(top = 4))
            }
        }

        content.addView(label("Recent", 18f, ink), marginParams(top = 26))
        val recent = store.history.take(5)
        if (recent.isEmpty()) {
            content.addView(label("Your recently visited pages appear here.", 14f, muted), marginParams(top = 8))
        } else {
            recent.forEach { entry ->
                val row = label("${entry.title}\n${BrowserSearch.display(entry.url)}", 14f, ink)
                row.setPadding(dp(12), dp(10), dp(12), dp(10))
                row.setOnClickListener { openUrl(entry.url) }
                content.addView(row, marginParams(top = 4))
            }
        }
        scroll.addView(content)
        scroll.setBackgroundColor(background)
        return scroll
    }

    private fun pageRow(tab: BrowserTab, allowClose: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(8), dp(12))
            minimumHeight = dp(78)
            elevation = dp(2).toFloat()
            background = rounded(surface, 16f, if (store.selectedId == tab.id) accent else 0x18000000)
            setOnClickListener { store.select(tab.id); hideTabs(); showSelectedTab() }
        }
        val textColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = label(tab.title.ifBlank { if (tab.incognito) "Private tab" else "New tab" }, 15f, ink)
        title.maxLines = 1
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        textColumn.addView(title)
        val origin = label(
            if (tab.incognito) "Private tab" else BrowserSearch.display(tab.url).ifBlank { "New tab" },
            13f,
            muted,
        )
        origin.maxLines = 1
        origin.ellipsize = android.text.TextUtils.TruncateAt.END
        textColumn.addView(origin, marginParams(top = 3))
        row.addView(textColumn, LinearLayout.LayoutParams(0, -2, 1f))
        if (tab.pinned) {
            row.addView(label("★", 14f, accent), LinearLayout.LayoutParams(dp(28), dp(42)))
        }
        if (allowClose) {
            row.addView(iconButton("×", "Close tab") {
                disposeWebView(tab.id)
                store.close(tab.id)
                refreshTabOverlay()
                showSelectedTab()
            }, LinearLayout.LayoutParams(dp(42), dp(42)))
        }
        return row
    }

    private fun savedPageRow(title: String, url: String, status: String? = null): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(surface, 14f, 0x18000000)
            setOnClickListener { openUrl(url) }
        }
        val heading = label(title.ifBlank { BrowserSearch.display(url) }, 14f, ink)
        heading.maxLines = 1
        heading.ellipsize = android.text.TextUtils.TruncateAt.END
        row.addView(heading)
        val detail = listOfNotNull(BrowserSearch.display(url).takeIf { it.isNotBlank() }, status).joinToString(" · ")
        row.addView(label(detail, 12f, muted), marginParams(top = 3))
        return row
    }

    private fun disposeWebView(tabId: String) {
        val view = webViews.remove(tabId) ?: return
        if (view === currentWebView) {
            webHost.removeView(view)
            currentWebView = null
        }
        view.stopLoading()
        view.onPause()
        view.removeJavascriptInterface("Cofold")
        view.removeAllViews()
        view.destroy()
    }

    private fun disposeAllWebViews() {
        webViews.keys.toList().forEach(::disposeWebView)
        currentWebView = null
    }

    private fun showSelectedTab() {
        val tab = store.selected ?: return
        loadingProgress.visibility = View.GONE
        homeSurface.visibility = View.GONE

        if (tab.url.startsWith("about:")) {
            currentWebView?.let { webHost.removeView(it) }
            currentWebView = null
            root.removeView(homeSurface)
            homeSurface = buildHomeSurface()
            root.addView(homeSurface, 1, contentAnchoredParams())
            homeSurface.visibility = View.VISIBLE
            renderAddress(tab.url)
        } else {
            CookieManager.getInstance().setAcceptCookie(!tab.incognito)
            val view = webViews[tab.id] ?: createWebView(tab).also { webViews[tab.id] = it }
            if (currentWebView !== view) {
                currentWebView?.let { webHost.removeView(it) }
                currentWebView = view
            }
            if (view.parent !== webHost) {
                (view.parent as? ViewGroup)?.removeView(view)
                webHost.addView(view, FrameLayout.LayoutParams(-1, -1))
            }
            view.visibility = if (tab.incognito && preferences.privateTabsLocked && !privateTabsUnlocked) View.GONE else View.VISIBLE
            if (view.url == null || view.url != tab.url) view.loadUrl(tab.url)
            renderAddress(tab.url)
            if (view.visibility == View.GONE) showPrivateUnlock()
        }
        tabButton.text = store.tabs.size.toString()
        menuButton.text = if (tab.incognito) "◉" else "•••"
        updateNavigationButtons(currentWebView)
        refreshTabOverlay()
    }

    private fun createWebView(tab: BrowserTab): WebView {
        val view = WebView(this)
        view.tag = tab.id
        view.setBackgroundColor(Color.WHITE)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            builtInZoomControls = false
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            val defaultAgent = userAgentString
            mobileUserAgent = if (defaultAgent.contains("Cofold/0.1")) defaultAgent else "$defaultAgent Cofold/0.1"
            userAgentString = if (preferences.desktopSite) desktopUserAgent else mobileUserAgent
        }
        if (tab.incognito) {
            view.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            view.settings.saveFormData = false
        }
        CookieManager.getInstance().setAcceptCookie(!tab.incognito)
        view.addJavascriptInterface(ReaderBridge(view), "Cofold")
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (url.startsWith("http://") || url.startsWith("https://")) return false
                openExternal(url)
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return if (preferences.blockingEnabled && AdBlocker.blocks(request.url.toString())) {
                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                } else null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (store.selectedId == tab.id) renderAddress(url)
                store.update(tab.id, url = url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                val title = view.title.orEmpty()
                store.update(tab.id, url = url, title = title)
                if (!tab.incognito) store.addHistory(url, title)
                if (store.selectedId == tab.id) {
                    renderAddress(url)
                }
                if (readerEnabled) applyReaderMode(view)
                updateNavigationButtons(view)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError,
            ) {
                if (request.isForMainFrame) {
                    Toast.makeText(this@MainActivity, "Could not load this page", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Toast.makeText(this@MainActivity, "Page reloaded after a renderer restart", Toast.LENGTH_SHORT).show()
                webViews.remove(tab.id)
                view.destroy()
                if (store.selectedId == tab.id) showSelectedTab()
                return true
            }

            @SuppressLint("NewApi")
            override fun onSafeBrowsingHit(
                view: WebView,
                request: WebResourceRequest,
                threatType: Int,
                callback: SafeBrowsingResponse,
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) callback.showInterstitial(true)
                else callback.backToSafety(true)
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (store.selectedId != tab.id) return
                loadingProgress.progress = newProgress
                loadingProgress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            override fun onReceivedTitle(view: WebView, title: String) {
                store.update(tab.id, title = title)
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                val childTab = store.open(BrowserSearch.homeUrl, incognito = tab.incognito, background = true, spaceId = tab.spaceId)
                val child = createWebView(childTab)
                webViews[childTab.id] = child
                val transport = resultMsg.obj as WebView.WebViewTransport
                transport.webView = child
                resultMsg.sendToTarget()
                store.select(childTab.id)
                showSelectedTab()
                return true
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: android.webkit.ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean {
                pendingFilePicker?.onReceiveValue(null)
                pendingFilePicker = filePathCallback
                val intent = fileChooserParams.createIntent().addCategory(Intent.CATEGORY_OPENABLE)
                return runCatching {
                    startActivityForResult(intent, filePickerRequestCode)
                    true
                }.getOrElse {
                    pendingFilePicker = null
                    false
                }
            }

            override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                runOnUiThread {
                    val needed = request.resources.mapNotNull {
                        when (it) {
                            android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE -> android.Manifest.permission.CAMERA
                            android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE -> android.Manifest.permission.RECORD_AUDIO
                            else -> null
                        }
                    }.filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
                    if (needed.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                        pendingWebPermission = request
                        requestPermissions(needed.toTypedArray(), webPermissionRequestCode)
                    } else {
                        showWebPermissionDialog(request)
                    }
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: android.webkit.GeolocationPermissions.Callback,
            ) {
                runOnUiThread {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Share your location?")
                        .setMessage(origin)
                        .setNegativeButton("Deny") { _, _ -> callback.invoke(origin, false, false) }
                        .setPositiveButton("Allow") { _, _ -> callback.invoke(origin, true, false) }
                        .setOnCancelListener { callback.invoke(origin, false, false) }
                        .show()
                }
            }
        }
        view.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            val fileName = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType)
                addRequestHeader("User-Agent", userAgent)
                setDescription("Downloading from Cofold")
                setTitle(fileName)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            Toast.makeText(this, "Download started", Toast.LENGTH_SHORT).show()
        })
        return view
    }

    private fun navigateFromAddress() {
        val destination = BrowserSearch.destination(address.text.toString())
        if (destination.startsWith("about:")) {
            store.update(store.selectedId ?: return, url = BrowserSearch.homeUrl)
            showSelectedTab()
        } else {
            openUrl(destination)
        }
        address.clearFocus()
        val manager = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        manager.hideSoftInputFromWindow(address.windowToken, 0)
    }

    private fun goHome() {
        val selected = store.selected ?: return
        store.update(selected.id, url = BrowserSearch.homeUrl, title = if (selected.incognito) "Private tab" else "New tab")
        currentWebView?.let { webHost.removeView(it) }
        currentWebView = null
        showSelectedTab()
    }

    private fun openUrl(url: String) {
        val destination = BrowserSearch.destination(url)
        val selected = store.selected ?: return
        if (destination.startsWith("http://") || destination.startsWith("https://")) {
            store.update(selected.id, url = destination)
            val view = webViews[selected.id] ?: createWebView(selected).also { webViews[selected.id] = it }
            if (currentWebView !== view) {
                currentWebView?.let { webHost.removeView(it) }
                currentWebView = view
            }
            homeSurface.visibility = View.GONE
            if (view.parent !== webHost) {
                (view.parent as? ViewGroup)?.removeView(view)
                webHost.addView(view, FrameLayout.LayoutParams(-1, -1))
            }
            if (view.url != destination) view.loadUrl(destination)
            renderAddress(destination)
        } else {
            openExternal(destination)
        }
    }

    private fun openExternal(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Toast.makeText(this, "No app can open that link", Toast.LENGTH_SHORT).show() }
    }

    private fun openNewTab(incognito: Boolean = false) {
        val tab = store.open(incognito = incognito)
        if (incognito) store.update(tab.id, title = "Private tab")
        showSelectedTab()
        address.requestFocus()
        showKeyboard(address)
        if (incognito) Toast.makeText(this, "Private tab", Toast.LENGTH_SHORT).show()
        tabButton.text = store.tabs.size.toString()
    }

    private fun showTabs() {
        if (tabOverlay != null) return
        val overlay = FrameLayout(this).apply {
            setBackgroundColor((this@MainActivity.background and 0x00FFFFFF) or 0xD9000000.toInt())
            isClickable = true
        }
        tabOverlay = overlay
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        populateTabOverlay(overlay)
    }

    private fun populateTabOverlay(overlay: FrameLayout) {
        overlay.removeAllViews()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(32), dp(20), dp(24))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(label("Tabs", 28f, ink), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(textButton("Done", "Close tabs") { hideTabs() }, LinearLayout.LayoutParams(dp(80), dp(44)))
        content.addView(header)

        val spaces = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        store.spaces.forEach { space -> chips.addView(spaceChip(space)) }
        chips.addView(textButton("+", "Create space") { createSpace(); populateTabOverlay(overlay) }, marginParams(start = 8, width = 52, height = 42))
        spaces.addView(chips)
        content.addView(spaces, marginParams(top = 16, height = 52))

        val searchTabs = EditText(this).apply {
            setSingleLine(true)
            hint = "Search tabs"
            contentDescription = "Search tabs"
            textSize = 15f
            setTextColor(ink)
            setHintTextColor(muted)
            setPadding(dp(16), 0, dp(16), 0)
            background = rounded(surface, 22f, 0x18000000)
        }
        content.addView(searchTabs, marginParams(top = 14, height = 46))

        val selectedSpace = store.selectedSpace
        val tabs = store.tabsInSpace(selectedSpace.id)
            .filterNot { preferences.privateTabsLocked && it.incognito && it.id != store.selectedId }
            .sortedByDescending { it.lastActive }
        val tabsList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipToPadding = false
        }
        if (preferences.privateTabsLocked && store.tabsInSpace(selectedSpace.id).any { it.incognito }) {
            content.addView(label("Private tabs are locked on this device.", 13f, muted), marginParams(top = 12))
        }
        if (tabs.isEmpty()) {
            tabsList.addView(label("No tabs in ${selectedSpace.name}.", 15f, muted), marginParams(top = 24))
        } else {
            tabs.chunked(2).forEach { group ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                }
                group.forEachIndexed { index, tab ->
                    val card = pageRow(tab, allowClose = true)
                    card.tag = "${tab.title} ${tab.url} ${BrowserSearch.display(tab.url)}".lowercase()
                    row.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        marginEnd = if (index == 0 && group.size > 1) dp(8) else 0
                    })
                }
                if (group.size == 1) row.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
                tabsList.addView(row, marginParams(top = 8))
            }
        }
        content.addView(tabsList)
        searchTabs.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {
                filterTabCards(tabsList, text?.toString()?.trim()?.lowercase().orEmpty())
            }
            override fun afterTextChanged(editable: Editable?) = Unit
        })

        val archive = textButton("Archive (${store.archived.size})", "Open archive") { showArchive() }
        content.addView(archive, marginParams(top = 20, height = 48))
        val closeOthers = textButton("Close other tabs", "Close other tabs") { confirmCloseOtherTabs() }
        content.addView(closeOthers, marginParams(top = 4, height = 48))
        val scroll = ScrollView(this).apply { addView(content) }
        overlay.addView(scroll, FrameLayout.LayoutParams(-1, -1))
    }

    private fun refreshTabOverlay() {
        val overlay = tabOverlay as? FrameLayout ?: return
        populateTabOverlay(overlay)
    }

    private fun filterTabCards(view: View, query: String): Boolean {
        val searchable = view.tag?.toString().orEmpty()
        if (searchable.isNotEmpty()) {
            val visible = query.isEmpty() || searchable.contains(query)
            view.visibility = if (visible) View.VISIBLE else View.GONE
            return visible
        }
        if (view is ViewGroup) {
            var anyVisible = false
            for (index in 0 until view.childCount) {
                anyVisible = filterTabCards(view.getChildAt(index), query) || anyVisible
            }
            if (view !== tabOverlay) view.visibility = if (anyVisible || query.isEmpty()) View.VISIBLE else View.GONE
            return anyVisible
        }
        return query.isEmpty()
    }

    private fun hideTabs() {
        tabOverlay?.let { root.removeView(it) }
        tabOverlay = null
    }

    private fun confirmCloseOtherTabs() {
        val count = store.tabs.count { it.id != store.selectedId }
        if (count == 0) {
            Toast.makeText(this, "There are no other tabs", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Close other tabs?")
            .setMessage("$count tabs will close. Regular pages will stay in the archive.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Close") { _, _ ->
                store.tabs.toList().filter { it.id != store.selectedId }.forEach {
                    if (it.incognito) store.close(it.id) else store.archive(it.id)
                    disposeWebView(it.id)
                }
                refreshTabOverlay()
                showSelectedTab()
            }
            .show()
    }

    private fun showArchive() {
        val items = store.archived.toList()
        if (items.isEmpty()) {
            Toast.makeText(this, "Archive is empty", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = items.map { "${it.title}\n${BrowserSearch.display(it.url)}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Archive")
            .setItems(labels) { _, which ->
                store.restore(items[which].id)
                hideTabs()
                showSelectedTab()
            }
            .setNegativeButton("Close", null)
            .setNeutralButton("Clear") { _, _ -> store.clearArchived(); refreshTabOverlay() }
            .show()
    }

    private fun showPrivateUnlock() {
        if (privateUnlockDialog?.isShowing == true) return
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && keyguard?.isKeyguardSecure == true) {
            privateUnlockDialog = AlertDialog.Builder(this)
                .setTitle("Unlock private tabs")
                .setMessage("Use your device screen lock to view private tabs.")
                .setNegativeButton("Go home") { _, _ -> goHome() }
                .setPositiveButton("Unlock") { _, _ ->
                    startActivityForResult(
                        keyguard.createConfirmDeviceCredentialIntent("Unlock private tabs", "Confirm your device lock"),
                        privateUnlockRequestCode,
                    )
                }
                .create()
            privateUnlockDialog?.show()
        } else {
            privateTabsUnlocked = true
            currentWebView?.visibility = View.VISIBLE
            Toast.makeText(this, "Set a device screen lock to protect private tabs", Toast.LENGTH_LONG).show()
        }
    }

    private fun showMenu() {
        val selected = store.selected
        val pageUrl = currentWebView?.url ?: selected?.url.orEmpty()
        val bookmarkLabel = if (store.isBookmarked(pageUrl)) "Remove bookmark" else "Add bookmark"
        val readingLabel = if (store.readingList.any { it.url == pageUrl }) "Remove from reading list" else "Add to reading list"
        val items = arrayOf(
            "New tab",
            "New private tab",
            bookmarkLabel,
            readingLabel,
            if (selected?.pinned == true) "Unpin page" else "Pin page",
            "Reader mode",
            "Share page",
            "History",
            "Bookmarks",
            "Reading list",
            "Spaces",
            "Settings",
        )
        AlertDialog.Builder(this).setItems(items) { _, which ->
            when (which) {
                0 -> openNewTab()
                1 -> openNewTab(incognito = true)
                2 -> toggleBookmark(pageUrl, selected?.title.orEmpty())
                3 -> toggleReadingList(pageUrl, selected?.title.orEmpty())
                4 -> selected?.let { store.togglePinned(it.id); showSelectedTab() }
                5 -> toggleReaderMode()
                6 -> shareCurrentPage()
                7 -> showHistory()
                8 -> showBookmarks()
                9 -> showReadingList()
                10 -> showSpaces()
                11 -> showSettings()
            }
        }.show()
    }

    private fun toggleBookmark(url: String, title: String) {
        if (store.isBookmarked(url)) {
            store.removeBookmark(url)
            Toast.makeText(this, "Removed from bookmarks", Toast.LENGTH_SHORT).show()
        } else if (store.addBookmark(url, title) != null) {
            Toast.makeText(this, "Bookmarked", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Only web pages can be bookmarked", Toast.LENGTH_SHORT).show()
        }
        showSelectedTab()
    }

    private fun toggleReadingList(url: String, title: String) {
        if (store.readingList.any { it.url == url }) {
            store.removeFromReadingList(url)
            Toast.makeText(this, "Removed from reading list", Toast.LENGTH_SHORT).show()
        } else if (store.addToReadingList(url, title) != null) {
            Toast.makeText(this, "Saved for later", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Only web pages can be saved", Toast.LENGTH_SHORT).show()
        }
        showSelectedTab()
    }

    private fun toggleReaderMode() {
        readerEnabled = !readerEnabled
        currentWebView?.let { applyReaderMode(it) }
        Toast.makeText(this, if (readerEnabled) "Reader mode on" else "Reader mode off", Toast.LENGTH_SHORT).show()
    }

    private fun applyReaderMode(view: WebView) {
        val script = if (readerEnabled) {
            "javascript:(function(){document.body.style.maxWidth='760px';document.body.style.margin='0 auto';document.body.style.fontFamily='sans-serif';document.querySelectorAll('img,video,iframe,aside,nav,header,footer').forEach(function(e){e.style.display='none'});})()"
        } else {
            "javascript:(function(){location.reload()})()"
        }
        view.loadUrl(script)
    }

    private fun shareCurrentPage() {
        val tab = store.selected ?: return
        val url = currentWebView?.url ?: tab.url
        if (url.startsWith("about:")) return
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
            putExtra(Intent.EXTRA_TITLE, tab.title)
        }, "Share page"))
    }

    private fun showBookmarks() {
        val items = store.bookmarks.toList()
        if (items.isEmpty()) {
            Toast.makeText(this, "No bookmarks yet", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = items.map { "${it.title}\n${BrowserSearch.display(it.url)}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Bookmarks")
            .setItems(labels) { _, which -> openUrl(items[which].url) }
            .setNegativeButton("Close", null)
            .setNeutralButton("Clear") { _, _ ->
                items.forEach { store.removeBookmark(it.url) }
                showHomeAfterDialog()
            }
            .show()
    }

    private fun showReadingList() {
        val items = store.readingList.toList()
        if (items.isEmpty()) {
            Toast.makeText(this, "Reading list is empty", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = items.map { item ->
            val status = if (item.isRead) "Read" else "Unread"
            "${item.title}\n${BrowserSearch.display(item.url)} · $status"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Reading list")
            .setItems(labels) { _, which ->
                store.markReadingListRead(items[which].url)
                openUrl(items[which].url)
            }
            .setNegativeButton("Close", null)
            .setNeutralButton("Clear") { _, _ ->
                items.forEach { store.removeFromReadingList(it.url) }
                showHomeAfterDialog()
            }
            .show()
    }

    private fun showHistory() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
        }
        val search = EditText(this).apply {
            setSingleLine(true)
            hint = "Search history"
            contentDescription = "Search history"
            setTextColor(ink)
            setHintTextColor(muted)
            background = rounded(surface, 22f, 0x18000000)
            setPadding(dp(16), 0, dp(16), 0)
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val listScroll = ScrollView(this).apply { addView(list) }
        content.addView(search, marginParams(height = 46))
        content.addView(listScroll, marginParams(top = 8, height = 360))
        lateinit var dialog: AlertDialog
        fun refresh() {
            list.removeAllViews()
            val entries = store.searchHistory(search.text.toString()).take(30)
            if (entries.isEmpty()) {
                val message = if (store.history.isEmpty()) "No history yet" else "No matching pages"
                list.addView(label(message, 14f, muted), marginParams(top = 12))
            } else {
                entries.forEach { entry ->
                    val row = savedPageRow(entry.title, entry.url)
                    row.setOnClickListener { dialog.dismiss(); openUrl(entry.url) }
                    list.addView(row, marginParams(top = 4))
                }
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = refresh()
            override fun afterTextChanged(editable: Editable?) = Unit
        })
        dialog = AlertDialog.Builder(this)
            .setTitle("History")
            .setView(content)
            .setNegativeButton("Close", null)
            .setNeutralButton("Clear") { _, _ -> store.clearHistory(); showHomeAfterDialog() }
            .create()
        refresh()
        dialog.show()
    }

    private fun showSpaces() {
        val names = store.spaces.map { space ->
            val count = store.tabsInSpace(space.id).size
            "${space.name}  ·  $count"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Spaces")
            .setSingleChoiceItems(names, store.spaces.indexOf(store.selectedSpace)) { dialog, which ->
                val space = store.spaces[which]
                store.selected?.let { store.moveToSpace(it.id, space.id) }
                dialog.dismiss()
                showSelectedTab()
            }
            .setPositiveButton("New space") { _, _ -> createSpace() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun createSpace() {
        val field = EditText(this).apply {
            hint = "Space name"
            setSingleLine(true)
        }
        AlertDialog.Builder(this).setTitle("New space").setView(field)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ ->
                val space = store.createSpace(field.text.toString())
                store.selected?.let { store.moveToSpace(it.id, space.id) }
                showSelectedTab()
            }.show()
    }

    private fun showSettings() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), dp(4))
        }
        content.addView(settingSwitch("Block common trackers", preferences.blockingEnabled) { enabled ->
            preferences.blockingEnabled = enabled
            Toast.makeText(this, if (enabled) "Tracker blocking on" else "Tracker blocking off", Toast.LENGTH_SHORT).show()
        })
        content.addView(settingSwitch("Request desktop pages", preferences.desktopSite) { enabled ->
            preferences.desktopSite = enabled
            currentWebView?.settings?.userAgentString = if (enabled) desktopUserAgent else mobileUserAgent
            currentWebView?.reload()
        })
        content.addView(settingSwitch("Address bar at bottom", preferences.addressBarAtBottom) { enabled ->
            preferences.addressBarAtBottom = enabled
            applyContentInsets()
            showSelectedTab()
        })
        content.addView(settingSwitch("Compact toolbar", preferences.compactToolbar) { enabled ->
            preferences.compactToolbar = enabled
            applyContentInsets()
            showSelectedTab()
        })
        content.addView(settingSwitch("Lock private tabs", preferences.privateTabsLocked) { enabled ->
            preferences.privateTabsLocked = enabled
            refreshTabOverlay()
        })
        content.addView(settingSwitch("Dark appearance", preferences.darkAppearance) { enabled ->
            preferences.darkAppearance = enabled
            setAppearance(enabled)
            applyAppearanceToViews()
            showSelectedTab()
        })
        content.addView(textButton("Open bookmarks", "Open bookmarks") {
            showBookmarks()
        }, marginParams(top = 8, height = 48))
        content.addView(textButton("Open reading list", "Open reading list") {
            showReadingList()
        }, marginParams(top = 4, height = 48))
        content.addView(textButton("Export browsing data", "Export browsing data") {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, "cofold-data.json")
            }, exportRequestCode)
        }, marginParams(top = 8, height = 48))
        content.addView(textButton("Import browsing data", "Import browsing data") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "application/json"
                addCategory(Intent.CATEGORY_OPENABLE)
            }, importRequestCode)
        }, marginParams(top = 4, height = 48))
        content.addView(textButton("Set as default browser", "Set as default browser") {
            requestDefaultBrowser()
        }, marginParams(top = 4, height = 48))
        content.addView(textButton("Clear browsing data", "Clear browsing data") {
            confirmClearData()
        }, marginParams(top = 4, height = 48))
        AlertDialog.Builder(this).setTitle("Settings").setView(content).setNegativeButton("Done", null).show()
    }

    private fun toggleDarkAppearance() {
        val nextDark = !preferences.darkAppearance
        preferences.darkAppearance = nextDark
        setAppearance(nextDark)
        applyAppearanceToViews()
        showSelectedTab()
    }

    private fun confirmClearData() {
        AlertDialog.Builder(this).setTitle("Clear browsing data")
            .setMessage("This clears history, archived tabs and site cookies. Open tabs stay here.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ ->
                store.clearHistory()
                store.clearArchived()
                CookieManager.getInstance().removeAllCookies(null)
                Toast.makeText(this, "Browsing data cleared", Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun showHomeAfterDialog() {
        if (store.selected?.url?.startsWith("about:") == true) showSelectedTab()
    }

    private fun showOnboarding() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        content.addView(label("Follow links. Keep your place.", 18f, ink))
        content.addView(label("Cofold keeps your tabs grouped into Spaces, remembers where you were and blocks common trackers on the device.", 14f, muted), marginParams(top = 8))
        AlertDialog.Builder(this)
            .setTitle("Welcome to Cofold")
            .setView(content)
            .setNegativeButton("Set as default") { _, _ -> requestDefaultBrowser() }
            .setPositiveButton("Start browsing") { _, _ -> finishOnboarding() }
            .setOnCancelListener { finishOnboarding() }
            .show()
    }

    private fun finishOnboarding() {
        preferences.onboardingShown = true
        pendingLaunchUrl?.let { openUrl(it) }
        pendingLaunchUrl = null
    }

    private fun requestDefaultBrowser() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val roleManager = getSystemService(android.app.role.RoleManager::class.java)
            if (roleManager?.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER) == true &&
                !roleManager.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)
            ) {
                startActivityForResult(roleManager.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER), 2004)
                return
            }
        }
        Toast.makeText(this, "Choose Cofold in Android's default browser settings", Toast.LENGTH_LONG).show()
    }

    private fun showWebPermissionDialog(request: android.webkit.PermissionRequest) {
        val origin = request.origin.toString()
        AlertDialog.Builder(this)
            .setTitle("Allow access?")
            .setMessage("$origin is asking to use your device.")
            .setNegativeButton("Deny") { _, _ -> request.deny() }
            .setPositiveButton("Allow") { _, _ -> request.grant(request.resources) }
            .setOnCancelListener { request.deny() }
            .show()
    }

    private fun settingSwitch(title: String, checked: Boolean, changed: (Boolean) -> Unit): View {
        val row = android.widget.Switch(this).apply {
            text = title
            textSize = 15f
            setTextColor(ink)
            isChecked = checked
            setOnCheckedChangeListener { _, value -> changed(value) }
            setPadding(0, dp(6), 0, dp(6))
        }
        return row
    }

    private fun setAppearance(dark: Boolean) {
        if (dark) {
            background = Color.rgb(29, 27, 36)
            surface = Color.rgb(48, 45, 57)
            ink = Color.rgb(245, 242, 250)
            muted = Color.rgb(185, 179, 198)
        } else {
            background = Color.rgb(247, 245, 242)
            surface = Color.rgb(255, 252, 248)
            ink = Color.rgb(33, 28, 53)
            muted = Color.rgb(119, 111, 131)
        }
        window.statusBarColor = background
        window.navigationBarColor = background
        window.decorView.systemUiVisibility = if (dark) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }

    private fun applyAppearanceToViews() {
        if (!::root.isInitialized) return
        root.setBackgroundColor(background)
        webHost.setBackgroundColor(Color.WHITE)
        topBar.setBackgroundColor(background)
        bottomBar.background = rounded(surface, 26f, 0x22000000)
        address.setTextColor(ink)
        address.setHintTextColor(muted)
        address.background = rounded(surface, 24f, Color.TRANSPARENT)
        clearAddressButton.setTextColor(ink)
        securityButton.setTextColor(ink)
        backButton.setTextColor(ink)
        forwardButton.setTextColor(ink)
        tabButton.setTextColor(ink)
        menuButton.setTextColor(ink)
        homeButton.setTextColor(ink)
        homeSurface.setBackgroundColor(background)
    }

    private fun updateNavigationButtons(view: WebView?) {
        if (!::backButton.isInitialized) return
        backButton.alpha = if (view?.canGoBack() == true) 1f else 0.35f
        forwardButton.alpha = if (view?.canGoForward() == true) 1f else 0.35f
        backButton.isEnabled = view?.canGoBack() == true
        forwardButton.isEnabled = view?.canGoForward() == true
    }

    private fun spaceChip(space: BrowserSpace): View = textButton(space.name, "Switch space") {
        store.selected?.let { store.moveToSpace(it.id, space.id) }
        showSelectedTab()
    }.apply {
        setPadding(dp(16), 0, dp(16), 0)
        background = rounded(if (space.id == store.selectedSpace.id) accent else surface, 22f, 0x22000000)
        setTextColor(if (space.id == store.selectedSpace.id) Color.WHITE else ink)
    }

    private fun handleLaunchIntent(intent: Intent) {
        launchUrl(intent)?.let(::openUrl)
    }

    /** Shows the origin when idle and the complete URL while the field is being edited. */
    private fun renderAddress(url: String) {
        when {
            url.startsWith("https://", ignoreCase = true) -> {
                securityButton.text = "✓"
                securityButton.contentDescription = "Secure connection"
            }
            url.startsWith("http://", ignoreCase = true) -> {
                securityButton.text = "!"
                securityButton.contentDescription = "Insecure connection"
            }
            else -> {
                securityButton.text = "⌕"
                securityButton.contentDescription = "Page security"
            }
        }
        if (address.hasFocus()) {
            setAddressTextIfChanged(url.takeUnless { it.startsWith("about:") }.orEmpty())
        } else {
            setAddressTextIfChanged(BrowserSearch.display(url))
        }
    }

    private fun setAddressTextIfChanged(value: String) {
        if (address.text.toString() != value) address.setText(value)
        if (address.selectionStart != address.length()) address.setSelection(address.length())
    }

    private fun showPageSecurity() {
        val url = currentWebView?.url ?: store.selected?.url.orEmpty()
        if (url.startsWith("https://", ignoreCase = true)) {
            AlertDialog.Builder(this)
                .setTitle("Secure connection")
                .setMessage("This page is using an encrypted HTTPS connection. Tracker blocking is ${if (preferences.blockingEnabled) "on" else "off"}.")
                .setPositiveButton("Done", null)
                .show()
        } else if (url.startsWith("http://", ignoreCase = true)) {
            AlertDialog.Builder(this)
                .setTitle("Connection is not secure")
                .setMessage("This page is using HTTP. Avoid entering passwords or payment details here.")
                .setPositiveButton("Done", null)
                .show()
        } else {
            Toast.makeText(this, "Search and home pages do not load a website", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchUrl(intent: Intent): String? {
        val url = intent.data?.toString() ?: intent.getStringExtra(Intent.EXTRA_TEXT)
        return url?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    private fun iconButton(text: String, description: String, action: () -> Unit): TextView = textButton(text, description, action)

    private fun textButton(text: String, description: String, action: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        contentDescription = description
        gravity = Gravity.CENTER
        textSize = 16f
        setTextColor(ink)
        setOnClickListener { action() }
        isClickable = true
        isFocusable = true
    }

    private fun label(text: String, size: Float, color: Int): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.12f)
    }

    private fun rounded(fill: Int, radius: Float, stroke: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
    }

    private fun anchoredParams(height: Int, gravity: Int): FrameLayout.LayoutParams = FrameLayout.LayoutParams(-1, if (height < 0) -1 else dp(height)).apply {
        this.gravity = gravity
    }

    private fun marginParams(
        top: Int = 0,
        start: Int = 0,
        width: Int = -1,
        height: Int = -2,
    ): LinearLayout.LayoutParams = LinearLayout.LayoutParams(if (width < 0) -1 else dp(width), if (height < 0) -1 else dp(height)).apply {
        topMargin = dp(top)
        marginStart = dp(start)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    private fun showKeyboard(view: View) {
        view.post {
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .showSoftInput(view, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private inner class ReaderBridge(private val view: WebView) {
        @JavascriptInterface
        fun isEnabled(): Boolean = readerEnabled && view == currentWebView
    }
}
