package dk.kildahl.cra.android

import android.view.View
import android.webkit.WebView
import android.widget.TextView

internal class BrowserReader {
    private class Reading(var dark: Boolean, var size: Int = 19)

    private val pages = mutableMapOf<WebView, Reading>()
    private var script: String? = null

    fun isEnabled(view: WebView): Boolean = view in pages

    fun toggle(view: WebView, dark: Boolean) {
        if (pages.remove(view) == null) pages[view] = Reading(dark)
        applyStyle(view)
    }

    fun onPageStarted(view: WebView) = forget(view)

    fun forget(view: WebView) {
        pages.remove(view)
    }

    fun updateTheme(view: WebView, dark: Boolean) {
        val page = pages[view] ?: return
        if (page.dark == dark) return
        page.dark = dark
        applyStyle(view)
    }

    private fun applyStyle(view: WebView) {
        val source = script ?: view.resources.openRawResource(R.raw.reader).bufferedReader().use {
            it.readText().also { text -> script = text }
        }
        val page = pages[view]
        view.evaluateJavascript("($source)(${page?.size ?: 0}, ${page?.dark ?: false})", null)
    }

    fun controls(host: MainActivity): View = with(host.ui) {
        val view = requireNotNull(host.currentWebView)
        val page = pages.getValue(view)
        val smaller = button("A−") {}
        val larger = button("A+") {}

        fun updateButtons() {
            smaller.isEnabled = page.size > 15
            larger.isEnabled = page.size < 27
            for (button in listOf(smaller, larger)) {
                button.alpha = if (button.isEnabled) 1f else 0.4f
            }
        }

        fun TextView.configure(description: Int, step: Int) {
            contentDescription = host.getString(description)
            textSize = 17f
            setPadding(0, 0, 0, 0)
            setTextColor(accent)
            setOnClickListener {
                page.size = (page.size + step).coerceIn(15, 27)
                applyStyle(view)
                updateButtons()
            }
        }

        smaller.configure(R.string.reader_smaller, -2)
        larger.configure(R.string.reader_larger, 2)
        updateButtons()
        row().apply {
            setBackgroundColor(surface)
            setPadding(dp(18), 0, dp(18), 0)
            minimumHeight = dp(52)
            addView(button(host.getString(R.string.reader_exit)) { host.toggleReaderMode() }.apply {
                contentDescription = host.getString(R.string.exit_reader)
                textSize = 17f
                setTextColor(accent)
            }, lp(-2, 48))
            addView(text(host.getString(R.string.reader_mode), 14, ink, true).apply {
                setPadding(dp(8), 0, 0, 0)
            }, lp(0, -2, 1f))
            addView(smaller, lp(48, 48))
            addView(larger, lp(48, 48).apply { marginStart = dp(8) })
        }
    }
}
