package dk.kildahl.cra.android

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.text.TextUtils
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView

internal fun MainActivity.buildHomeSurface(): View = with(ui) {
    val config = resources.configuration
    val width = config.screenWidthDp
    val inset = ((width - 560) / 2).coerceAtLeast(0) + 20
    val compact = config.screenHeightDp < 500
    val tabs = if (isPrivate) emptyList() else activeTabs
    val pinned = tabs.filter { it.pinned }.distinctBy { it.url }
    val selected = store.selected
    // Promote the page we just left only if the visit is still in history.
    val recent = if (isPrivate) emptyList() else {
        val used = pinned.mapTo(HashSet()) { it.url }
        val current = store.history.firstOrNull { it.url == selected?.url }
        (listOfNotNull(current).asSequence() + store.history.asSequence()).filter {
            (it.url.startsWith("https://") || it.url.startsWith("http://")) && used.add(it.url)
        }.take(3).toList()
    }
    val fresh = pinned.isEmpty() && recent.isEmpty() && !isPrivate
    val skyHeight = when {
        compact -> 174
        fresh -> minOf((config.screenHeightDp * .58f).toInt(), config.screenHeightDp - 300, 620)
        else -> (width * .68f).toInt().coerceIn(218, 276)
    }
    val content = column().apply {
        clipChildren = false
        addView(homeSky(skyHeight, fresh), lp(-1, skyHeight))
        addView(row().apply {
            background = rounded(surface, 32, if (dark) line else 0x13493c87)
            elevation = dp(7).toFloat()
            if (Build.VERSION.SDK_INT >= 28) outlineSpotShadowColor = 0xff454078.toInt()
            setPadding(dp(18), 0, dp(6), 0)
            addView(icon(R.drawable.ic_search, null, 23, accent), lp(24, 24))
            addView(text(getString(R.string.search_or_enter_address), 16, muted).single(), lp(0, -2, 1f).apply {
                marginStart = dp(12)
                marginEnd = dp(6)
            })
            addView(View(context).apply { setBackgroundColor(line) }, lp(1, 22))
            addView(icon(R.drawable.ic_identify, getString(R.string.identify), 24, accent) {
                showIdentify()
            }, lp(50, 50))
            press { showSearch() }
        }, lp(-1, 60).apply { setMargins(dp(inset), -dp(32), dp(inset), 0) })
        if (isPrivate) {
            addView(privateMessage())
        } else {
            val spacing = if (compact) 14 else if (fresh) 36 else 22
            addView(homeShortcuts(), lp().apply {
                setMargins(dp(inset - 10), dp(spacing), dp(inset - 10), dp(8))
            })
            if (pinned.isNotEmpty()) {
                addView(homeHeading(R.string.home_pinned, inset))
                addView(pinnedPages(pinned, inset))
            }
            if (recent.isNotEmpty()) {
                addView(homeHeading(R.string.home_continue, inset))
                val list = column().apply { background = rounded(surface, 22) }
                recent.forEachIndexed { index, visit ->
                    val tab = selected?.takeIf { it.url == visit.url } ?: tabs.firstOrNull { it.url == visit.url }
                    if (index > 0) list.addView(View(context).apply { setBackgroundColor(line) },
                        lp().apply { height = 1; marginStart = dp(70); marginEnd = dp(14) })
                    list.addView(recentPage(visit, tab))
                }
                addView(list, lp().apply { setMargins(dp(inset), 0, dp(inset), dp(18)) })
            }
        }
    }
    ScrollView(context).apply {
        setBackgroundColor(base)
        isVerticalScrollBarEnabled = false
        addView(content)
    }
}

