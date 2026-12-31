package dk.kildahl.cra.android

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

internal class BrowserUi(val context: Context, val dark: Boolean) {
    val ink = color(0x1c1c28, 0xf2f1fa)
    val muted = color(0x676978, 0xabaaba)
    val base = color(0xfafafd, 0x1a1a24)
    val surface = color(0xffffff, 0x252532)
    val soft = color(0xf1f1f6, 0x30303d)
    val accent = color(0x5943c5, 0xbfb1ff)
    val purple = color(0x5c45c9, 0x6e54de)
    val tint = color(0xeae6ff, 0x43395f)
    val rail = color(0xf0eff8, 0x201e2f)
    val line = color(0xe1e1e7, 0x393844)
    val danger = color(0xbc3942, 0xff999c)

    private fun color(day: Int, night: Int) = (if (dark) night else day) or Color.BLACK
    fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()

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

    private fun View.press(action: () -> Unit) {
        foreground = RippleDrawable(ColorStateList.valueOf(if (dark) 0x22ffffff else 0x135943c5), null, rounded(Color.WHITE, 24))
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

    fun primary(label: String, action: () -> Unit) = button(label, action).apply {
        setTextColor(Color.WHITE)
        background = rounded(purple, 28)
        val plus = context.getDrawable(R.drawable.ic_plus)!!.mutate().apply { setTint(Color.WHITE) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(plus, null, null, null)
        maxLines = 1
        compoundDrawablePadding = dp(4)
        setPadding(dp(13), 0, dp(17), 0)
        elevation = dp(3).toFloat()
        contentDescription = label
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
        addView(icon(res, null), lp(24, 24))
        addView(text(title, 16), lp(0, -2, 1f).apply { marginStart = dp(14) })
        addView(icon(R.drawable.ic_right, null, 17, muted), lp(20, 24))
        press(action)
    }

    var activeSheet: Dialog? = null
        private set

    fun sheet(title: String, content: View, keyboard: EditText? = null): Dialog {
        val dialog = Dialog(context, if (dark) android.R.style.Theme_Material_Dialog_NoActionBar else android.R.style.Theme_Material_Light_Dialog_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val grip = View(context).apply { background = rounded(muted, 3); alpha = .4f }
        val header = row().apply {
            addView(text(title, 20, ink, true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, lp(0, -2, 1f).apply { marginStart = dp(6) })
            if (keyboard != null) {
                addView(button(context.getString(R.string.cancel)) { dialog.dismiss() }.apply {
                    setTextColor(accent)
                }, lp(-2, 48))
            } else {
                addView(icon(R.drawable.ic_close, context.getString(R.string.close), 20) { dialog.dismiss() }, lp(48, 48))
            }
        }
        val panel = object : LinearLayout(context) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val short = MeasureSpec.getSize(heightSpec) < dp(194)
                val inline = short && keyboard != null
                grip.visibility = if (short) GONE else VISIBLE
                header.getChildAt(0).visibility = if (inline) GONE else VISIBLE
                header.visibility = if (short && !inline) GONE else VISIBLE
                orientation = if (inline) HORIZONTAL else VERTICAL
                header.layoutParams.width = if (inline) dp(64) else -1
                gravity = if (inline) Gravity.CENTER_VERTICAL else Gravity.TOP
                setPadding(dp(18), if (short) dp(4) else 0, dp(18), dp(if (short) 4 else 18))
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
        var startY = 0f
        header.setOnTouchListener { handle, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> startY = event.rawY
                MotionEvent.ACTION_MOVE -> panel.translationY = (event.rawY - startY).coerceAtLeast(0f)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (event.actionMasked == MotionEvent.ACTION_UP && panel.translationY == 0f) handle.performClick()
                    if (event.actionMasked == MotionEvent.ACTION_UP && panel.translationY > dp(60)) dialog.dismiss()
                    else panel.animate().translationY(0f).setDuration(150).start()
                }
            }
            true
        }
        dialog.setContentView(panel)
        dialog.setCanceledOnTouchOutside(true)
        val window = dialog.window!!
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setGravity(Gravity.BOTTOM)
        window.setDimAmount(.4f)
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
        window.setLayout(-1, -2)
        if (keyboard != null) keyboard.post {
            if (dialog.isShowing) context.getSystemService(InputMethodManager::class.java)?.showSoftInput(keyboard, InputMethodManager.SHOW_IMPLICIT)
        }
        return dialog
    }
}
