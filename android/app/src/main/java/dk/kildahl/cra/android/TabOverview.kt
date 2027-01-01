package dk.kildahl.cra.android

import android.app.Dialog
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max

internal fun List<BrowserTab>.pinnedFirst(): List<BrowserTab> {
    if (none { it.pinned }) return this
    val ordered = ArrayList<BrowserTab>(size)
    filterTo(ordered) { it.pinned }
    return filterNotTo(ordered) { it.pinned }
}

internal fun List<BrowserTab>.overviewAnchor(selectedId: String?, columns: Int, visibleRows: Int): Int {
    if (selectedId == null) return 0
    val row = indexOfFirst { it.id == selectedId }.coerceAtLeast(0) / columns
    return (row - visibleRows / 2).coerceAtLeast(0) * columns
}

internal fun List<BrowserTab>.matchingTabs(term: String): List<BrowserTab> =
    if (term.isEmpty()) this else matchingEntries(term)

internal fun BrowserTab.swipedAway(dx: Float, dy: Float, width: Int) =
    !incognito && abs(dx) > width / 2f && abs(dx) > abs(dy)

internal class TabOverview(private val host: MainActivity) : LinearLayout(host) {
    private val ui get() = host.ui
    private val keyboard = host.getSystemService(InputMethodManager::class.java)
    private var privateMode = host.isPrivate
    private var dark = ui.dark
    private var spaceId = host.currentSpace.id
    private lateinit var header: LinearLayout
    private lateinit var footer: LinearLayout
    private lateinit var count: TextView
    private lateinit var spaces: LinearLayout
    private lateinit var chips: HorizontalScrollView
    private var revealSpace = false
    private lateinit var matches: TextView
    private lateinit var clear: View
    private lateinit var searchBar: LinearLayout
    private lateinit var query: EditText
    private lateinit var grid: TabGrid
    private lateinit var empty: LinearLayout
    private lateinit var cards: Cards
    private var tabs = emptyList<BrowserTab>()
    private val numbers = java.text.NumberFormat.getIntegerInstance()

    init {
        orientation = VERTICAL
        isClickable = true
        build()
        refresh()
    }