private fun MainActivity.homeSky(heightDp: Int, fresh: Boolean): View = with(ui) {
    val color = if (dark) Color.WHITE else 0xff252642.toInt()
    val glass = if (dark) 0x40232545 else 0x63ffffff
    val width = resources.configuration.screenWidthDp
    val inlineTitle = heightDp < 210 && width >= 720
    val imageHeight = minOf(heightDp, (width * .78f).toInt())
    val extension = heightDp - imageHeight
    val mist = if (dark) 0xff444977.toInt() else 0xffc0d4f6.toInt()
    FrameLayout(context).apply {
        if (extension > 0) addView(View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(if (dark) 0xff161933.toInt() else 0xff9cbceb.toInt(), mist))
        }, -1, dp(extension) + 1)
        val scene = FrameLayout(context).apply {
            addView(ImageView(context).apply {
                setImageResource(R.drawable.home_landscape)
                scaleType = ImageView.ScaleType.CENTER_CROP
                if (dark) foreground = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    if (isPrivate) intArrayOf(0xe31a173e.toInt(), 0x9f362465.toInt(), 0xb117142e.toInt())
                    else intArrayOf(0xc0131941.toInt(), 0x862b255b.toInt(), 0x9d1a183c.toInt()))
            }, -1, -1)
            if (extension > 0) addView(View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(mist, mist and 0xffffff))
            }, -1, dp(60))
            addView(View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(base and 0xffffff, base))
            }, FrameLayout.LayoutParams(-1, dp(56), Gravity.BOTTOM))
        }
        addView(scene, FrameLayout.LayoutParams(-1, dp(imageHeight), Gravity.BOTTOM))
        val space = row().apply {
            background = InsetDrawable(rounded(glass, 20), 0, dp(6), 0, dp(6))
            setPadding(dp(12), 0, dp(12), 0)
            val symbol = if (isPrivate) R.drawable.ic_back else spaceIcon(store.spaces.indexOf(currentSpace))
            addView(icon(symbol, null, 17, color), lp(18, 18))
            val label = if (isPrivate) getString(R.string.home_regular) else spaceLabel(currentSpace)
            val available = if (isPrivate && !inlineTitle) width - 88 else (width - 168).coerceIn(90, 170)
            addView(text(label, 14, color, true).single().apply { maxWidth = dp(available) },
                lp(-2).apply { marginStart = dp(7) })
            if (!isPrivate) addView(icon(R.drawable.ic_down, null, 16, color), lp(16, 16).apply { marginStart = dp(5) })
            press { if (isPrivate) switchPrivacy() else showSpaces() }
        }
        addView(space, FrameLayout.LayoutParams(-2, dp(48), Gravity.START).apply {
            marginStart = dp(18)
            topMargin = statusInset + dp(4)
        })
        if (!isPrivate) {
            val mask = icon(R.drawable.ic_private, getString(R.string.private_tabs), 23, color) { switchPrivacy() }
            mask.background = InsetDrawable(rounded(glass, 20), dp(5))
            addView(mask, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END).apply {
                marginEnd = dp(13)
                topMargin = statusInset + dp(4)
            })
        }
        val wordmark = text(getString(if (isPrivate) R.string.home_private else R.string.app_name), color = color)
        addView(wordmark.apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = if (isPrivate) -.02f else -.045f
            val size = when {
                heightDp < 210 -> 25
                isPrivate || heightDp < 250 -> 30
                fresh -> 48
                else -> 38
            }
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, size.toFloat())
        }, FrameLayout.LayoutParams(-1, dp(64)).apply {
            topMargin = if (inlineTitle) statusInset else
                maxOf(statusInset + dp(48), dp((heightDp * .33f + extension * .35f).toInt() - 32))
        })
    }
}

private fun MainActivity.homeShortcuts(): View = with(ui) {
    column().apply {
        val config = resources.configuration
        val twoColumns = config.screenWidthDp / config.fontScale < 315
        var line = row().apply { gravity = Gravity.TOP }
        addView(line)
        fun shortcut(label: Int, glyph: Int, tile: Long, tone: Long, nightTile: Long, nightTone: Long) {
            if (twoColumns && line.childCount == 2) {
                line = row().apply { gravity = Gravity.TOP }
                addView(line, lp().apply { topMargin = dp(12) })
            }
            val symbol = icon(glyph, null, 24, (if (dark) nightTone else tone).toInt())
            symbol.background = rounded((if (dark) nightTile else tile).toInt(), 18)
            line.addView(column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(symbol, lp(49, 49))
                addView(text(getString(label), 14).apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                    minimumHeight = dp(22)
                    if (!twoColumns) {
                        maxLines = 1
                        setAutoSizeTextTypeUniformWithConfiguration(11, 14, 1, TypedValue.COMPLEX_UNIT_SP)
                    }
                }, lp().apply { topMargin = dp(6) })
                press { showLibrary(label) }
            }, lp(0, -2, 1f))
        }
        shortcut(R.string.bookmarks, R.drawable.ic_bookmark, 0xFFE8E4FF, 0xFF644AD3, 0xFF35315A, 0xFFBEB3ED)
        shortcut(R.string.reading_list, R.drawable.ic_book, 0xFFFFEAD6, 0xFFB45419, 0xFF49312C, 0xFFE0B79E)
        shortcut(R.string.history, R.drawable.ic_history, 0xFFD9F2E9, 0xFF15725F, 0xFF21383D, 0xFF9DC4BC)
        shortcut(R.string.archive, R.drawable.ic_archive, 0xFFDFEAFF, 0xFF365EB4, 0xFF293352, 0xFFABBCE0)
    }
}

