package dk.kildahl.cra.android

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

internal class BrowserUi(val context: Context, val dark: Boolean) {
    val ink = color(0x202138, 0xf3f2fd)
    val muted = color(0x63667c, 0xb1b3c9)
    val base = color(0xf6f7fc, 0x141524)
    val surface = color(0xffffff, 0x212336)
    val soft = color(0xedf0f8, 0x2c2e45)
    val accent = color(0x5141bf, 0xc3baff)
    val purple = color(0x5846ce, 0x6955d5)
    val tint = color(0xe9e6ff, 0x3c365f)
    val rail = color(0xeff0f9, 0x17182a)
    val line = color(0xdddfea, 0x393b51)
    val danger = color(0xb93142, 0xffa5a9)

    private fun color(day: Int, night: Int) = (if (dark) night else day) or Color.BLACK
    fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()

    fun spaceIcon(index: Int) = when (index) {
        0 -> R.drawable.ic_home
        1 -> R.drawable.ic_work
        2 -> R.drawable.ic_spark
        else -> R.drawable.ic_layers
    }

    private val siteInks = intArrayOf(accent, color(0x236988, 0x95d7ef), color(0x166858, 0x8ed6c1),
        color(0x944521, 0xffbe94), color(0x9a4163, 0xf6afc5), color(0x32599e, 0xaecaff))
    private val siteTiles = intArrayOf(tint, color(0xdff1fa, 0x213e51), color(0xdaf3eb, 0x203f40),
        color(0xffead7, 0x50352e), color(0xfbe4ed, 0x502f45), color(0xe1ebff, 0x273b60))

