package dk.kildahl.cra.android

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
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
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream

class MainActivity : Activity() {
    private lateinit var store: BrowserStore
    private lateinit var root: FrameLayout
    private lateinit var webHost: FrameLayout
    private lateinit var homeSurface: View
    private lateinit var address: EditText
    private lateinit var tabButton: TextView
    private lateinit var menuButton: TextView
    private var tabOverlay: View? = null
    private var currentWebView: WebView? = null
    private val webViews = mutableMapOf<String, WebView>()
    private var readerEnabled = false

    private val background = Color.rgb(247, 245, 242)
    private val surface = Color.rgb(255, 252, 248)
    private val ink = Color.rgb(33, 28, 53)
    private val muted = Color.rgb(119, 111, 131)
    private val accent = Color.rgb(81, 68, 164)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = background
        window.navigationBarColor = background
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        store = BrowserStore(this)
        buildInterface()
        handleLaunchIntent(intent)
        showSelectedTab()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) handleLaunchIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        currentWebView?.let { view ->
            store.update(view.tag as? String ?: return, view.url, view.title)
        }
    }

    override fun onDestroy() {
        webViews.values.toList().forEach { it.destroy() }
        webViews.clear()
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

        root.addView(buildTopBar(), anchoredParams(height = 56, gravity = Gravity.TOP))
        root.addView(buildBottomBar(), anchoredParams(height = 64, gravity = Gravity.BOTTOM))
        applyContentInsets()
    }

    private fun applyContentInsets() {
        val top = dp(56)
        val bottom = dp(68)
        (webHost.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = top
            bottomMargin = bottom
        }.also { webHost.layoutParams = it }
        (homeSurface.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = top
            bottomMargin = bottom
        }.also { homeSurface.layoutParams = it }
    }

    private fun buildTopBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(this@MainActivity.background)
        }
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
                if (focused && text.isNotEmpty()) selectAll()
            }
        }
        bar.addView(address, LinearLayout.LayoutParams(0, -1, 1f))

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
        menuButton = textButton("•••", "Menu") { showMenu() }
        val plus = textButton("+", "New tab") { openNewTab() }
        bar.addView(tabButton, LinearLayout.LayoutParams(dp(64), -1))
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
        return scroll
    }

    private fun pageRow(tab: BrowserTab, allowClose: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(8), dp(10))
            background = rounded(surface, 14f, 0x18000000)
            setOnClickListener { store.select(tab.id); hideTabs(); showSelectedTab() }
        }
        val text = label("${tab.title}\n${BrowserSearch.display(tab.url)}", 14f, ink)
        row.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        if (allowClose) {
            row.addView(iconButton("×", "Close tab") {
                store.close(tab.id)
                refreshTabOverlay()
                showSelectedTab()
            }, LinearLayout.LayoutParams(dp(42), dp(42)))
        }
        return row
    }

    private fun showSelectedTab() {
        val tab = store.selected ?: return
        currentWebView?.let { webHost.removeView(it) }
        currentWebView = null
        homeSurface.visibility = View.GONE

        if (tab.url.startsWith("about:")) {
            root.removeView(homeSurface)
            homeSurface = buildHomeSurface()
            root.addView(homeSurface, 1, anchoredParams(height = -1, gravity = Gravity.TOP).apply {
                topMargin = dp(56)
                bottomMargin = dp(68)
            })
            homeSurface.visibility = View.VISIBLE
            address.setText("")
        } else {
            val view = webViews[tab.id] ?: createWebView(tab).also { webViews[tab.id] = it }
            currentWebView = view
            webHost.addView(view, FrameLayout.LayoutParams(-1, -1))
            if (view.url == null || view.url != tab.url) view.loadUrl(tab.url)
            address.setText(tab.url)
            address.setSelection(address.length())
        }
        tabButton.text = store.tabs.size.toString()
        menuButton.text = if (tab.incognito) "◉" else "•••"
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
            userAgentString = "$userAgentString Cofold/0.1"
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
                return if (AdBlocker.blocks(request.url.toString())) {
                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                } else null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (store.selectedId == tab.id) address.setText(url)
                store.update(tab.id, url = url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                val title = view.title.orEmpty()
                store.update(tab.id, url = url, title = title)
                if (!tab.incognito) store.addHistory(url, title)
                if (store.selectedId == tab.id) {
                    address.setText(url)
                    address.setSelection(address.length())
                }
                if (readerEnabled) applyReaderMode(view)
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
        }
        view.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType)
                addRequestHeader("User-Agent", userAgent)
                setDescription("Downloading from Cofold")
                setTitle(android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType))
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, title.toString())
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

    private fun openUrl(url: String) {
        val destination = BrowserSearch.destination(url)
        val selected = store.selected ?: return
        if (destination.startsWith("http://") || destination.startsWith("https://")) {
            store.update(selected.id, url = destination)
            val view = webViews[selected.id] ?: createWebView(selected).also { webViews[selected.id] = it }
            currentWebView?.let { webHost.removeView(it) }
            currentWebView = view
            homeSurface.visibility = View.GONE
            webHost.addView(view, FrameLayout.LayoutParams(-1, -1))
            view.loadUrl(destination)
            address.setText(destination)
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
        showSelectedTab()
        address.requestFocus()
        showKeyboard(address)
        if (incognito) Toast.makeText(this, "Private tab", Toast.LENGTH_SHORT).show()
        tabButton.text = store.tabs.size.toString()
    }

    private fun showTabs() {
        if (tabOverlay != null) return
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(0xCCF7F5F2.toInt())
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

        val selectedSpace = store.selectedSpace
        val tabs = store.tabsInSpace(selectedSpace.id).sortedByDescending { it.lastActive }
        if (tabs.isEmpty()) content.addView(label("No tabs in ${selectedSpace.name}.", 15f, muted), marginParams(top = 24))
        tabs.forEach { content.addView(pageRow(it, allowClose = true), marginParams(top = 8)) }

        val archive = textButton("Archive (${store.archived.size})", "Open archive") { showArchive() }
        content.addView(archive, marginParams(top = 20, height = 48))
        val scroll = ScrollView(this).apply { addView(content) }
        overlay.addView(scroll, FrameLayout.LayoutParams(-1, -1))
    }

    private fun refreshTabOverlay() {
        val overlay = tabOverlay as? FrameLayout ?: return
        populateTabOverlay(overlay)
    }

    private fun hideTabs() {
        tabOverlay?.let { root.removeView(it) }
        tabOverlay = null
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

    private fun showMenu() {
        val items = arrayOf(
            "New tab",
            "New private tab",
            if (store.selected?.pinned == true) "Unpin page" else "Pin page",
            "Reader mode",
            "Share page",
            "History",
            "Spaces",
            "Settings",
        )
        AlertDialog.Builder(this).setItems(items) { _, which ->
            when (which) {
                0 -> openNewTab()
                1 -> openNewTab(incognito = true)
                2 -> store.selected?.let { store.togglePinned(it.id); showSelectedTab() }
                3 -> toggleReaderMode()
                4 -> shareCurrentPage()
                5 -> showHistory()
                6 -> showSpaces()
                7 -> showSettings()
            }
        }.show()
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

    private fun showHistory() {
        val entries = store.history.toList()
        if (entries.isEmpty()) {
            Toast.makeText(this, "History is empty", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = entries.map { "${it.title}\n${BrowserSearch.display(it.url)}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("History")
            .setItems(labels) { _, which -> openUrl(entries[which].url) }
            .setNegativeButton("Close", null)
            .setNeutralButton("Clear") { _, _ -> store.clearHistory(); showHomeAfterDialog() }
            .show()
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
        val values = arrayOf(
            "Block common trackers",
            "Use dark appearance",
            "Clear browsing data",
        )
        AlertDialog.Builder(this).setTitle("Settings").setItems(values) { _, which ->
            when (which) {
                0 -> Toast.makeText(this, "Local tracker blocking is on", Toast.LENGTH_SHORT).show()
                1 -> toggleDarkAppearance()
                2 -> confirmClearData()
            }
        }.show()
    }

    private fun toggleDarkAppearance() {
        val dark = window.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR == 0
        val nextDark = !dark
        val color = if (nextDark) Color.rgb(29, 27, 36) else background
        window.statusBarColor = color
        window.navigationBarColor = color
        window.decorView.systemUiVisibility = if (nextDark) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        Toast.makeText(this, if (nextDark) "Dark appearance on" else "Light appearance on", Toast.LENGTH_SHORT).show()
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

    private fun spaceChip(space: BrowserSpace): View = textButton(space.name, "Switch space") {
        store.selected?.let { store.moveToSpace(it.id, space.id) }
        showSelectedTab()
    }.apply {
        setPadding(dp(16), 0, dp(16), 0)
        background = rounded(if (space.id == store.selectedSpace.id) accent else surface, 22f, 0x22000000)
        setTextColor(if (space.id == store.selectedSpace.id) Color.WHITE else ink)
    }

    private fun handleLaunchIntent(intent: Intent) {
        val url = intent.data?.toString() ?: intent.getStringExtra(Intent.EXTRA_TEXT)
        if (!url.isNullOrBlank() && (url.startsWith("http://") || url.startsWith("https://"))) {
            openUrl(url)
        }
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
