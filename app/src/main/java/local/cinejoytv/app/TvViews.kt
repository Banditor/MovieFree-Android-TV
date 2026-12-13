package local.cinejoytv.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.roundToInt

internal object TvColor {
    val background = Color.rgb(12, 19, 25)
    val surface = Color.rgb(23, 36, 45)
    val raised = Color.rgb(36, 52, 63)
    val accent = Color.rgb(255, 204, 121)
    val primary = Color.rgb(245, 245, 238)
    val secondary = Color.rgb(188, 201, 202)
}

internal fun Context.dp(n: Int): Int = (resources.displayMetrics.density * n).roundToInt()

internal fun Context.panel(color: Int, radius: Int = 12, stroke: Int? = null) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        stroke?.let { setStroke(dp(2), it) }
    }

internal fun Context.focusSurface(primary: Boolean = false) = StateListDrawable().apply {
    addState(
        intArrayOf(android.R.attr.state_focused),
        panel(if (primary) TvColor.accent else TvColor.raised, stroke = if (primary) Color.WHITE else TvColor.accent),
    )
    addState(intArrayOf(), panel(if (primary) TvColor.accent else TvColor.surface))
}

internal fun tapSurface(background: Drawable): Drawable = if (BuildConfig.TOUCH_UI)
    RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), background, null) else background

internal fun Context.label(
    value: CharSequence, size: Float, color: Int = TvColor.primary, bold: Boolean = false,
) = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    gravity = Gravity.CENTER_VERTICAL or Gravity.START
    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
    if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}

internal fun Context.action(value: String, primary: Boolean = false, run: () -> Unit) =
    label(value, 17f, if (primary) TvColor.background else TvColor.primary, true).apply {
        id = View.generateViewId()
        background = tapSurface(focusSurface(primary))
        isFocusable = true
        isFocusableInTouchMode = !BuildConfig.TOUCH_UI
        isClickable = true
        minimumHeight = dp(if (BuildConfig.TOUCH_UI) 48 else 46)
        setPaddingRelative(dp(16), dp(8), dp(16), dp(8))
        gravity = Gravity.CENTER
        setOnClickListener { run() }
    }

internal fun Context.progressBar() = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
    max = 1000
    progressTintList = ColorStateList.valueOf(TvColor.accent)
    progressBackgroundTintList = ColorStateList.valueOf(TvColor.raised)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    layoutDirection = View.LAYOUT_DIRECTION_LTR
}

internal inline fun FrameLayout.place(
    view: View, width: Int, height: Int, gravity: Int, margins: FrameLayout.LayoutParams.() -> Unit = {},
) = addView(view, FrameLayout.LayoutParams(width, height, gravity).apply(margins))
