package dk.kildahl.cra.android

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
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

internal class TabOverview(private val host: MainActivity) : LinearLayout(host) {
    private val ui get() = host.ui
    private val keyboard = host.getSystemService(InputMethodManager::class.java)
    private var privateMode = host.isPrivate
    private var dark = ui.dark
    private var spaceId = host.currentSpace.id
    private lateinit var header: LinearLayout
    private lateinit var footer: LinearLayout
    private lateinit var count: TextView
    private lateinit var chips: HorizontalScrollView
    private lateinit var searchBar: LinearLayout
    private lateinit var query: EditText
    private lateinit var grid: GridView
    private lateinit var empty: LinearLayout
    private lateinit var cards: Cards
    private var tabs = emptyList<BrowserTab>()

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
        count = text("", 15, muted)
        val heading = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(title, 28, bold = true).apply {
                letterSpacing = -0.03f
                maxLines = 1
                if (resources.configuration.screenWidthDp < 365 || privateMode) textSize = 23f
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp((resources.configuration.screenWidthDp - 180).coerceIn(138, 275))
            }, lp(-2))
            addView(count, lp(-2).apply { marginStart = dp(9) })
        }
        val regular = host.getString(R.string.regular_tabs)
        header = row().apply {
            setPadding(dp(22), dp(8), dp(13), dp(6))
            addView(heading, lp(0, -2, 1f))
            addView(icon(R.drawable.ic_search, host.getString(R.string.search_tabs)) {
                if (!consumeBack()) {
                    searchBar.visibility = VISIBLE
                    query.requestFocus()
                    query.post { keyboard?.showSoftInput(query, InputMethodManager.SHOW_IMPLICIT) }
                }
            }, lp(48, 48))
            val toggle = if (privateMode) icon(R.drawable.ic_tabs, regular, 23) { host.switchPrivacy() }
                else icon(R.drawable.ic_private, host.getString(R.string.private_tabs), 25) { host.switchPrivacy() }
            addView(toggle, lp(48, 48))
        }
        addView(header, lp())
        chips = HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            visibility = if (privateMode) GONE else VISIBLE
        }
        addView(chips, lp(-1, 62))
        query = field(host.getString(if (privateMode) R.string.search_tabs else R.string.overview_search)).apply {
            background = null
            setPadding(0, 0, 0, 0)
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (searchBar.visibility == VISIBLE) filterCards(true)
                }
            })
        }
        searchBar = row().apply {
            visibility = GONE
            background = rounded(surface, 26, accent, 2)
            addView(icon(R.drawable.ic_search, null, 19, muted), lp(46, 48))
            addView(query, lp(0, 48, 1f))
            addView(icon(R.drawable.ic_close, host.getString(R.string.overview_end_search), 18) {
                consumeBack()
            }, lp(48, 48))
        }
        addView(searchBar, lp(-1, 50).apply { setMargins(dp(18), 0, dp(18), dp(13)) })

        cards = Cards()
        empty = column().apply { gravity = Gravity.CENTER }
        grid = object : GridView(host) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                numColumns = max(2, (MeasureSpec.getSize(widthMeasureSpec) - dp(21)) / dp(174))
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            setPadding(dp(17), dp(4), dp(17), dp(18))
            horizontalSpacing = dp(13)
            verticalSpacing = dp(17)
            isVerticalScrollBarEnabled = false
            selector = ColorDrawable(Color.TRANSPARENT)
            adapter = cards
            emptyView = empty
        }
        addView(grid, lp(-1, 0, 1f))
        addView(empty, lp(-1, 0, 1f))
        footer = row().apply {
            setPadding(dp(12), dp(12), dp(12), dp(7))
            val left = if (privateMode) icon(R.drawable.ic_tabs, regular, 23) { host.switchPrivacy() }
                else icon(R.drawable.ic_archive, host.getString(R.string.archive), 23) {
                    host.showLibrary(R.string.archive)
                }
            addView(left, lp(60, 48))
            addView(View(host), lp(0, 0, 1f))
            val label = host.getString(if (privateMode) R.string.new_private_tab else R.string.new_tab)
            addView(primary(label) { host.showSearch(newTab = true) }.apply {
                minWidth = dp(154)
                maxWidth = dp((resources.configuration.screenWidthDp - 144).coerceIn(136, 200))
                setAutoSizeTextTypeUniformWithConfiguration(12, 16, 1, TypedValue.COMPLEX_UNIT_SP)
            }, lp(-2, 48))
            addView(View(host), lp(0, 0, 1f))
            addView(button(host.getString(R.string.done)) {
                if (!consumeBack()) host.hideTabs()
            }.apply {
                setPadding(0, 0, 0, 0)
                setTextColor(accent)
            }, lp(60, 48))
        }
        addView(footer, lp())
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val compact = searchBar.visibility == VISIBLE && height < ui.dp(350)
        header.visibility = if (compact) GONE else VISIBLE
        chips.visibility = if (compact || privateMode) GONE else VISIBLE
        footer.visibility = if (compact && height < ui.dp(240)) GONE else VISIBLE
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun consumeBack(resetCards: Boolean = true): Boolean {
        if (searchBar.visibility != VISIBLE) return false
        keyboard?.hideSoftInputFromWindow(query.windowToken, 0)
        query.clearFocus()
        searchBar.visibility = GONE
        if (query.text.isNotEmpty()) {
            query.text.clear()
            if (resetCards) filterCards(true)
        }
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
            count.text = java.text.NumberFormat.getIntegerInstance().format(tabs.size)
            count.tag = tabs.size
        }
        filterCards(changed)
    }

    private data class SpaceStrip(val selected: String, val padding: Int, val labels: List<Pair<String, String>>)

    private fun renderSpaces() = with(ui) {
        val pad = dp(if (resources.configuration.screenWidthDp < 360) 11 else 16)
        val state = SpaceStrip(spaceId, pad, host.store.spaces.map { it.id to host.spaceLabel(it) })
        if (chips.tag != state) {
            chips.tag = state
            chips.removeAllViews()
            chips.addView(buildSpaceStrip(state))
        }
        val index = state.labels.indexOfLast { it.first == spaceId }
        val chip = (chips.getChildAt(0) as LinearLayout).getChildAt(index) ?: return@with
        chip.post { chips.scrollTo(chip.left + (chip.width - chips.width) / 2, 0) }
    }

    private fun buildSpaceStrip(state: SpaceStrip) = with(ui) {
        val strip = row().apply { setPadding(dp(18), dp(1), dp(18), dp(13)) }
        val inset = dp(5)
        host.store.spaces.forEachIndexed { index, space ->
            val selected = space.id == spaceId
            val color = if (selected) Color.WHITE else ink
            val symbol = when (index) {
                0 -> R.drawable.ic_home
                1 -> R.drawable.ic_work
                2 -> R.drawable.ic_spark
                else -> R.drawable.ic_layers
            }
            val chip = row().apply {
                isSelected = selected
                background = InsetDrawable(rounded(if (selected) purple else surface, 22), 0, inset, 0, inset)
                setPadding(state.padding, 0, state.padding, 0)
                addView(icon(symbol, null, 16, color), lp(16, 16))
                addView(text(state.labels[index].second, 14, color, true).apply {
                    maxWidth = dp(116)
                    setSingleLine()
                    ellipsize = TextUtils.TruncateAt.END
                }, lp(-2).apply { marginStart = dp(6) })
                setOnClickListener { if (!selected) host.switchSpace(space) }
            }
            strip.addView(chip, lp(-2, 48).apply { marginEnd = dp(7) })
        }
        strip.addView(icon(R.drawable.ic_plus, host.getString(R.string.new_space), 20) {
            host.createSpace()
        }.apply { background = InsetDrawable(rounded(surface, 22), inset) }, lp(48, 48))
        strip
    }

    private fun filterCards(resetScroll: Boolean) = with(ui) {
        val term = query.text.toString().trim()
        cards.items = if (term.isEmpty()) tabs else tabs.filter {
            it.title.contains(term, true) || it.url.contains(term, true)
        }
        cards.notifyDataSetChanged()
        if (resetScroll) grid.setSelection(0)
        if (cards.items.isEmpty()) {
            val (symbol, label) = when {
                term.isNotEmpty() -> R.drawable.ic_search to R.string.overview_no_matches
                privateMode -> R.drawable.ic_private to R.string.overview_empty_private
                else -> R.drawable.ic_tabs to R.string.overview_empty
            }
            if (empty.tag == label) return@with
            empty.tag = label
            val hint = if (term.isEmpty()) R.string.overview_start else R.string.overview_other_words
            empty.removeAllViews()
            empty.addView(icon(symbol, null, 32, muted), lp(48, 48))
            empty.addView(text(host.getString(label), 17, bold = true), lp(-2))
            empty.addView(text(host.getString(hint), 14, muted).apply {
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
        private val badge = ui.text("", 12, Color.WHITE, true)
        private val pin = ui.icon(R.drawable.ic_pin, null, 17, ui.accent)
        private val title = ui.text("", 14, bold = true)
        private val domain = ui.text("", 13, ui.muted)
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

        init {
            with(ui) {
                orientation = VERTICAL
                clipToOutline = true
                elevation = dp(2).toFloat()
                foreground = RippleDrawable(ColorStateList.valueOf(0x21766EB3), null, rounded(Color.WHITE, 21))
                addView(row().apply {
                    setPadding(dp(12), 0, 0, 0)
                    badge.gravity = Gravity.CENTER
                    badge.includeFontPadding = false
                    addView(badge, lp(18, 18))
                    addView(pin, lp(18, 18))
                    title.setSingleLine()
                    title.ellipsize = TextUtils.TruncateAt.END
                    addView(title, lp(0, -2, 1f).apply { marginStart = dp(6) })
                    addView(icon(R.drawable.ic_close, host.getString(R.string.close_tab), 18) {
                        host.closeTab(tab)
                    }, lp(48, 48))
                }, lp(-1, 49))
                placeholder.gravity = Gravity.CENTER
                val symbol = if (privateMode) R.drawable.ic_private else R.drawable.ic_globe
                placeholder.addView(icon(symbol, null, 32, muted), lp(48, 48))
                domain.setSingleLine()
                domain.ellipsize = TextUtils.TruncateAt.MIDDLE
                placeholder.addView(domain, lp(-2).apply { setMargins(dp(8), 0, dp(8), 0) })
                preview.scaleType = ImageView.ScaleType.MATRIX
                addView(FrameLayout(host).apply {
                    background = rounded(soft, 17).apply {
                        val small = dp(4).toFloat()
                        val large = dp(17).toFloat()
                        cornerRadii = floatArrayOf(small, small, small, small, large, large, large, large)
                    }
                    clipToOutline = true
                    addView(placeholder)
                    addView(preview)
                }, lp(-1, 0, 1f).apply { setMargins(dp(4), 0, dp(4), dp(4)) })
                setOnClickListener { host.selectTab(tab) }
                setOnLongClickListener {
                    showActions(tab, title.text.toString())
                    true
                }
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val height = (MeasureSpec.getSize(widthMeasureSpec) * 1.38f).toInt().coerceAtMost(ui.dp(280))
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        }

        fun bind(item: BrowserTab) = with(ui) {
            if (::tab.isInitialized && tab.id != item.id) {
                animate().cancel()
                translationX = 0f
                alpha = 1f
            }
            tab = item
            val selected = host.store.selectedId == item.id
            if (background == null || selected != highlighted) {
                highlighted = selected
                background = if (selected) rounded(tint, 21, purple, 3) else rounded(surface, 21)
            }
            // GridView may bind the first card again just to measure it. The tab itself is mutable.
            if (boundUrl != item.url) {
                boundUrl = item.url
                val site = BrowserSearch.display(item.url)
                domain.text = site
                badge.text = site.take(1).uppercase()
                badge.background = rounded(Color.HSVToColor(floatArrayOf(
                    Math.floorMod(site.hashCode(), 360).toFloat(), 0.65f, 0.63f,
                )), 5)
            }
            val name = item.title.takeUnless { it.isBlank() || it == "New tab" } ?: domain.text
            if (title.text != name) title.text = name
            badge.visibility = if (item.pinned) GONE else VISIBLE
            pin.visibility = if (item.pinned) VISIBLE else GONE
            val bitmap = if (item.incognito) null else host.preview(item)
            if ((preview.drawable as? BitmapDrawable)?.bitmap !== bitmap) preview.setImageBitmap(bitmap)
            placeholder.visibility = if (bitmap == null) VISIBLE else GONE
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
                    downX = event.rawX
                    downY = event.rawY
                    swiping = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!swiping && abs(dx) > slop && abs(dx) > 2 * abs(dy)) {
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
                    if (event.actionMasked == MotionEvent.ACTION_UP && abs(dx) > ui.dp(86) && abs(dx) > abs(dy)) {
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
