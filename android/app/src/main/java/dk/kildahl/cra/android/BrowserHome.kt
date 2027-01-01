package dk.kildahl.cra.android

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView

internal fun MainActivity.buildHomeSurface(): View = with(ui) {
    val width = resources.configuration.screenWidthDp
    val inset = ((width - 560) / 2).coerceAtLeast(0)
    val skyHeight = if (resources.configuration.screenHeightDp < 500) 200
        else (width * .74f).toInt().coerceIn(220, 300)
    val content = column().apply {
        clipChildren = false
        addView(homeSky(skyHeight), lp(-1, skyHeight))
        addView(row().apply {
            background = rounded(surface, 32, 0x10493C87)
            elevation = dp(6).toFloat()
            setPadding(dp(19), 0, dp(7), 0)
            addView(icon(R.drawable.ic_search, null, 24, accent), lp(24, 24))
            addView(text(getString(R.string.search_or_enter_address), 16, muted).single(), lp(0, -2, 1f).apply {
                marginStart = dp(13)
            })
            addView(icon(R.drawable.ic_identify, getString(R.string.identify), 25, accent) {
                showIdentify()
            }, lp(48, 48))
            homeAction(32) { showSearch() }
        }, lp(-1, 62).apply { setMargins(dp(inset + 21), -dp(34), dp(inset + 21), 0) })
        if (isPrivate) {
            addView(homeMessage(R.drawable.ic_private, R.string.home_private_title, R.string.home_private_detail))
        } else {
            addView(homeShortcuts(), lp().apply { setMargins(dp(inset + 12), dp(29), dp(inset + 12), dp(20)) })
            addView(homePages(), lp().apply { setMargins(dp(inset + 24), 0, dp(inset + 24), dp(14)) })
        }
    }
    ScrollView(context).apply {
        setBackgroundColor(base)
        isVerticalScrollBarEnabled = false
        addView(content)
    }
}

private fun MainActivity.homeSky(heightDp: Int): View = with(ui) {
    val color = if (dark || isPrivate) Color.WHITE else 0xFF272645.toInt()
    FrameLayout(context).apply {
        addView(ImageView(context).apply {
            setImageResource(R.drawable.home_landscape)
            scaleType = ImageView.ScaleType.CENTER_CROP
            if (isPrivate) foreground = ColorDrawable(0xA3170F41.toInt())
            else if (dark) foreground = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x990D0C2A.toInt(), 0x9224164A.toInt())
            )
        }, -1, -1)
        val space = row().apply {
            setPadding(dp(8), 0, dp(8), 0)
            val symbol = if (isPrivate) R.drawable.ic_back else when (store.spaces.indexOf(currentSpace)) {
                0 -> R.drawable.ic_home
                1 -> R.drawable.ic_work
                2 -> R.drawable.ic_spark
                else -> R.drawable.ic_layers
            }
            addView(icon(symbol, null, 18, color), lp(18, 18))
            val label = if (isPrivate) getString(R.string.home_regular) else spaceLabel(currentSpace)
            addView(text(label, 15, color, true).single().apply { maxWidth = dp(160) },
                lp(-2).apply { setMargins(dp(7), 0, dp(7), 0) })
            if (!isPrivate) addView(icon(R.drawable.ic_down, null, 16, color), lp(16, 16))
            homeAction(18) { if (isPrivate) switchPrivacy() else showSpaces() }
        }
        addView(space, FrameLayout.LayoutParams(-2, dp(48), Gravity.START).apply {
            marginStart = dp(18)
            marginEnd = dp(64)
            topMargin = statusInset + dp(3)
        })
        val target = if (isPrivate) R.string.regular_tabs else R.string.private_tabs
        val mask = icon(R.drawable.ic_private, getString(target), 25, color) { switchPrivacy() }
        addView(mask, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END).apply {
            marginEnd = dp(15)
            topMargin = statusInset + dp(3)
        })
        val wordmark = text(getString(if (isPrivate) R.string.home_private else R.string.app_name), 39, color, true)
        addView(wordmark.apply {
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = if (isPrivate) .015f else -.049f
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isPrivate || heightDp < 265) 31f else 39f)
        }, FrameLayout.LayoutParams(-1, dp(50)).apply { topMargin = maxOf(statusInset + dp(40), dp((heightDp * .36f).toInt() - 25)) })
    }
}

private fun MainActivity.homeShortcuts(): View = with(ui) {
    row().apply {
        fun shortcut(label: Int, glyph: Int, tile: Long, tone: Long, nightTile: Long, nightTone: Long) {
            val symbol = icon(glyph, null, 24, (if (dark) nightTone else tone).toInt())
            symbol.background = rounded((if (dark) nightTile else tile).toInt(), 18)
            addView(column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(symbol, lp(51, 51))
                addView(text(getString(label), 14).apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                    minimumHeight = dp(22)
                    if (resources.configuration.fontScale <= 1.1f) {
                        maxLines = 1
                        setAutoSizeTextTypeUniformWithConfiguration(11, 14, 1, TypedValue.COMPLEX_UNIT_SP)
                    }
                }, lp().apply { topMargin = dp(8) })
                homeAction(16) { showLibrary(label) }
            }, lp(0, -2, 1f))
        }
        shortcut(R.string.bookmarks, R.drawable.ic_bookmark, 0xFFE8E4FF, 0xFF644AD3, 0xFF35315A, 0xFFBEB3ED)
        shortcut(R.string.reading_list, R.drawable.ic_book, 0xFFFFEAD6, 0xFFB45419, 0xFF49312C, 0xFFE0B79E)
        shortcut(R.string.history, R.drawable.ic_history, 0xFFD9F2E9, 0xFF15725F, 0xFF21383D, 0xFF9DC4BC)
        shortcut(R.string.archive, R.drawable.ic_archive, 0xFFDFEAFF, 0xFF365EB4, 0xFF293352, 0xFFABBCE0)
    }
}