private fun MainActivity.homeHeading(title: Int, inset: Int) = with(ui) {
    row().apply {
        setPadding(dp(inset + 2), dp(6), dp(inset), 0)
        minimumHeight = dp(54)
        addView(text(getString(title), 18, ink, true).apply {
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }, lp(0, -2, 1f))
        if (title == R.string.home_continue) addView(row().apply {
            minimumWidth = dp(56)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(text(getString(R.string.home_all), 14, accent, true))
            addView(icon(R.drawable.ic_right, null, 16, accent), lp(16, 16))
            press { showLibrary(R.string.history) }
        }, lp(-2, 48))
    }
}

private fun MainActivity.pinnedPages(pages: List<BrowserTab>, inset: Int): View = with(ui) {
    val strip = row()
    val width = resources.configuration.screenWidthDp - 2 * inset
    val card = when (pages.size) {
        1 -> width
        2 -> (width - 10) / 2
        else -> (width * .44f).toInt().coerceIn(144, 190)
    }
    for (tab in pages) {
        val site = BrowserSearch.display(tab.url)
        strip.addView(row().apply {
            background = rounded(surface, 18)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            minimumHeight = dp(60)
            addView(text("", 17, bold = true).apply {
                gravity = Gravity.CENTER
                styleSiteBadge(this, site, 12)
            }, lp(36, 36))
            addView(text(tab.title.ifBlank { site }, 14, ink, true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, lp(0, -2, 1f).apply { marginStart = dp(10) })
            press { selectTab(tab) }
        }, lp(card).apply { if (strip.childCount > 0) marginStart = dp(10) })
    }
    HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        setPadding(dp(inset), 0, dp(inset), 0)
        clipToPadding = false
        addView(strip)
    }
}

private fun MainActivity.recentPage(visit: HistoryEntry, tab: BrowserTab?): View = with(ui) {
    val site = BrowserSearch.display(visit.url)
    val now = System.currentTimeMillis()
    val age = if (now - visit.visitedAt < DateUtils.MINUTE_IN_MILLIS) getString(R.string.home_just_now)
        else DateUtils.getRelativeTimeSpanString(visit.visitedAt, now, DateUtils.MINUTE_IN_MILLIS)
    val bitmap = tab?.let { preview(it) }
    val thumbnail = if (bitmap != null) ImageView(context).apply {
        setImageBitmap(bitmap)
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = rounded(soft, 14)
        clipToOutline = true
    } else text("", 19, bold = true).apply {
        gravity = Gravity.CENTER
        styleSiteBadge(this, site, 14)
    }
    row().apply {
        setPadding(dp(13), dp(10), dp(15), dp(10))
        minimumHeight = dp(72)
        addView(thumbnail, lp(44, 44))
        addView(column().apply {
            addView(text(visit.title.ifBlank { site }, 16, ink, true).single())
            addView(text(getString(R.string.home_visit, site, age), 13, muted).single(), lp().apply { topMargin = dp(3) })
        }, lp(0, -2, 1f).apply { marginStart = dp(13); marginEnd = dp(8) })
        if (tab != null) addView(icon(R.drawable.ic_tabs, getString(R.string.switch_tab), 18, accent), lp(20, 20))
        else addView(icon(R.drawable.ic_ne, null, 17, muted), lp(20, 20))
        press { if (tab != null) selectTab(tab) else openSaved(visit.url) }
    }
}

private fun MainActivity.privateMessage(): View = with(ui) {
    column().apply {
        val compact = resources.configuration.run { screenHeightDp / fontScale < 560 }
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(if (compact) 24 else 40), dp(24), dp(24))
        if (!compact) addView(icon(R.drawable.ic_private, null, 36, accent).apply {
            background = rounded(tint, 22)
        }, lp(60, 60).apply { bottomMargin = dp(16) })
        addView(text(getString(R.string.home_private_title), 20, ink, true).apply { gravity = Gravity.CENTER }, lp())
        addView(text(getString(R.string.home_private_detail), 15, muted).apply {
            maxWidth = dp(364)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.28f)
        }, lp(-2).apply { topMargin = dp(8) })
    }
}

private fun TextView.single() = apply {
    setSingleLine()
    ellipsize = TextUtils.TruncateAt.END
}
