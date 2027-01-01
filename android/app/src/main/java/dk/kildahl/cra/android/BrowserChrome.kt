package dk.kildahl.cra.android

import android.app.Dialog
import android.graphics.Color
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs

internal class BrowserChrome(private val host: MainActivity) : LinearLayout(host) {
    private val ui = host.ui
    private val domain = ui.button("") { host.showSearch() }
    private val info = ui.icon(R.drawable.ic_sliders, host.getString(R.string.page_info), 19, ui.muted) {
        host.showPageSecurity()
    }
    private var loading = false
    private val reload = ui.icon(R.drawable.ic_reload, host.getString(R.string.reload), 19, ui.muted) {
        if (loading) host.stopLoading() else host.currentWebView?.reload()
    }
    private val count = ui.text("", 13, ui.ink, true)
    private val tabsButton = FrameLayout(host)
    private val mask = ui.icon(R.drawable.ic_private, null, 19, ui.accent)
    private val badge = ui.row()
    private var shownPrivate: Boolean? = null
    private var shownCount = -1
    private var shownUrl: String? = null
    private var shownIcon = 0
    private var startX = 0f
    private var startY = 0f
    private val slop = ViewConfiguration.get(host).scaledTouchSlop

    init {
        with(ui) {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(surface)
            tabsButton.apply {
                count.apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_DIP)
                }
                badge.addView(mask, lp(20, 26))
                badge.addView(count, lp(26, 26))
                addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                contentDescription = host.getString(R.string.tabs)
                press { host.showTabs() }
                setOnLongClickListener { host.showSearch(true); true }
            }
            if (host.onHome) {
                val edge = dp(((resources.configuration.screenWidthDp - 560) / 2).coerceAtLeast(16))
                setPadding(edge, dp(10), edge, dp(10))
                addView(tabsButton, lp(48, 48))
                addView(View(host), lp(0, 0, 1f))
                val label = host.getString(if (host.isPrivate) R.string.new_private_tab else R.string.new_tab)
                val width = (resources.configuration.screenWidthDp - 144).coerceIn(100, if (host.isPrivate) 188 else 156)
                addView(primary(label) { host.showSearch(true) }, lp(width, 48))
                addView(View(host), lp(0, 0, 1f))
            } else {
                val pad = dp(if (host.preferences.compactToolbar) 2 else 8)
                setPadding(0, pad, 0, pad)
                addView(icon(R.drawable.ic_back, host.getString(R.string.back), 23) { host.back() }, lp(48, 48))
                addView(row().apply {
                    background = rounded(soft, 24)
                    addView(info, lp(48, 48))
                    domain.apply {
                        maxLines = 1
                        textDirection = View.TEXT_DIRECTION_LTR
                        ellipsize = TextUtils.TruncateAt.START
                        setAutoSizeTextTypeUniformWithConfiguration(12, 16, 1, TypedValue.COMPLEX_UNIT_SP)
                        contentDescription = host.getString(R.string.edit_address)
                    }
                    addView(domain, lp(0, 48, 1f))
                    addView(reload, lp(48, 48))
                }, lp(0, 48, 1f))
                addView(tabsButton, lp(48, 48))
            }
            addView(icon(R.drawable.ic_more, host.getString(R.string.menu), 26) { host.showMenu() }, lp(48, 48))
        }
        update(host.currentWebView?.url ?: host.store.selected?.url.orEmpty())
    }

    fun setLoading(active: Boolean) {
        if (loading == active) return
        loading = active
        reload.setImageResource(if (active) R.drawable.ic_close else R.drawable.ic_reload)
        reload.contentDescription = host.getString(if (active) R.string.stop_loading else R.string.reload)
    }

    fun update(url: String) {
        val total = host.activeTabCount
        if (total != shownCount) {
            shownCount = total
            count.text = if (total > 99) "99+" else total.toString()
        }
        val privateMode = host.isPrivate
        if (shownPrivate != privateMode) {
            shownPrivate = privateMode
            mask.visibility = if (privateMode) View.VISIBLE else View.GONE
            count.setTextColor(if (privateMode) ui.accent else ui.ink)
            badge.background = if (privateMode) ui.rounded(ui.tint, 12)
                else ui.rounded(Color.TRANSPARENT, 7, ui.ink, 2)
            if (Build.VERSION.SDK_INT >= 30) {
                tabsButton.stateDescription = host.getString(if (privateMode) R.string.private_tabs else R.string.regular_tabs)
            }
        }
        if (host.onHome) return
        if (shownUrl != url) {
            shownUrl = url
            val display = BrowserSearch.display(url)
            if (domain.text != display) {
                domain.text = display
                if (Build.VERSION.SDK_INT >= 30) domain.stateDescription = display
            }
        }
        val insecure = url.startsWith("http://", ignoreCase = true)
        val icon = if (insecure) R.drawable.ic_warning else R.drawable.ic_sliders
        if (shownIcon == icon) return
        shownIcon = icon
        info.setImageResource(icon)
        info.setColorFilter(if (insecure) ui.danger else ui.muted)
        info.contentDescription = host.getString(if (insecure) R.string.insecure_connection else R.string.page_info)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
            }
            MotionEvent.ACTION_MOVE -> return abs(event.x - startX) > slop || abs(event.y - startY) > slop
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val dx = event.x - startX
            val dy = event.y - startY
            val distance = ui.dp(36)
            if (abs(dy) > abs(dx)) {
                val bottom = host.onHome || host.preferences.addressBarAtBottom
                if ((if (bottom) -dy else dy) > distance) host.showTabs()
            } else if (!host.onHome && abs(dx) > distance) {
                val tabs = host.activeTabs
                val index = tabs.indexOfFirst { it.id == host.store.selectedId }
                tabs.getOrNull(index + if (dx < 0) 1 else -1)?.let(host::selectTab)
            }
        }
        return true
    }
}