private fun MainActivity.homePages(): View = with(ui) {
    val tabs = activeTabs
    val used = HashSet<String>()
    val pinned = tabs.filter { it.pinned && used.add(it.url) }
    val recent = store.history.asSequence().filter {
        (it.url.startsWith("https://") || it.url.startsWith("http://")) && used.add(it.url)
    }.take(3).toList()
    column().apply {
        fun heading(title: Int) {
            addView(row().apply {
                addView(text(getString(title), 19, ink, true), lp(0, -2, 1f))
                if (title == R.string.home_continue) {
                    addView(row().apply {
                        minimumWidth = dp(56)
                        addView(text(getString(R.string.home_all), 14, muted))
                        addView(icon(R.drawable.ic_right, null, 16, muted), lp(16, 16))
                        homeAction(14) { showLibrary(R.string.history) }
                    }, lp(-2, 48))
                }
            }, lp(-1, 52).apply { topMargin = dp(6) })
        }
        fun entry(index: Int, url: String, title: String, tab: BrowserTab?, visitedAt: Long? = null) {
            if (index > 0) addView(View(context).apply { setBackgroundColor(line) },
                lp(-1, 1).apply { marginStart = dp(76) })
            val host = BrowserSearch.display(url)
            val detail = if (visitedAt == null) host else {
                val now = System.currentTimeMillis()
                val age = if (now - visitedAt < DateUtils.MINUTE_IN_MILLIS) getString(R.string.home_just_now)
                    else DateUtils.getRelativeTimeSpanString(visitedAt, now, DateUtils.MINUTE_IN_MILLIS)
                getString(R.string.home_visit, host, age)
            }
            val bitmap = tab?.let { preview(it) }
            val thumbnail = if (bitmap != null) ImageView(context).apply {
                setImageBitmap(bitmap)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(soft, 13)
                clipToOutline = true
            } else text(host.take(1).uppercase(), 22, accent, true).apply {
                gravity = Gravity.CENTER
                background = rounded(tint, 13)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(row().apply {
                minimumHeight = dp(76)
                addView(thumbnail, lp(62, 54))
                addView(column().apply {
                    addView(text(title.ifBlank { host }, 16, ink, true).single())
                    addView(text(detail, 13, muted).single(), lp().apply { topMargin = dp(4) })
                }, lp(0, -2, 1f).apply { setMargins(dp(14), 0, dp(14), 0) })
                addView(icon(R.drawable.ic_ne, null, 17, muted), lp(17, 17))
                homeAction(14) { if (tab != null) selectTab(tab) else openSaved(url) }
            })
        }
        if (pinned.isNotEmpty()) {
            heading(R.string.home_pinned)
            pinned.forEachIndexed { i, tab -> entry(i, tab.url, tab.title, tab) }
        }
        if (recent.isNotEmpty()) {
            heading(R.string.home_continue)
            recent.forEachIndexed { i, visit ->
                val open = tabs.firstOrNull { it.url == visit.url }
                entry(i, visit.url, visit.title, open, visit.visitedAt)
            }
        } else if (pinned.isEmpty()) {
            addView(homeMessage(R.drawable.ic_history, R.string.home_continue, R.string.home_empty))
        }
    }
}

private fun MainActivity.homeMessage(symbol: Int, title: Int, body: Int): View = with(ui) {
    column().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        val side = dp(if (isPrivate) 38 else 4)
        setPadding(side, dp(if (isPrivate) 48 else 28), side, dp(24))
        addView(icon(symbol, null, if (isPrivate) 44 else 30, if (isPrivate) ink else accent).apply {
            if (!isPrivate) background = rounded(tint, 24)
        }, lp(56, 56))
        addView(text(getString(title), 20, ink, true).apply { gravity = Gravity.CENTER },
            lp().apply { topMargin = dp(13) })
        addView(text(getString(body), 15, muted).apply {
            maxWidth = dp(364)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.3f)
        }, lp(-2).apply { topMargin = dp(6) })
    }
}

private fun TextView.single() = apply {
    setSingleLine()
    ellipsize = TextUtils.TruncateAt.END
}

private fun View.homeAction(radius: Int, action: () -> Unit) {
    val mask = GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = radius * resources.displayMetrics.density
    }
    foreground = RippleDrawable(ColorStateList.valueOf(0x209585CD), null, mask)
    isFocusable = true
    setOnClickListener { action() }
}
