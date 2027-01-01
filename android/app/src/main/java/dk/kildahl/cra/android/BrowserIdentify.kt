package dk.kildahl.cra.android

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.widget.ImageView
import android.widget.ScrollView
import org.json.JSONArray
import kotlin.concurrent.thread

internal fun MainActivity.showIdentify(message: Int = R.string.identify_hint) = with(ui) {
    lateinit var dialog: Dialog
    val content = column().apply {
        setPadding(dp(6), 0, dp(6), 0)
        addView(text(getString(message), 15, if (message == R.string.identify_hint) ink else danger))
        addView(column().apply {
            background = rounded(surface, 21)
            addView(actionRow(R.drawable.ic_identify, getString(R.string.identify_camera)) {
                dialog.dismiss()
                takePhoto()
            })
            addView(actionRow(R.drawable.ic_photo, getString(R.string.identify_gallery)) {
                dialog.dismiss()
                pickPhoto(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "image/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                })
            })
        }, lp().apply { topMargin = dp(16); bottomMargin = dp(12) })
        addView(text(getString(R.string.identify_local), 14, muted))
    }
    dialog = sheet(getString(R.string.identify), ScrollView(context).apply { addView(content) })
}

internal fun MainActivity.identify(load: () -> Bitmap) = with(ui) {
    val content = column().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(6), 0, dp(6), 0)
    }
    val status = text(getString(R.string.identifying), 16, ink, true).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    content.addView(status, lp().apply { topMargin = dp(12); bottomMargin = dp(8) })
    val dialog = sheet(getString(R.string.identify), ScrollView(context).apply { addView(content) })
    val engine = preferences.lookupEngine ?: preferences.searchEngine
    thread(name = "CofoldIdentify") {
        val result = runCatching { ObjectClassifier.classify(applicationContext, load()) }.getOrNull()
        runOnUiThread {
            if (!dialog.isShowing || isDestroyed || isFinishing) return@runOnUiThread
            if (result != null) {
                val (image, matches) = result
                content.addView(ImageView(context).apply {
                    setImageBitmap(image)
                    background = rounded(soft, 20)
                    clipToOutline = true
                }, 0, lp(148, 148))
                status.setText(if (matches.isEmpty()) R.string.identify_uncertain else R.string.identify_matches)
                if (matches.isNotEmpty()) {
                    content.addView(text(getString(R.string.identify_search, getString(engine.label)), 14, muted),
                        lp().apply { bottomMargin = dp(12) })
                    for ((index, name) in matches.withIndex()) {
                        content.addView(actionRow(R.drawable.ic_search, name) {
                            dialog.dismiss()
                            navigate(engine.search(name), true)
                        }.apply { background = rounded(if (index == 0) tint else surface, 17) },
                            lp().apply { bottomMargin = dp(4) })
                    }
                }
            } else status.setText(R.string.identify_failed)
            content.addView(button(getString(R.string.identify_retry)) { showIdentify() }.apply {
                setTextColor(accent)
            })
        }
    }
    Unit
}

// Read only the visible pixels. This works for cross-origin and embedded images without
// fetching the source again, sharing a private URL or giving the page a native interface.
internal fun MainActivity.enableImageLookup(view: WebView) {
    var x = 0f
    var y = 0f
    // Observe the position only. WebView still handles all taps and accessibility clicks.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    view.setOnTouchListener { _, event ->
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            x = event.x / view.width
            y = event.y / view.height
        }
        false
    }
    view.setOnLongClickListener {
        if (view !== currentWebView) return@setOnLongClickListener false
        when (view.hitTestResult.type) {
            WebView.HitTestResult.IMAGE_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> Unit
            else -> return@setOnLongClickListener false
        }
        val page = view.url
        view.evaluateJavascript("""
            (() => {
                const {offsetLeft:l, offsetTop:t, width:w, height:h} = visualViewport;
                const image = document.elementFromPoint(l + $x*w, t + $y*h);
                if (!image || image.tagName !== 'IMG') return null;
                const r = image.getBoundingClientRect();
                return [(r.left-l)/w, (r.top-t)/h, (r.right-l)/w, (r.bottom-t)/h];
            })()
        """.trimIndent()) { value ->
            if (view !== currentWebView || page != view.url || !hasWindowFocus() || ui.activeSheet != null) {
                return@evaluateJavascript
            }
            val bounds = imageBounds(value, view.width, view.height)
            if (bounds == null) {
                showIdentify(R.string.identify_failed)
                return@evaluateJavascript
            }
            val size = ObjectClassifier.previewSize
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val scale = size / minOf(bounds.width(), bounds.height())
            val canvas = Canvas(bitmap)
            canvas.translate(size / 2f, size / 2f)
            canvas.scale(scale, scale)
            canvas.translate(-bounds.centerX() - view.scrollX, -bounds.centerY() - view.scrollY)
            view.draw(canvas)
            identify { bitmap }
        }
        true
    }
}

private fun imageBounds(value: String, width: Int, height: Int): RectF? = runCatching {
    val rect = JSONArray(value)
    fun coordinate(index: Int) = rect.getDouble(index).coerceIn(0.0, 1.0).toFloat()
    RectF(coordinate(0) * width, coordinate(1) * height, coordinate(2) * width, coordinate(3) * height)
        .takeIf { it.width() >= 1 && it.height() >= 1 }
}.getOrNull()
