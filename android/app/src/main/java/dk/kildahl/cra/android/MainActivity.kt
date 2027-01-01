package dk.kildahl.cra.android

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import java.io.ByteArrayInputStream

class MainActivity : Activity() {
    private companion object {
        const val filePickerRequestCode = 2001
        const val importRequestCode = 2002
        const val exportRequestCode = 2003
        const val webPermissionRequestCode = 2005
        const val privateUnlockRequestCode = 2006
        const val disableLockRequestCode = 2007
        const val locationRequestCode = 2008
        const val photoRequestCode = 2009
        const val photoPermissionCode = 2010
    }

    internal lateinit var store: BrowserStore
        private set
    internal lateinit var preferences: AppPreferences
        private set
    internal lateinit var ui: BrowserUi
        private set
    internal var currentWebView: WebView? = null
        private set
    internal val onHome get() = currentWebView == null
    internal val currentSpace get() = store.selectedSpace
    internal val isPrivate get() = store.selected?.incognito == true
    internal val activeTabs get() = store.pages(currentSpace.id, isPrivate)
    internal val activeTabCount get() = store.pageCount(currentSpace.id, isPrivate)
    internal val readerEnabled get() = currentWebView?.let(reader::isEnabled) == true

    internal var statusInset = 0
        private set
    private lateinit var root: FrameLayout
    private lateinit var stack: LinearLayout
    private lateinit var webHost: FrameLayout
    private data class PageLayout(val ui: BrowserUi, val bottom: Boolean, val compact: Boolean)
    private var pageLayout: PageLayout? = null
    private lateinit var toolbar: BrowserChrome
    private lateinit var loadingProgress: ProgressBar
    private var overview: TabOverview? = null
    private var notice: View? = null
    private val expireNotice = Runnable { dismissNotice() }
    private var pendingClose: String? = null
    private val webViews = mutableMapOf<String, WebView>()
    private val reader = BrowserReader()
    private class Preview(val bitmap: Bitmap, var displayed: Boolean = false)
    private val previews = LruCache<String, Preview>(12)
    private var previewBuffer: Bitmap? = null
    private var privateTabsUnlocked = true
    private var privateUnlockDialog: AlertDialog? = null
    private var pendingFilePicker: android.webkit.ValueCallback<Array<Uri>>? = null
    private var pendingWebPermission: android.webkit.PermissionRequest? = null
    private var photoTab: String? = null
    private var afterUnlock: (() -> Unit)? = null
    private var pendingLocation: ((Boolean) -> Unit)? = null
    private var mobileUserAgent = ""
    private val desktopUserAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131 Safari/537.36"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = BrowserStore(this)
        preferences = AppPreferences(this)
        photoTab = savedInstanceState?.getString("photoTab")
        ui = BrowserUi(this, preferences.darkAppearance)
        root = FrameLayout(this)
        stack = ui.column()
        webHost = FrameLayout(this)
        loadingProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            contentDescription = getString(R.string.page_loading)
        }
        root.addView(stack, -1, -1)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { view, insets ->
                val edges = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                view.setPadding(edges.left, 0, edges.right, edges.bottom)
                if (statusInset != edges.top) {
                    statusInset = edges.top
                    refreshSurfaces()
                }
                WindowInsets.CONSUMED
            }
        }
        setContentView(root)
        val incoming = if (savedInstanceState == null) launchUrl(intent) else null
        when {
            incoming != null -> navigate(incoming, true)
            savedInstanceState?.getBoolean("home") == true -> goHome()
            else -> showSelectedTab()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("home", onHome || isPrivate)
        if (!isPrivate) outState.putString("photoTab", photoTab)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.let(::launchUrl)?.let { url ->
            photoTab = null
            afterUnlock = null
            ui.activeSheet?.dismiss()
            dismissNotice()
            privateUnlockDialog?.dismiss()
            if (isPrivate) store.switchPrivacy()
            navigate(url, true)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        pageLayout = null
        refreshSurfaces()
    }

    internal fun takePhoto() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            photoTab = store.selectedId
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), photoPermissionCode)
        } else pickPhoto(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE))
    }

    internal fun pickPhoto(intent: Intent) {
        photoTab = store.selectedId
        runCatching { startActivityForResult(intent, photoRequestCode) }.onFailure {
            photoTab = null
            showIdentify(R.string.identify_unavailable)
        }
    }

    private fun resumePhoto(action: () -> Unit) {
        val tab = photoTab ?: return
        photoTab = null
        if (tab != store.selectedId) return
        if (locked()) afterUnlock = action else action()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == photoRequestCode) {
            resumePhoto {
                if (resultCode == RESULT_OK) {
                    val uri = data?.data
                    @Suppress("DEPRECATION")
                    val photo = if (Build.VERSION.SDK_INT >= 33) data?.getParcelableExtra("data", Bitmap::class.java)
                        else data?.getParcelableExtra<Bitmap>("data")
                    identify {
                        photo ?: ObjectClassifier.readPhoto(applicationContext, requireNotNull(uri))
                    }
                }
            }
        } else if (requestCode == filePickerRequestCode) {
            val result = if (resultCode == RESULT_OK && data?.data != null) arrayOf(data.data!!) else null
            pendingFilePicker?.onReceiveValue(result)
            pendingFilePicker = null
        } else if (requestCode == importRequestCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()?.let { contents ->
                val imported = store.importData(contents)
                if (imported) {
                    dismissNotice()
                    disposeAllWebViews()
                }
                Toast.makeText(this, if (imported) getString(R.string.imported) else getString(R.string.import_failed), Toast.LENGTH_SHORT).show()
                if (imported) showSelectedTab()
            }
        } else if (requestCode == exportRequestCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runCatching {
                contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(store.exportData()) }
            }.onSuccess {
                Toast.makeText(this, getString(R.string.exported), Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this, getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
            }
        } else if (requestCode == disableLockRequestCode) {
            if (resultCode == RESULT_OK) {
                preferences.privateTabsLocked = false
                privateTabsUnlocked = true
                refreshSurfaces()
            }
        } else if (requestCode == privateUnlockRequestCode) {
            privateUnlockDialog?.dismiss()
            privateUnlockDialog = null
            if (resultCode == RESULT_OK) {
                privateTabsUnlocked = true
                refreshSurfaces()
                val action = afterUnlock
                afterUnlock = null
                action?.invoke()
            } else if (isPrivate) switchPrivacy()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == photoPermissionCode) {
            resumePhoto {
                if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) takePhoto()
                else showIdentify(R.string.identify_permission)
            }
        } else if (requestCode == locationRequestCode) {
            val finish = pendingLocation
            pendingLocation = null
            // Android can grant approximate location while denying precise location.
            finish?.invoke(grantResults.any { it == android.content.pm.PackageManager.PERMISSION_GRANTED })
        } else if (requestCode == webPermissionRequestCode) {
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
        if (preferences.privateTabsLocked) {
            privateTabsUnlocked = false
            if (isPrivate) {
                ui.activeSheet?.dismiss()
                dismissNotice()
                stack.visibility = View.INVISIBLE
                overview?.visibility = View.INVISIBLE
            }
        }
        super.onPause()
        currentWebView?.let { view ->
            (view.tag as? String)?.let { store.update(it, view.url, view.title) }
        }
        store.flushSaves()
    }

    override fun onResume() {
        super.onResume()
        if (locked()) showPrivateUnlock()
    }

    override fun onDestroy() {
        dismissNotice()
        ui.activeSheet?.dismiss()
        privateUnlockDialog?.dismiss()
        disposeAllWebViews()
        store.close()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() = back()

    @Suppress("DEPRECATION")
    internal fun back() {
        val page = currentWebView
        when {
            overview != null -> if (overview?.consumeBack() != true) hideTabs()
            readerEnabled -> toggleReaderMode()
            page?.canGoBack() == true -> page.goBack()
            page != null -> goHome()
            isPrivate -> switchPrivacy()
            else -> super.onBackPressed()
        }
    }

    private fun locked() = isPrivate && preferences.privateTabsLocked && !privateTabsUnlocked

    @Suppress("DEPRECATION")
    private fun appearance() {
        val dark = isPrivate || preferences.darkAppearance
        if (ui.dark != dark) ui = BrowserUi(this, dark)
        val color = if (overview != null) ui.rail else ui.surface
        root.setBackgroundColor(color)
        if (isPrivate && preferences.privateTabsLocked) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 30) {
            val flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (dark) 0 else flags, flags)
        } else {
            window.statusBarColor = color
            window.navigationBarColor = color
            window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    internal fun refreshSurfaces() {
        appearance()
        stack.setPadding(0, if (onHome) 0 else statusInset, 0, 0)
        val bottom = onHome || preferences.addressBarAtBottom
        val layout = if (onHome || readerEnabled) null else PageLayout(ui, bottom, preferences.compactToolbar)
        if (layout != null && layout == pageLayout) {
            toolbar.update(currentWebView?.url ?: store.selected?.url.orEmpty())
        } else {
            pageLayout = layout
            stack.removeAllViews()
            toolbar = BrowserChrome(this)
            if (!bottom) stack.addView(toolbar)
            if (readerEnabled) {
                currentWebView?.let { reader.updateTheme(it, ui.dark) }
                stack.addView(reader.controls(this), ui.lp(-1, 52))
            }
            stack.addView(if (onHome) buildHomeSurface() else webHost, ui.lp(-1, 0, 1f))
            if (bottom) stack.addView(toolbar)
            if (!onHome) {
                loadingProgress.layoutParams = FrameLayout.LayoutParams(-1, ui.dp(2),
                    if (bottom) Gravity.BOTTOM else Gravity.TOP)
                toolbar.setLoading(loadingProgress.visibility == View.VISIBLE)
            }
        }
        val visibility = if (locked()) View.INVISIBLE else View.VISIBLE
        stack.visibility = visibility
        overview?.setPadding(0, statusInset, 0, 0)
        overview?.visibility = visibility
        overview?.refresh()
        if (locked()) showPrivateUnlock()
    }

    internal fun preview(tab: BrowserTab): Bitmap? {
        if (tab.incognito) return null
        val preview = previews.get(tab.id) ?: return null
        preview.displayed = true
        return preview.bitmap
    }

    private fun capturePreview() {
        val view = currentWebView ?: return
        val id = view.tag as String
        if (store.tabs.none { it.id == id && !it.incognito } || view.width == 0 || view.height == 0 ||
            view.contentHeight == 0 || view.progress < 10) return
        val width = 360
        val height = (view.height * width / view.width).coerceIn(1, 500)
        val bitmap = previewBuffer?.takeIf { it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        previewBuffer = null
        val canvas = Canvas(bitmap)
        val scale = width.toFloat() / view.width
        canvas.scale(scale, scale)
        canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
        view.draw(canvas)
        val first = bitmap.getPixel(0, 0)
        // The first frame can still be a solid background when switching tabs during a load.
        if ((0 until height step 16).any { y -> (0 until width step 16).any { x -> bitmap.getPixel(x, y) != first } }) {
            // During repeated swipes the previous snapshot may never have reached a view.
            // Never redraw into a bitmap that an ImageView or the renderer could still reference.
            val previous = previews.put(id, Preview(bitmap))
            if (previous != null && !previous.displayed) {
                previous.bitmap.eraseColor(Color.BLACK)
                previewBuffer = previous.bitmap
            }
        }
    }

    private fun disposeWebView(tabId: String) {
        previews.remove(tabId)
        previewBuffer = null
        val view = webViews.remove(tabId) ?: return
        if (view === currentWebView) {
            webHost.removeView(view)
            currentWebView = null
        }
        reader.forget(view)
        view.stopLoading()
        view.onPause()
        view.removeAllViews()
        view.destroy()
    }

    private fun disposeAllWebViews() {
        webViews.keys.toList().forEach(::disposeWebView)
        previews.evictAll()
    }

    internal fun goHome() {
        capturePreview()
        currentWebView?.let {
            webHost.removeView(it)
            it.onPause()
        }
        currentWebView = null
        loadingProgress.visibility = View.GONE
        refreshSurfaces()
    }

    private fun showSelectedTab() {
        val tab = store.selected ?: return
        if (tab.url.startsWith("about:") || locked()) return goHome()
        val view = webViews.getOrPut(tab.id) { createWebView(tab) }
        if (currentWebView !== view) {
            capturePreview()
            currentWebView?.onPause()
            // A reused toolbar must not carry the old page's pressed state into the new tab.
            if (pageLayout != null) toolbar.jumpDrawablesToCurrentState()
            webHost.removeAllViews()
            currentWebView = view
            webHost.addView(view, -1, -1)
            webHost.addView(loadingProgress)
            view.onResume()
        }
        CookieManager.getInstance().setAcceptCookie(!tab.incognito)
        refreshSurfaces()
        updateProgress(view.progress)
        if (view.url != tab.url) view.loadUrl(tab.url)
        toolbar.update(tab.url)
    }

    private fun updateProgress(progress: Int) {
        val loading = progress in 1..99
        loadingProgress.progress = progress
        loadingProgress.visibility = if (loading) View.VISIBLE else View.GONE
        toolbar.setLoading(loading)
    }

    internal fun stopLoading() {
        val page = currentWebView ?: return
        page.stopLoading()
        updateProgress(100)
        // Before commit, WebView can still be displaying the previous document.
        val visible = page.url?.takeUnless { it.startsWith("about:") } ?: return
        if (visible != store.selected?.url) {
            store.update(page.tag as String, visible, page.title ?: BrowserSearch.display(visible))
            toolbar.update(visible)
        }
    }

    internal fun navigate(input: String, newTab: Boolean) {
        dismissNotice()
        val url = BrowserSearch.destination(input, preferences.searchEngine)
        if (url.startsWith("about:")) return goHome()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return openExternal(url)
        val selected = store.selected ?: return
        hideTabs()
        if ((newTab || onHome) && !selected.url.startsWith("about:")) {
            store.open(url, incognito = isPrivate)
        } else {
            store.update(selected.id, url = url, title = BrowserSearch.display(url))
        }
        showSelectedTab()
    }

    internal fun openSaved(url: String) {
        val match = activeTabs.firstOrNull { it.url == url } ?: store.tabs.firstOrNull { it.incognito == isPrivate && it.url == url }
        if (match != null) selectTab(match) else navigate(url, true)
    }

    internal fun selectTab(tab: BrowserTab) {
        dismissNotice()
        if (store.select(tab.id) == null) return
        hideTabs()
        showSelectedTab()
    }

    internal fun showTabs() {
        if (overview != null || locked()) return
        capturePreview()
        stack.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken, 0)
        overview = TabOverview(this).also {
            it.setPadding(0, statusInset, 0, 0)
            root.addView(it, -1, -1)
            it.translationY = ui.dp(if (onHome || preferences.addressBarAtBottom) 18 else -18).toFloat()
            it.animate().translationY(0f).setDuration(180).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
        appearance()
    }

    internal fun hideTabs() {
        val overlay = overview ?: return
        overlay.consumeBack(resetCards = false)
        root.removeView(overlay)
        overview = null
        stack.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        appearance()
    }

    internal fun switchSpace(space: BrowserSpace) {
        if (!isPrivate && currentSpace.id == space.id) return
        dismissNotice()
        store.enterSpace(space.id, false)
        goHome()
    }

    internal fun switchPrivacy() {
        afterUnlock = null
        dismissNotice()
        store.switchPrivacy()
        goHome()
    }

    internal fun newPrivateTab() {
        if (!isPrivate) switchPrivacy()
        if (!locked()) showSearch(true)
    }

    internal fun spaceLabel(space: BrowserSpace) =
        if (space.id == BrowserSpace.defaultId && space.name == "Today") getString(R.string.today) else space.name

    internal fun moveTab(tab: BrowserTab, to: BrowserSpace) {
        val from = tab.spaceId
        if (from == to.id || tab.incognito) return
        val inOverview = overview != null
        store.moveToSpace(tab.id, to.id)
        if (inOverview && store.selectedId == tab.id) {
            store.enterSpace(from, false)
            goHome()
        } else refreshSurfaces()
        showNotice(getString(R.string.moved_to, spaceLabel(to))) {
            store.moveToSpace(tab.id, from)
            if (inOverview) store.enterSpace(from, false)
            refreshSurfaces()
        }
    }

    internal fun togglePin(tab: BrowserTab) {
        if (tab.incognito) return
        store.togglePinned(tab.id)
        refreshSurfaces()
        showNotice(getString(if (tab.pinned) R.string.home_pinned else R.string.unpin_page))
    }

    internal fun closeTab(tab: BrowserTab) {
        val selected = store.selectedId == tab.id
        val space = currentSpace.id
        val privateMode = isPrivate
        dismissNotice()
        val wasHome = onHome
        val previous = store.selectedId ?: return
        if (privateMode) {
            store.close(tab.id)
            disposeWebView(tab.id)
        } else {
            store.archive(tab.id)
            // Only keep finished pages for Undo. A closing tab must not complete a pending navigation.
            if (webViews[tab.id]?.progress == 100) pendingClose = tab.id else disposeWebView(tab.id)
        }
        if (selected) {
            store.enterSpace(space, privateMode)
            if (wasHome) goHome() else showSelectedTab()
        } else refreshSurfaces()
        if (privateMode) showNotice(getString(R.string.private_closed))
        else showNotice(getString(R.string.tab_closed)) {
            if (store.archived.none { it.id == tab.id }) return@showNotice
            store.restore(tab.id)
            if (!selected) store.select(previous)
            if (wasHome) goHome() else showSelectedTab()
        }
    }

    internal fun restoreTab(tab: BrowserTab) {
        store.restore(tab.id)?.let(::selectTab)
    }

    internal fun confirmCloseOtherTabs() {
        val others = activeTabs.filter { it.id != store.selectedId }
        if (others.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(R.string.close_others)
            .setMessage(if (isPrivate) R.string.close_rest_private else R.string.close_rest)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.close) { _, _ ->
                store.closeOthers(others)
                others.forEach { disposeWebView(it.id) }
                refreshSurfaces()
            }.show()
    }

    private fun dismissNotice() {
        pendingClose?.let { id ->
            if (store.tabs.none { it.id == id }) disposeWebView(id)
        }
        pendingClose = null
        notice?.let {
            it.removeCallbacks(expireNotice)
            root.removeView(it)
        }
        notice = null
    }

    internal fun showNotice(message: String, undo: (() -> Unit)? = null) = with(ui) {
        if (notice != null) dismissNotice()
        val bar = row().apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(dp(17), dp(3), dp(8), dp(3))
            minimumHeight = dp(53)
            background = rounded(0xff292737.toInt(), 17)
            elevation = dp(7).toFloat()
            addView(text(message, 14, Color.WHITE), lp(0, -2, 1f))
            if (undo != null) addView(button(getString(R.string.undo)) {
                undo()
                dismissNotice()
            }.apply { setTextColor(0xffd0c2ff.toInt()) }, lp(-2, 48))
        }
        val width = if (resources.configuration.screenWidthDp > 560) dp(520) else -1
        val params = FrameLayout.LayoutParams(width, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        params.setMargins(dp(16), 0, dp(16), dp(78))
        root.addView(bar, params)
        notice = bar
        bar.translationY = dp(12).toFloat()
        bar.animate().translationY(0f).setDuration(150).start()
        var timeout = if (undo == null) 2200 else 7000
        if (Build.VERSION.SDK_INT >= 29) {
            val controls = if (undo == null) 0 else AccessibilityManager.FLAG_CONTENT_CONTROLS
            timeout = getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(
                timeout, AccessibilityManager.FLAG_CONTENT_TEXT or controls)
        }
        bar.postDelayed(expireNotice, timeout.toLong())
        Unit
    }

    internal fun toggleReaderMode() {
        val view = currentWebView ?: return
        reader.toggle(view, ui.dark)
        refreshSurfaces()
    }

    internal fun toggleBookmark(url: String) {
        val tab = store.selected ?: return
        if (isPrivate) return
        if (store.removeBookmark(url)) showNotice(getString(R.string.bookmark_removed))
        else if (store.addBookmark(url, tab.title) != null) showNotice(getString(R.string.bookmarked))
    }

    internal fun toggleReadingList(url: String) {
        val tab = store.selected ?: return
        if (isPrivate) return
        if (store.removeFromReadingList(url)) showNotice(getString(R.string.read_later_removed))
        else if (store.addToReadingList(url, tab.title) != null) showNotice(getString(R.string.read_later_saved))
    }

    internal fun copyLink() {
        val url = currentWebView?.url ?: return
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), url))
        if (Build.VERSION.SDK_INT < 33) showNotice(getString(R.string.copied))
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(tab: BrowserTab): WebView {
        val view = WebView(this)
        view.tag = tab.id
        enableImageLookup(view)
        fun isOpen() = webViews[tab.id] === view && tab.id != pendingClose
        view.setBackgroundColor(Color.WHITE)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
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
            view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!isOpen()) return true
                val url = request.url
                when (webLinkAction(url.scheme, request.isForMainFrame, request.hasGesture(), view === currentWebView)) {
                    LinkAction.Load -> return false
                    LinkAction.Ignore -> return true
                    LinkAction.OpenExternal -> openExternal(url.toString(), view)
                }
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return if (preferences.blockingEnabled && AdBlocker.blocks(request.url.toString())) {
                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                } else null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (!isOpen()) return
                val wasReading = reader.isEnabled(view)
                reader.onPageStarted(view)
                previews.remove(tab.id)
                store.update(tab.id, url = url)
                if (view === currentWebView) {
                    if (wasReading) refreshSurfaces()
                    toolbar.update(url)
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (!isOpen() || url.startsWith("about:")) return
                store.update(tab.id, url = url)
                if (view === currentWebView) toolbar.update(url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!isOpen() || url != view.url) return
                val title = view.title.orEmpty()
                store.update(tab.id, url = url, title = title)
                if (!tab.incognito) store.addHistory(url, title)
                if (view === currentWebView) toolbar.update(url)
                else if (onHome) refreshSurfaces()
                else overview?.refresh()
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError,
            ) {
                if (request.isForMainFrame && isOpen() && view === currentWebView) {
                    Toast.makeText(this@MainActivity, getString(R.string.load_failed), Toast.LENGTH_SHORT).show()
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (webViews[tab.id] !== view) return true
                val visible = view === currentWebView
                webViews.remove(tab.id)
                reader.forget(view)
                previews.remove(tab.id)
                if (visible) {
                    webHost.removeView(view)
                    currentWebView = null
                }
                view.destroy()
                if (visible) {
                    Toast.makeText(this@MainActivity, R.string.renderer_gone, Toast.LENGTH_SHORT).show()
                    showSelectedTab()
                }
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
                if (view !== currentWebView) return
                updateProgress(newProgress)
            }

            override fun onReceivedTitle(view: WebView, title: String) {
                if (webViews[tab.id] === view) store.update(tab.id, title = title)
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: android.webkit.ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean {
                if (!isOpen() || webView !== currentWebView) return false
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
                    if (!isOpen() || view !== currentWebView) return@runOnUiThread request.deny()
                    val needed = request.resources.mapNotNull {
                        when (it) {
                            android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE -> android.Manifest.permission.CAMERA
                            android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE -> android.Manifest.permission.RECORD_AUDIO
                            else -> null
                        }
                    }.filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
                    if (needed.isNotEmpty()) {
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
                    if (!isOpen() || view !== currentWebView || pendingLocation != null) {
                        return@runOnUiThread callback.invoke(origin, false, false)
                    }
                    val page = view.url
                    fun active() = isOpen() && view === currentWebView && view.url == page
                    fun finish(allowed: Boolean) {
                        if (isOpen()) callback.invoke(origin, allowed && active(), false)
                    }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(getString(R.string.ask_location))
                        .setMessage(origin)
                        .setNegativeButton(getString(R.string.deny)) { _, _ -> finish(false) }
                        .setPositiveButton(getString(R.string.allow)) { _, _ ->
                            val coarse = android.Manifest.permission.ACCESS_COARSE_LOCATION
                            when {
                                !active() || pendingLocation != null -> finish(false)
                                checkSelfPermission(coarse) == android.content.pm.PackageManager.PERMISSION_GRANTED -> finish(true)
                                else -> {
                                    pendingLocation = ::finish
                                    requestPermissions(arrayOf(coarse, android.Manifest.permission.ACCESS_FINE_LOCATION), locationRequestCode)
                                }
                            }
                        }
                        .setOnCancelListener { finish(false) }
                        .show()
                }
            }
        }
        view.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (!isOpen()) return@DownloadListener
            if (!android.webkit.URLUtil.isNetworkUrl(url)) {
                showNotice(getString(R.string.unsupported_download))
                return@DownloadListener
            }
            val fileName = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType)
                addRequestHeader("User-Agent", userAgent)
                setDescription(getString(R.string.downloading))
                setTitle(fileName)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            Toast.makeText(this, getString(R.string.download_started), Toast.LENGTH_SHORT).show()
        })
        return view
    }

    private fun openExternal(url: String, view: WebView? = null) {
        val target = runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull()
        val data = target?.data?.normalizeScheme()
        // Never forward actions, components, flags or extras supplied by a web page.
        if (data != null && appTargetAllowed(data.scheme)) {
            val intent = Intent(Intent.ACTION_VIEW, data).addCategory(Intent.CATEGORY_BROWSABLE)
                .setPackage(target.`package`)
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
        val fallback = webFallback(target?.getStringExtra("browser_fallback_url"))
        if (fallback != null && view != null) view.loadUrl(fallback)
        else Toast.makeText(this, R.string.open_failed, Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    internal fun changePrivateLock(enabled: Boolean) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (enabled && keyguard?.isDeviceSecure != true) {
            showNotice(getString(R.string.set_device_lock))
            return
        }
        if (!enabled && !privateTabsUnlocked && store.tabs.any { it.incognito } && keyguard?.isDeviceSecure == true) {
            val confirm = keyguard.createConfirmDeviceCredentialIntent(
                getString(R.string.unlock_private), getString(R.string.unlock_message)) ?: return
            startActivityForResult(confirm, disableLockRequestCode)
            return
        }
        preferences.privateTabsLocked = enabled
        refreshSurfaces()
    }

    @Suppress("DEPRECATION")
    private fun showPrivateUnlock() {
        if (privateUnlockDialog?.isShowing == true) return
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard?.isDeviceSecure == true) {
            privateUnlockDialog = AlertDialog.Builder(this)
                .setTitle(getString(R.string.unlock_private))
                .setMessage(getString(R.string.unlock_message))
                .setCancelable(false)
                .setNegativeButton(getString(R.string.regular_tabs)) { _, _ -> switchPrivacy() }
                .setPositiveButton(getString(R.string.unlock)) { _, _ ->
                    startActivityForResult(
                        keyguard.createConfirmDeviceCredentialIntent(getString(R.string.unlock_private), getString(R.string.unlock_message)),
                        privateUnlockRequestCode,
                    )
                }
                .create()
            privateUnlockDialog?.show()
        } else {
            privateTabsUnlocked = true
            refreshSurfaces()
            Toast.makeText(this, getString(R.string.set_device_lock), Toast.LENGTH_LONG).show()
        }
    }

    internal fun shareCurrentPage() {
        val tab = store.selected ?: return
        val url = currentWebView?.url ?: tab.url
        if (url.startsWith("about:")) return
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
            putExtra(Intent.EXTRA_TITLE, tab.title)
        }, getString(R.string.share_page)))
    }

    internal fun setDesktop(enabled: Boolean) {
        preferences.desktopSite = enabled
        webViews.values.forEach { it.settings.userAgentString = if (enabled) desktopUserAgent else mobileUserAgent }
        currentWebView?.reload()
    }

    internal fun transferData(export: Boolean) {
        val action = if (export) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT
        startActivityForResult(Intent(action).apply {
            type = "application/json"
            addCategory(Intent.CATEGORY_OPENABLE)
            if (export) putExtra(Intent.EXTRA_TITLE, "cofold-data.json")
        }, if (export) exportRequestCode else importRequestCode)
    }

    internal fun requestDefaultBrowser() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val roleManager = getSystemService(android.app.role.RoleManager::class.java)
            if (roleManager?.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER) == true &&
                !roleManager.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)
            ) {
                startActivityForResult(roleManager.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER), 2004)
                return
            }
        }
        Toast.makeText(this, R.string.default_help, Toast.LENGTH_LONG).show()
    }

    private fun showWebPermissionDialog(request: android.webkit.PermissionRequest) {
        val origin = request.origin.toString()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.allow_access))
            .setMessage(getString(R.string.request_access, origin))
            .setNegativeButton(getString(R.string.deny)) { _, _ -> request.deny() }
            .setPositiveButton(getString(R.string.allow)) { _, _ -> request.grant(request.resources) }
            .setOnCancelListener { request.deny() }
            .show()
    }

    private fun launchUrl(intent: Intent): String? {
        val url = intent.data?.toString() ?: intent.getStringExtra(Intent.EXTRA_TEXT)
        return url?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }
}
