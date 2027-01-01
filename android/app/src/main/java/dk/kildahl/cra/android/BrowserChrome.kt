package dk.kildahl.cra.android

import android.app.Dialog
import android.graphics.Color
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
    private val count = ui.text("", 13, ui.ink, true)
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
            val tabs = FrameLayout(host).apply {
                count.gravity = Gravity.CENTER
                count.background = rounded(Color.TRANSPARENT, 6, ink, 2)
                addView(count, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
                contentDescription = host.getString(R.string.tabs)
                setOnClickListener { host.showTabs() }
                setOnLongClickListener { host.showSearch(true); true }
            }
            if (host.onHome) {
                setPadding(dp(18), dp(9), dp(18), dp(9))
                addView(tabs, lp(48, 48))
                addView(View(host), lp(0, 0, 1f))
                val label = host.getString(if (host.isPrivate) R.string.new_private_tab else R.string.new_tab)
                addView(primary(label) { host.showSearch(true) }.apply {
                    minWidth = dp(154)
                    maxWidth = dp((resources.configuration.screenWidthDp - 132).coerceIn(140, 205))
                    setAutoSizeTextTypeUniformWithConfiguration(12, 16, 1, TypedValue.COMPLEX_UNIT_SP)
                }, lp(-2, 48))
                addView(View(host), lp(0, 0, 1f))
            } else {
                val pad = dp(if (host.preferences.compactToolbar) 2 else 8)
                setPadding(dp(5), pad, dp(5), pad)
                addView(icon(R.drawable.ic_back, host.getString(R.string.back), 23) { host.back() }, lp(48, 48))
                addView(row().apply {
                    background = rounded(soft, 26)
                    addView(info, lp(44, 48))
                    domain.setSingleLine()
                    domain.ellipsize = TextUtils.TruncateAt.MIDDLE
                    domain.contentDescription = host.getString(R.string.edit_address)
                    addView(domain, lp(0, 48, 1f))
                    addView(icon(R.drawable.ic_reload, host.getString(R.string.reload), 19, muted) {
                        host.currentWebView?.reload()
                    }, lp(44, 48))
                }, lp(0, 48, 1f))
                addView(tabs, lp(48, 48))
            }
            addView(icon(R.drawable.ic_more, host.getString(R.string.menu), 26) { host.showMenu() }, lp(48, 48))
        }
        update(host.currentWebView?.url ?: host.store.selected?.url.orEmpty())
    }

    fun update(url: String) {
        val total = host.activeTabCount
        if (total != shownCount) {
            shownCount = total
            count.text = if (total > 99) "99+" else total.toString()
        }
        if (host.onHome) return
        if (shownUrl != url) {
            shownUrl = url
            val display = BrowserSearch.display(url)
            if (domain.text != display) domain.text = display
        }
        val insecure = url.startsWith("http://", ignoreCase = true)
        val icon = when {
            insecure -> R.drawable.ic_warning
            host.isPrivate -> R.drawable.ic_private
            else -> R.drawable.ic_sliders
        }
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
    val address = field(getString(R.string.search_or_enter_address)).apply {
        background = null
        setPadding(0, 0, 0, 0)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        if (edit) {
            setText(currentWebView?.url ?: store.selected?.url)
            selectAll()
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
    }
    val results = column()
    val list = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        addView(results)
    }
    class SuggestionRow {
        private val title = text("", 15, ink, true).apply {
            setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        }
        private val detail = text("", 13, muted).apply {
            setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        }
        private val switchTab = text(getString(R.string.switch_tab), 14, accent, true)
        private val arrow = icon(R.drawable.ic_ne, null, 18, muted)
        private var symbol = 0
        private var origin = ""
        private var bound: AddressSuggestion? = null
        val view = row().apply {
            addView(column().apply {
                addView(title)
                addView(detail)
            }, lp(0, -2, 1f).apply { marginStart = dp(12); marginEnd = dp(8) })
            addView(switchTab)
            addView(arrow, lp(24, 24))
            isFocusable = true
            setOnClickListener {
                val match = bound ?: return@setOnClickListener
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
            if (bound?.url != match.url) origin = BrowserSearch.display(match.url)
            bound = match
            val nextSymbol = when {
                match.tab != null -> R.drawable.ic_tabs
                match.bookmark -> R.drawable.ic_bookmark
                else -> R.drawable.ic_history
            }
            if (symbol != nextSymbol) {
                if (symbol != 0) view.removeViewAt(0)
                symbol = nextSymbol
                view.addView(icon(symbol, null, 21, accent).apply { background = rounded(tint, 12) }, 0, lp(36, 36))
                switchTab.visibility = if (match.tab != null) View.VISIBLE else View.GONE
                arrow.visibility = if (match.tab == null) View.VISIBLE else View.GONE
            }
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
        clear.visibility = if (address.text.isEmpty()) View.GONE else View.VISIBLE
        val privateMode = isPrivate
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
                results.addView(row.view, lp(-1, 64))
            }
            rows[index].bind(match, source)
        }
        for (index in matches.size until rows.size) rows[index].hide()
        list.scrollTo(0, 0)
    }

    address.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refresh(s.toString())
        override fun afterTextChanged(s: Editable?) = Unit
    })
    address.setOnEditorActionListener { _, action, event ->
        if (action == EditorInfo.IME_ACTION_GO || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
            submit()
            true
        } else false
    }
    val content = column().apply {
        addView(list, lp(-1, -2, 1f).apply { bottomMargin = dp(8) })
        addView(row().apply {
            background = rounded(surface, 28, accent, 2)
            setPadding(dp(4), 0, dp(6), 0)
            addView(icon(R.drawable.ic_identify, getString(R.string.identify), 22, accent) {
                dialog.dismiss()
                showIdentify()
            }, lp(48, 48))
            addView(address, lp(0, 52, 1f))
            addView(clear, lp(42, 48))
            addView(icon(R.drawable.ic_arrow, getString(R.string.go), 22, Color.WHITE) { submit() }.apply {
                background = rounded(purple, 24)
            }, lp(44, 44))
        }, lp(-1, 56))
    }
    refresh("")
    val label = when {
        isPrivate -> R.string.private_tabs
        edit -> R.string.edit_address
        newTab -> R.string.new_tab
        else -> R.string.search
    }
    dialog = sheet(getString(label), content, address)
}