    fun styleSiteBadge(label: TextView, site: String, radius: Int) {
        val index = Math.floorMod(site.hashCode(), siteTiles.size)
        label.text = site.take(1).uppercase()
        label.setTextColor(siteInks[index])
        label.background = rounded(siteTiles[index], radius)
        label.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun lp(width: Int = -1, height: Int = -2, weight: Float = 0f) =
        LinearLayout.LayoutParams(if (width < 0) width else dp(width), if (height < 0) height else dp(height), weight)

    fun rounded(color: Int, radius: Int, stroke: Int = 0, strokeWidth: Int = 1) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(strokeWidth), stroke)
    }

    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun text(value: String, size: Int = 15, color: Int = ink, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun View.press(action: () -> Unit) {
        foreground = RippleDrawable(ColorStateList.valueOf(if (dark) 0x24ffffff else 0x1e5545c6), null, rounded(Color.WHITE, 24))
        isFocusable = true
        setOnClickListener { action() }
    }

    fun button(label: String, action: () -> Unit) = text(label, 15, ink, true).apply {
        gravity = Gravity.CENTER
        minWidth = dp(48)
        minHeight = dp(48)
        press(action)
    }

    fun icon(res: Int, description: String?, size: Int = 22, color: Int = ink, action: (() -> Unit)? = null) =
        ImageView(context).apply {
            val image = context.getDrawable(res)!!.mutate()
            setImageDrawable(LayerDrawable(arrayOf(image)).apply { setLayerSize(0, dp(size), dp(size)) })
            setColorFilter(color)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = description
            if (action != null) press(action)
        }

    fun primary(label: String, action: () -> Unit) = row().apply {
        gravity = Gravity.CENTER
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(color(0x6757de, 0x7867e6), purple, color(0x4835b5, 0x5540c5))).apply {
            cornerRadius = dp(28).toFloat()
        }
        addView(icon(R.drawable.ic_plus, null, 22, Color.WHITE), lp(22, 24))
        addView(text(label, 16, Color.WHITE, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setAutoSizeTextTypeUniformWithConfiguration(11, 16, 1, TypedValue.COMPLEX_UNIT_SP)
        }, lp(-2).apply { marginStart = dp(7) })
        setPadding(dp(11), 0, dp(15), 0)
        elevation = dp(4).toFloat()
        if (Build.VERSION.SDK_INT >= 28) outlineSpotShadowColor = purple
        contentDescription = label
        press(action)
    }

    fun field(hint: String) = EditText(context).apply {
        setSingleLine()
        setHint(hint)
        contentDescription = hint
        setTextColor(ink)
        setHintTextColor(muted)
        textSize = 16f
        background = rounded(soft, 26)
        setPadding(dp(16), 0, dp(14), 0)
        minHeight = dp(50)
    }

    fun actionRow(res: Int, title: String, action: () -> Unit) = row().apply {
        setPadding(dp(15), dp(3), dp(15), dp(3))
        minimumHeight = dp(54)
        addView(icon(res, null, 21), lp(24, 24))
        addView(text(title, 16), lp(0, -2, 1f).apply { marginStart = dp(14) })
        addView(icon(R.drawable.ic_right, null, 17, muted), lp(20, 24))
        press(action)
    }

    var activeSheet: Dialog? = null
        private set

    fun sheet(title: String, content: View, keyboard: EditText? = null): Dialog {
        val dialog = Dialog(context, if (dark) android.R.style.Theme_Material_Dialog_NoActionBar else android.R.style.Theme_Material_Light_Dialog_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val grip = View(context).apply { background = rounded(muted, 3); alpha = .36f }
        val header = row().apply {
            addView(text(title, 20, ink, true).apply {
                if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, lp(0, -2, 1f).apply { marginStart = dp(6) })
            if (keyboard != null) {
                addView(button(context.getString(R.string.cancel)) { dialog.dismiss() }.apply {
                    setTextColor(accent)
                }, lp(-2, 48))
            } else {
                addView(icon(R.drawable.ic_close, context.getString(R.string.close), 18, muted) {
                    dialog.dismiss()
                }.apply {
                    background = android.graphics.drawable.InsetDrawable(rounded(soft, 18), dp(7))
                }, lp(48, 48))
            }
        }
        val window = dialog.window!!
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        if (context is Activity && context.window.attributes.flags and secure != 0) window.addFlags(secure)
        fun sizeWindow(config: Configuration) {
            window.setLayout(if (config.screenWidthDp > 600) dp(600) else -1, -2)
        }
        val panel = object : LinearLayout(context) {
            private val slop = ViewConfiguration.get(context).scaledTouchSlop
            private var startY = 0f

            override fun onConfigurationChanged(newConfig: Configuration) {
                super.onConfigurationChanged(newConfig)
                sizeWindow(newConfig)
            }

            // Children get the first chance to handle the close button, fields and scrolling.
            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (header.visibility != VISIBLE || event.y > header.bottom) return false
                        animate().cancel()
                        startY = event.rawY - translationY
                    }
                    MotionEvent.ACTION_MOVE -> translationY = (event.rawY - startY - slop).coerceAtLeast(0f)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (event.actionMasked == MotionEvent.ACTION_UP && translationY > dp(56)) dialog.dismiss()
                        else animate().translationY(0f).setDuration(160).start()
                    }
                }
                return true
            }

            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val short = MeasureSpec.getSize(heightSpec) < dp(194)
                val inline = short && keyboard != null
                grip.visibility = if (short) GONE else VISIBLE
                header.getChildAt(0).visibility = if (inline) GONE else VISIBLE
                header.visibility = if (short && !inline) GONE else VISIBLE
                orientation = if (inline) HORIZONTAL else VERTICAL
                header.layoutParams.width = if (inline) dp(64) else -1
                gravity = if (inline) Gravity.CENTER_VERTICAL else Gravity.TOP
                val edge = dp(if (inline) 10 else 18)
                setPadding(edge, if (short) dp(4) else 0, edge, dp(if (short) 4 else 18))
                super.onMeasure(widthSpec, heightSpec)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            val r = dp(28).toFloat()
            background = rounded(base, 28).apply { cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        }
        panel.addView(grip, lp(36, 4).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(10)
            bottomMargin = dp(5)
        })
        panel.addView(header, lp().apply { bottomMargin = dp(8) })
        panel.addView(content, lp())
        dialog.setContentView(panel)
        dialog.setCanceledOnTouchOutside(true)
        window.setTitle(title)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setGravity(Gravity.BOTTOM)
        window.setDimAmount(if (dark) .56f else .32f)
        window.setWindowAnimations(android.R.style.Animation_InputMethod)
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            if (keyboard != null) WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE else WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(true)
        if (keyboard != null) keyboard.requestFocus()
        activeSheet?.dismiss()
        activeSheet = dialog
        dialog.setOnDismissListener { if (activeSheet === dialog) activeSheet = null }
        dialog.show()
        sizeWindow(context.resources.configuration)
        if (keyboard != null) keyboard.post {
            if (dialog.isShowing) context.getSystemService(InputMethodManager::class.java)?.showSoftInput(keyboard, InputMethodManager.SHOW_IMPLICIT)
        }
        return dialog
    }
}