    private fun build() = with(ui) {
        removeAllViews()
        setBackgroundColor(rail)
        val title = host.getString(if (privateMode) R.string.private_tabs else R.string.tabs)
        count = text("", 14, muted, true).apply {
            gravity = Gravity.CENTER
            background = rounded(surface, 14)
            minWidth = dp(29)
            setPadding(dp(8), 0, dp(8), 0)
        }
        val heading = row().apply {
            addView(text(title, if (privateMode) 23 else 28, bold = true).apply {
                letterSpacing = -0.03f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, lp(-2))
            addView(count, lp(-2, 28).apply { marginStart = dp(9) })
        }
        header = row().apply {
            setPadding(dp(20), dp(6), dp(12), dp(4))
            addView(heading, lp(0, -2, 1f))
            addView(icon(R.drawable.ic_search, host.getString(R.string.search_tabs)) {
                header.visibility = GONE
                searchBar.visibility = VISIBLE
                query.requestFocus()
                query.post { if (query.hasFocus()) keyboard?.showSoftInput(query, InputMethodManager.SHOW_IMPLICIT) }
            }, lp(48, 48))
            val toggle = if (privateMode) icon(R.drawable.ic_tabs, host.getString(R.string.regular_tabs)) { host.switchPrivacy() }
                else icon(R.drawable.ic_private, host.getString(R.string.private_tabs), 25) { host.switchPrivacy() }
            addView(toggle, lp(48, 48))
        }
        addView(header, lp())
        chips = object : HorizontalScrollView(host) {
            override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
                super.onLayout(changed, left, top, right, bottom)
                if (!changed && !revealSpace) return
                val strip = getChildAt(0) as? LinearLayout ?: return
                val selected = host.store.spaces.indexOfLast { it.id == spaceId }
                val chip = strip.getChildAt(selected) ?: return
                scrollTo(chip.left + (chip.width - width) / 2, 0)
                revealSpace = false
            }
        }.apply { isHorizontalScrollBarEnabled = false }
        spaces = row().apply {
            setPadding(0, 0, dp(12), dp(8))
            addView(chips, lp(0, 48, 1f))
            addView(icon(R.drawable.ic_plus, host.getString(R.string.new_space), 20, accent) {
                host.createSpace()
            }.apply { background = InsetDrawable(rounded(surface, 21), dp(5)) }, lp(48, 48))
        }
        addView(spaces, lp())
        query = field(host.getString(if (privateMode) R.string.search_tabs else R.string.overview_search)).apply {
            background = null
            setPadding(0, 0, 0, 0)
            if (privateMode) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (searchBar.visibility == VISIBLE) filterCards(true)
                }
            })
        }
        matches = text("", 13, muted).apply {
            setPadding(dp(6), 0, 0, 0)
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        }
        clear = icon(R.drawable.ic_close, host.getString(R.string.overview_clear), 18) {
            query.text.clear()
            query.requestFocus()
            keyboard?.showSoftInput(query, InputMethodManager.SHOW_IMPLICIT)
        }
        searchBar = row().apply {
            visibility = GONE
            background = rounded(surface, 25)
            addView(icon(R.drawable.ic_back, host.getString(R.string.overview_end_search)) {
                consumeBack()
            }, lp(48, 48))
            addView(query, lp(0, 48, 1f))
            addView(matches, lp(-2))
            addView(clear, lp(48, 48))
        }
        addView(searchBar, lp(-1, 48).apply { setMargins(dp(16), dp(6), dp(16), dp(6)) })

        cards = Cards()
        empty = column().apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
        }
        grid = TabGrid().apply {
            setPadding(dp(15), dp(4), dp(15), dp(14))
            horizontalSpacing = dp(12)
            verticalSpacing = dp(14)
            selector = ColorDrawable(Color.TRANSPARENT)
            adapter = cards
            emptyView = empty
        }
        addView(grid, lp(-1, 0, 1f))
        addView(empty, lp(-1, 0, 1f))
        footer = row().apply {
            setPadding(dp(12), dp(12), dp(12), dp(7))
            val left = if (privateMode) View(host) else icon(R.drawable.ic_archive, host.getString(R.string.archive), 23) {
                host.showLibrary(R.string.archive)
            }
            addView(left, lp(52, 48))
            addView(View(host), lp(0, 0, 1f))
            val label = host.getString(if (privateMode) R.string.new_private_tab else R.string.new_tab)
            val width = (resources.configuration.screenWidthDp - 144).coerceIn(100, if (privateMode) 188 else 156)
            addView(primary(label) { host.showSearch(newTab = true) }, lp(width, 48))
            addView(View(host), lp(0, 0, 1f))
            addView(button(host.getString(R.string.done)) {
                if (!consumeBack()) host.hideTabs()
            }.apply {
                setPadding(0, 0, 0, 0)
                setTextColor(accent)
                maxLines = 1
                setAutoSizeTextTypeUniformWithConfiguration(12, 16, 1, TypedValue.COMPLEX_UNIT_SP)
            }, lp(52, 48))
        }
        addView(footer, lp())
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
        val searching = searchBar.visibility == VISIBLE
        header.visibility = if (searching) GONE else VISIBLE
        spaces.visibility = if (privateMode || searching && height < ui.dp(350)) GONE else VISIBLE
        footer.visibility = if (searching && height < ui.dp(270)) GONE else VISIBLE
        if (empty.childCount > 0) {
            empty.getChildAt(0).visibility = if (height < ui.dp(360)) GONE else VISIBLE
            val showHint = height >= ui.dp(180) && (footer.visibility == VISIBLE || query.text.isNotBlank())
            empty.getChildAt(2).visibility = if (showHint) VISIBLE else GONE
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun consumeBack(resetCards: Boolean = true): Boolean {
        if (searchBar.visibility != VISIBLE) return false
        keyboard?.hideSoftInputFromWindow(query.windowToken, 0)
        query.clearFocus()
        searchBar.visibility = GONE
        header.visibility = VISIBLE
        query.text.clear()
        if (resetCards) filterCards(true)
        return true
    }

    fun refresh() {
        val nextPrivate = host.isPrivate
        val nextSpace = host.currentSpace.id
        val changed = privateMode != nextPrivate || spaceId != nextSpace
        if (changed) consumeBack(resetCards = false)
        if (privateMode != nextPrivate || dark != ui.dark) {
            privateMode = nextPrivate
            dark = ui.dark
            build()
        }
        spaceId = nextSpace
        if (!privateMode) renderSpaces()
        tabs = host.store.pages(spaceId, privateMode).pinnedFirst()
        if (count.tag != tabs.size) {
            count.text = numbers.format(tabs.size)
            count.tag = tabs.size
        }
        filterCards(changed)
    }

    private data class SpaceStrip(val selected: String, val padding: Int, val labels: List<Pair<String, String>>)

    private fun renderSpaces() = with(ui) {
        val pad = dp(if (resources.configuration.screenWidthDp < 360) 11 else 16)
        val state = SpaceStrip(spaceId, pad, host.store.spaces.map { it.id to host.spaceLabel(it) })
        if (chips.tag == state) return@with
        chips.tag = state
        revealSpace = true
        chips.removeAllViews()
        chips.addView(buildSpaceStrip(state))
    }

    private fun buildSpaceStrip(state: SpaceStrip) = with(ui) {
        val strip = row().apply { setPadding(dp(16), 0, 0, 0) }
        val inset = dp(5)
        host.store.spaces.forEachIndexed { index, space ->
            val selected = space.id == spaceId
            val color = if (selected) Color.WHITE else ink
            val chip = row().apply {
                isSelected = selected
                background = InsetDrawable(rounded(if (selected) purple else surface, 22), 0, inset, 0, inset)
                setPadding(state.padding, 0, state.padding, 0)
                addView(icon(spaceIcon(index), null, 16, color), lp(16, 16))
                addView(text(state.labels[index].second, 14, color, true).apply {
                    maxWidth = dp(116)
                    setSingleLine()
                    ellipsize = TextUtils.TruncateAt.END
                }, lp(-2).apply { marginStart = dp(6) })
                press { if (!selected) host.switchSpace(space) }
            }
            strip.addView(chip, lp(-2, 48).apply { marginEnd = dp(7) })
        }
        strip
    }

    private fun filterCards(resetScroll: Boolean) = with(ui) {
        val term = query.text.toString().trim()
        cards.items = tabs.matchingTabs(term)
        if (resetScroll) grid.revealSelection = true
        cards.notifyDataSetChanged()
        clear.visibility = if (query.text.isNotEmpty()) VISIBLE else GONE
        matches.visibility = if (term.isNotEmpty()) VISIBLE else GONE
        if (term.isNotEmpty()) {
            val found = numbers.format(cards.count)
            matches.text = host.getString(R.string.overview_count, found, count.text)
            matches.contentDescription = host.getString(R.string.overview_results, found, count.text)
        }
        if (cards.items.isEmpty()) {
            val (symbol, label) = when {
                term.isNotEmpty() -> R.drawable.ic_search to R.string.overview_no_matches
                privateMode -> R.drawable.ic_private to R.string.overview_empty_private
                else -> R.drawable.ic_tabs to R.string.overview_empty
            }
            if (empty.tag == label) return@with
            empty.tag = label
            val hint = if (term.isNotEmpty()) host.getString(R.string.overview_other_words)
                else host.getString(R.string.overview_start, host.getString(if (privateMode) R.string.new_private_tab else R.string.new_tab))
            empty.removeAllViews()
            empty.addView(icon(symbol, null, 31, accent).apply {
                background = rounded(surface, 24)
            }, lp(68, 68).apply { bottomMargin = dp(16) })
            empty.addView(text(host.getString(label), 18, bold = true).apply { gravity = Gravity.CENTER }, lp(-2))
            empty.addView(text(hint, 14, muted).apply {
                gravity = Gravity.CENTER
            }, lp(-2).apply { topMargin = dp(8) })
        }
    }

    private fun showActions(tab: BrowserTab, title: String) = with(ui) {
        lateinit var dialog: Dialog
        val actions = column().apply { background = rounded(surface, 21) }
        fun item(symbol: Int, label: Int, perform: () -> Unit) {
            actions.addView(actionRow(symbol, host.getString(label)) {
                dialog.dismiss()
                perform()
            })
        }
        item(R.drawable.ic_ne, R.string.overview_open) { host.selectTab(tab) }
        if (!tab.incognito) {
            item(R.drawable.ic_pin, if (tab.pinned) R.string.unpin_page else R.string.pin_page) {
                host.togglePin(tab)
            }
            item(R.drawable.ic_layers, R.string.move_page) { host.showSpaces(tab) }
        }
        item(R.drawable.ic_close, R.string.close_tab) { host.closeTab(tab) }
        if (host.store.selectedId == tab.id && host.activeTabs.size > 1) {
            item(R.drawable.ic_tabs, R.string.close_others) { host.confirmCloseOtherTabs() }
        }
        dialog = sheet(title, ScrollView(host).apply { addView(actions) })
    }

    private inner class TabGrid : GridView(host) {
        var revealSelection = true
        var cardHeight = 0
        var compact = false

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
            val height = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
            val gap = requestedHorizontalSpacing
            val columns = if (width < ui.dp(284) * resources.configuration.fontScale) 1
                else max(2, (width + gap) / ui.dp(164))
            numColumns = columns
            val cardWidth = (width - (columns - 1) * gap) / columns
            compact = height < ui.dp(152)
            cardHeight = if (compact) ui.dp(56) else minOf((cardWidth * 1.3f).toInt(), ui.dp(280), height)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        override fun handleDataChanged() {
            super.handleDataChanged()
            // GridView restores the old scroll position during a data change, after notifyDataSetChanged.
            if (revealSelection && cards.count > 0) {
                val available = height - paddingTop - paddingBottom
                val rows = (available + verticalSpacing) / (cardHeight + verticalSpacing)
                val selected = host.store.selectedId.takeIf { query.text.isBlank() }
                setSelection(cards.items.overviewAnchor(selected, numColumns, rows))
                revealSelection = false
            }
        }
    }

    private inner class Cards : BaseAdapter() {
        var items: List<BrowserTab> = emptyList()
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            (convertView as? TabCard ?: TabCard()).apply { bind(items[position]) }
    }

    private inner class TabCard : LinearLayout(host) {
        private lateinit var tab: BrowserTab
        private var boundUrl: String? = null
        private var highlighted = false
        private val badge = ui.text("", 23, bold = true)
        private val hills = ImageView(host).apply {
            setImageResource(R.drawable.overview_hills)
            scaleType = ImageView.ScaleType.FIT_XY
        }
        private val pin = ui.icon(R.drawable.ic_pin, host.getString(R.string.home_pinned), 17, ui.accent)
        private val title = ui.text("", 14, bold = true)
        private val domain = ui.text("", 13, ui.muted)
        private val wash = ui.rounded(ui.soft, 16).apply { orientation = GradientDrawable.Orientation.TL_BR }
        private val cover = FrameLayout(host)
        private val placeholder = ui.column()
        private val preview = object : ImageView(host) {
            private val transform = Matrix()
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                super.onLayout(changed, l, t, r, b)
                val image = drawable ?: return
                val scale = max(width.toFloat() / image.intrinsicWidth, height.toFloat() / image.intrinsicHeight)
                imageMatrix = transform.apply {
                    setScale(scale, scale)
                    postTranslate((width - image.intrinsicWidth * scale) / 2, 0f)
                }
            }
        }
        private val slop = ViewConfiguration.get(host).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var swiping = false
        private var longPressed = false

        init {
            with(ui) {
                orientation = VERTICAL
                clipToOutline = true
                elevation = dp(1).toFloat()
                addView(row().apply {
                    setPadding(dp(13), 0, 0, 0)
                    addView(pin, lp(17, 17).apply { marginEnd = dp(4) })
                    title.includeFontPadding = false
                    title.maxLines = 2
                    title.ellipsize = TextUtils.TruncateAt.END
                    addView(title, lp(0, -2, 1f))
                    addView(icon(R.drawable.ic_close, host.getString(R.string.close_tab), 18, muted) {
                        host.closeTab(tab)
                    }, lp(48, 48))
                }, lp(-1, 52))
                badge.gravity = Gravity.CENTER
                badge.includeFontPadding = false
                placeholder.gravity = Gravity.CENTER
                placeholder.addView(badge, lp(48, 48))
                domain.setSingleLine()
                domain.ellipsize = TextUtils.TruncateAt.MIDDLE
                placeholder.addView(domain, lp(-2).apply { setMargins(dp(8), dp(7), dp(8), 0) })
                preview.scaleType = ImageView.ScaleType.MATRIX
                cover.background = wash
                cover.clipToOutline = true
                cover.addView(hills)
                cover.addView(placeholder)
                cover.addView(preview)
                addView(cover, lp(-1, 0, 1f).apply { setMargins(dp(5), 0, dp(5), dp(5)) })
                press { host.selectTab(tab) }
                setOnLongClickListener {
                    longPressed = true
                    showActions(tab, title.text.toString())
                    true
                }
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            cover.visibility = if (grid.compact) GONE else VISIBLE
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(grid.cardHeight, MeasureSpec.EXACTLY))
        }

        fun bind(item: BrowserTab) = with(ui) {
            if (::tab.isInitialized && tab.id != item.id) {
                cancelLongPress()
                swiping = false
                animate().cancel()
                translationX = 0f
                alpha = 1f
            }
            tab = item
            val selected = host.store.selectedId == item.id
            if (background == null || selected != highlighted) {
                highlighted = selected
                background = if (selected) rounded(surface, 21, accent, 2) else rounded(surface, 21)
                title.setTextColor(if (selected) accent else ink)
                title.isSelected = selected
            }
            val bitmap = if (item.incognito) null else host.preview(item)
            if ((preview.drawable as? BitmapDrawable)?.bitmap !== bitmap) {
                if (bitmap == null) preview.setImageDrawable(null) else preview.setImageBitmap(bitmap)
            }
            placeholder.visibility = if (bitmap == null) VISIBLE else GONE
            hills.visibility = placeholder.visibility
            // GridView may rebind the first card for measurement. Tabs are mutable.
            if (boundUrl != item.url) {
                boundUrl = item.url
                val site = BrowserSearch.display(item.url)
                domain.text = site
                styleSiteBadge(badge, site, 16)
                hills.setColorFilter(badge.currentTextColor)
                wash.colors = intArrayOf(base, (badge.currentTextColor and 0xffffff) or 0x18000000)
            }
            val name = item.title.takeUnless { it.isBlank() || it == "New tab" } ?: domain.text
            if (title.text != name) title.text = name
            domain.visibility = if (domain.text == name) GONE else VISIBLE
            pin.visibility = if (item.pinned) VISIBLE else GONE
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (tab.incognito) return super.onTouchEvent(event)
            val dx = event.rawX - downX
            val dy = event.rawY - downY
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    animate().cancel()
                    translationX = 0f
                    alpha = 1f
                    longPressed = false
                    downX = event.rawX
                    downY = event.rawY
                    swiping = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!longPressed && !swiping && abs(dx) > slop && abs(dx) > 2 * abs(dy)) {
                        swiping = true
                        parent.requestDisallowInterceptTouchEvent(true)
                        val cancel = MotionEvent.obtain(event)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.onTouchEvent(cancel)
                        cancel.recycle()
                    }
                    if (swiping) {
                        translationX = dx
                        alpha = (1f - abs(dx) / width).coerceAtLeast(0.35f)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (swiping) {
                    swiping = false
                    if (event.actionMasked == MotionEvent.ACTION_UP && tab.swipedAway(dx, dy, width)) {
                        translationX = 0f
                        alpha = 1f
                        host.closeTab(tab)
                    } else {
                        animate().translationX(0f).alpha(1f).setDuration(140).start()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