internal fun MainActivity.showSearch(newTab: Boolean = false): Unit = with(ui) {
    val edit = !newTab && !onHome
    val privateMode = isPrivate
    val searchLabel = getString(R.string.search_with_engine, getString(preferences.searchEngine.label))
    val address = field(getString(R.string.search_or_enter_address)).apply {
        background = null
        setPadding(0, 0, dp(8), 0)
        textSize = 17f
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        if (edit) {
            setText(currentWebView?.url ?: store.selected?.url)
            setSelectAllOnFocus(true)
        }
    }
    lateinit var dialog: Dialog
    fun submit() {
        val value = address.text.toString().trim()
        if (value.isEmpty()) return
        dialog.dismiss()
        navigate(value, newTab)
    }
    val clear = icon(R.drawable.ic_close, getString(R.string.clear_address), 18, muted) {
        address.text.clear()
        address.requestFocus()
        getSystemService(InputMethodManager::class.java)?.showSoftInput(address, InputMethodManager.SHOW_IMPLICIT)
    }
    val actionLabel = text("", 15, accent, true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.MIDDLE
        setAutoSizeTextTypeUniformWithConfiguration(12, 15, 1, TypedValue.COMPLEX_UNIT_SP)
    }
    val actionIcon = icon(R.drawable.ic_search, null, 21, accent)
    val action = row().apply {
        background = rounded(tint, 24)
        setPadding(dp(14), 0, dp(14), 0)
        addView(actionIcon, lp(24, 24))
        addView(actionLabel, lp(0, -2, 1f).apply { marginStart = dp(10); marginEnd = dp(6) })
        addView(icon(R.drawable.ic_arrow, getString(R.string.go), 21, accent), lp(24, 24))
        press { submit() }
    }
    var shownAction = R.drawable.ic_search
    fun showAction(symbol: Int, label: String) {
        if (shownAction != symbol) {
            shownAction = symbol
            actionIcon.setImageResource(symbol)
        }
        if (actionLabel.text != label) actionLabel.text = label
    }
    fun preview(value: String) {
        clear.visibility = if (value.isEmpty()) View.GONE else View.VISIBLE
        action.visibility = if (value.isBlank()) View.GONE else View.VISIBLE
        if (action.visibility == View.GONE) return
        val target = BrowserSearch.addressOrNull(value)
        when {
            target == null -> showAction(R.drawable.ic_search, searchLabel)
            target.host == null -> showAction(R.drawable.ic_home, getString(R.string.go_home))
            target.url.startsWith("https://") || target.url.startsWith("http://") ->
                showAction(R.drawable.ic_globe, getString(R.string.open_website, target.host))
            else -> showAction(R.drawable.ic_ne, getString(R.string.open_external_link))
        }
    }
    val results = column()
    val list = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        addView(results)
    }
    class SuggestionRow {
        private val badge = text("", 17, accent, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(12, 17, 1, TypedValue.COMPLEX_UNIT_SP)
        }
        private val title = text("", 16, ink, true).apply {
            setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        }
        private val detail = text("", 13, muted).apply {
            setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        }
        private val switchTab = text(getString(R.string.switch_tab), 13, accent, true).apply {
            background = rounded(tint, 18)
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        private val arrow = icon(R.drawable.ic_ne, null, 18, muted)
        private var origin = ""
        private var bound: AddressSuggestion? = null
        val view = row().apply {
            minimumHeight = dp(66)
            setPadding(dp(6), dp(8), dp(6), dp(8))
            addView(badge, lp(40, 40))
            addView(column().apply {
                addView(title)
                addView(detail, lp().apply { topMargin = dp(2) })
            }, lp(0, -2, 1f).apply { marginStart = dp(12); marginEnd = dp(8) })
            addView(switchTab)
            addView(arrow, lp(24, 24))
            press {
                val match = bound ?: return@press
                dialog.dismiss()
                val tab = match.tab
                if (tab != null) selectTab(tab) else navigate(match.url, newTab)
            }
        }

        fun bind(match: AddressSuggestion, source: String) {
            if (bound != null && (bound?.tab !== match.tab || bound?.url != match.url)) {
                view.cancelPendingInputEvents()
                view.isPressed = false
            }
            if (bound?.url != match.url) {
                val site = BrowserSearch.display(match.url)
                if (site != origin) {
                    origin = site
                    styleSiteBadge(badge, site, 13)
                }
            }
            bound = match
            switchTab.visibility = if (match.tab != null) View.VISIBLE else View.GONE
            arrow.visibility = if (match.tab == null) View.VISIBLE else View.GONE
            val heading = match.title.ifBlank { origin }
            val subtitle = "$source · $origin"
            if (title.text != heading) title.text = heading
            if (detail.text != subtitle) detail.text = subtitle
            view.visibility = View.VISIBLE
        }

        fun hide() {
            if (bound == null) return
            view.cancelPendingInputEvents()
            view.isPressed = false
            bound = null
            view.visibility = View.GONE
        }
    }

    val rows = mutableListOf<SuggestionRow>()
    fun refresh(query: String) {
        val matches = store.suggestions(query, privateMode)
        matches.forEachIndexed { index, match ->
            val tab = match.tab
            val source = when {
                tab != null && privateMode -> getString(R.string.private_tabs)
                tab != null -> spaceLabel(store.spaces.find { it.id == tab.spaceId } ?: currentSpace)
                match.bookmark -> getString(R.string.bookmarks)
                else -> getString(R.string.history)
            }
            if (index == rows.size) {
                val row = SuggestionRow()
                rows += row
                results.addView(row.view, lp())
            }
            rows[index].bind(match, source)
        }
        for (index in matches.size until rows.size) rows[index].hide()
        list.scrollTo(0, 0)
    }

    address.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            val value = s.toString()
            preview(value)
            refresh(value)
        }
        override fun afterTextChanged(s: Editable?) = Unit
    })
    address.setOnEditorActionListener { _, action, event ->
        if (action == EditorInfo.IME_ACTION_GO || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
            submit()
            true
        } else false
    }
    val input = row().apply {
        background = rounded(surface, 28, accent, 2)
        setPadding(dp(5), 0, dp(5), 0)
        addView(icon(R.drawable.ic_identify, getString(R.string.identify), 23, accent) {
            dialog.dismiss()
            showIdentify()
        }, lp(48, 48))
        addView(address, lp(0, -2, 1f))
        addView(clear, lp(48, 48))
    }
    val controls = object : LinearLayout(context) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            // Leave room for suggestions when a landscape keyboard fills most of the screen.
            val inline = MeasureSpec.getSize(heightSpec) < dp(176)
            val narrow = inline && MeasureSpec.getSize(widthSpec) < dp(410)
            orientation = if (inline) HORIZONTAL else VERTICAL
            actionIcon.visibility = if (inline) GONE else VISIBLE
            actionLabel.visibility = if (narrow) GONE else VISIBLE
            val pad = dp(if (narrow) 12 else 14)
            action.setPadding(pad, 0, pad, 0)
            (action.layoutParams as LayoutParams).apply {
                width = when {
                    narrow -> dp(48)
                    inline -> minOf(dp(234), MeasureSpec.getSize(widthSpec) * 9 / 20)
                    else -> -1
                }
                marginEnd = if (inline) dp(8) else 0
                bottomMargin = if (inline) 0 else dp(8)
            }
            (input.layoutParams as LayoutParams).apply {
                width = if (inline) 0 else -1
                weight = if (inline) 1f else 0f
            }
            super.onMeasure(widthSpec, heightSpec)
        }
    }.apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(action, lp(-1, 48))
        addView(input, lp(-1, 56))
    }
    val content = column().apply {
        if (privateMode && Build.VERSION.SDK_INT >= 30) {
            importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        addView(list, lp(-1, -2, 1f).apply { bottomMargin = dp(8) })
        addView(controls)
    }
    preview(address.text.toString())
    refresh("")
    val label = when {
        privateMode -> R.string.private_tabs
        edit -> R.string.edit_address
        newTab -> R.string.new_tab
        else -> R.string.search
    }
    dialog = sheet(getString(label), content, address)
}
