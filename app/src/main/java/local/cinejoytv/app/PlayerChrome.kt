package local.cinejoytv.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.BidiFormatter
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.Locale

internal enum class ChromeMode { HIDDEN, PEEK, ACTIONS, QUALITY, SOURCES }

internal class PlayerChrome(
    context: Context,
    private val onAction: (String) -> Unit,
) : FrameLayout(context) {
    private val heading = context.label("", 26f, bold = true).apply {
        gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val captions = ImageView(context)
    private val resolution = number("", 15f).apply {
        background = context.panel(0xFF32302E.toInt(), 7)
        setPadding(context.dp(10), context.dp(5), context.dp(10), context.dp(5))
    }
    private val rate = number("", 15f).apply {
        setTextColor(0xFFC2C0BD.toInt())
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val elapsed = number("", 20f).apply { gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL }
    private val duration = number("", 20f).apply { gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL }
    private val timeline = PlaybackTimeline(context)
    private val playback = playerButton("playback", "השהיה", R.drawable.tv_pause)
    private val quality = playerButton("quality", "איכות", R.drawable.tv_quality)
    private val next = playerButton("next", "הפרק הבא", R.drawable.tv_next)
    private val controls = LinearLayout(context)
    private val options = LinearLayout(context)
    private val optionsTitle = context.label("", 19f, bold = true)
    private val dropdown = LinearLayout(context)
    private val content = LinearLayout(context)
    private val notice = context.label("", 18f, bold = true)
    private var optionButtons = emptyList<Pair<String, Button>>()
    private var optionLabels = emptyList<Pair<String, String>>()
    private var selected = "playback"
    private var paused: Boolean? = null
    private var captionsOn: Boolean? = null
    var mode = ChromeMode.HIDDEN
        private set

    private val activeButtons: List<Pair<String, Button>>
        get() = if (dropdown.visibility == VISIBLE) optionButtons else
            listOf("playback" to playback, "quality" to quality, "next" to next)
                .filter { (_, button) -> button.visibility == VISIBLE }

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        val margin = context.dp(44)
        val metrics = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(captions, LinearLayout.LayoutParams(context.dp(27), context.dp(27)))
            addView(resolution, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                leftMargin = context.dp(12)
            })
            addView(rate, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                leftMargin = context.dp(12)
            })
        }
        val times = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            elapsed.minimumWidth = context.dp(70)
            duration.minimumWidth = context.dp(70)
            addView(elapsed, WRAP_CONTENT, WRAP_CONTENT)
            addView(timeline, LinearLayout.LayoutParams(0, context.dp(26), 1f).apply {
                leftMargin = context.dp(14)
                rightMargin = context.dp(14)
            })
            addView(duration, WRAP_CONTENT, WRAP_CONTENT)
        }
        val actions = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            playback.minimumWidth = context.dp(145)
            addView(playback, WRAP_CONTENT, context.dp(46))
            addView(metrics, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
                leftMargin = context.dp(18)
                rightMargin = context.dp(16)
            })
            addView(next, LinearLayout.LayoutParams(WRAP_CONTENT, context.dp(46)).apply {
                rightMargin = context.dp(12)
            })
            addView(quality, WRAP_CONTENT, context.dp(46))
        }
        controls.apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, 0xDA0E0E0E.toInt(), 0xFF090909.toInt()),
            )
            setPadding(margin, context.dp(39), margin, context.dp(26))
            addView(heading, MATCH_PARENT, WRAP_CONTENT)
            addView(times, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = context.dp(7)
            })
            addView(actions, LinearLayout.LayoutParams(MATCH_PARENT, context.dp(46)).apply {
                topMargin = context.dp(9)
            })
        }

        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val limit = minOf(context.dp(332), this@PlayerChrome.height / 2)
                val height = if (limit > 0) MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST) else heightMeasureSpec
                super.onMeasure(widthMeasureSpec, height)
            }
        }.apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            addView(options)
        }
        options.orientation = LinearLayout.VERTICAL
        dropdown.apply {
            visibility = GONE
            layoutDirection = LAYOUT_DIRECTION_RTL
            orientation = LinearLayout.VERTICAL
            background = context.panel(0xF51B1A19.toInt(), 16)
            setPadding(context.dp(9), context.dp(9), context.dp(9), context.dp(9))
            optionsTitle.setPaddingRelative(context.dp(11), context.dp(5), context.dp(11), context.dp(9))
            addView(optionsTitle, MATCH_PARENT, WRAP_CONTENT)
            addView(scroll, MATCH_PARENT, WRAP_CONTENT)
        }
        content.apply {
            visibility = GONE
            orientation = LinearLayout.VERTICAL
            addView(dropdown, LinearLayout.LayoutParams(context.dp(254), WRAP_CONTENT).apply {
                gravity = Gravity.RIGHT
                rightMargin = margin
            })
            addView(controls, MATCH_PARENT, WRAP_CONTENT)
        }
        place(content, MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM)
        notice.apply {
            visibility = GONE
            background = context.panel(0xF51B1A19.toInt(), 12)
            setPadding(context.dp(16), context.dp(10), context.dp(16), context.dp(10))
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        }
        place(notice, WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.RIGHT) {
            topMargin = context.dp(27)
            rightMargin = margin
        }
    }

    fun show(mode: ChromeMode, choices: List<Pair<String, String>> = emptyList(), focus: String? = null) {
        val previous = this.mode
        this.mode = mode
        val popup = mode == ChromeMode.QUALITY || mode == ChromeMode.SOURCES
        if (popup && (previous != mode || choices != optionLabels)) {
            optionsTitle.text = if (mode == ChromeMode.QUALITY) "איכות ניגון" else "שרת צפייה"
            options.removeAllViews()
            optionLabels = choices
            optionButtons = choices.map { (id, title) ->
                val button = playerButton(id, title).apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                }
                options.addView(button, LinearLayout.LayoutParams(MATCH_PARENT, context.dp(42)).apply {
                    bottomMargin = context.dp(4)
                })
                id to button
            }
        }
        dropdown.visibility = if (popup) VISIBLE else GONE
        if (mode == ChromeMode.HIDDEN) {
            content.animate().cancel()
            content.visibility = GONE
            content.alpha = 1f
            content.translationY = 0f
            return
        }
        if (previous == ChromeMode.HIDDEN) {
            content.alpha = 0f
            content.translationY = context.dp(156).toFloat()
            content.visibility = VISIBLE
            content.animate().translationY(0f).alpha(1f)
                .setDuration(185).setInterpolator(DecelerateInterpolator(1.5f)).start()
        }
        if (focus != null || previous != mode) select(focus ?: if (mode == ChromeMode.PEEK) "playback" else selected)
    }

    fun move(delta: Int) {
        val buttons = activeButtons
        if (buttons.isEmpty()) return
        val index = buttons.indexOfFirst { it.first == selected }.coerceAtLeast(0)
        select(buttons[(index + delta).coerceIn(0, buttons.lastIndex)].first)
    }

    fun activate() {
        activeButtons.firstOrNull { it.first == selected }?.second?.performClick()
    }

    fun update(watch: WatchState, position: Double, speed: Double?, preview: Boolean) {
        val title = watch.title
        val detail = watch.media.episodeLabel
        heading.text = when {
            title.isBlank() -> detail ?: "Cinejoy"
            detail == null -> title
            else -> TextUtils.concat(title, "  ·  ", SpannableString(BidiFormatter.getInstance(false).unicodeWrap(detail)).apply {
                setSpan(RelativeSizeSpan(.65f), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(0xFFD2D0CC.toInt()), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            })
        }
        val decoded = watch.decodedQuality
        resolution.text = decoded
        resolution.visibility = if (decoded == "—") GONE else VISIBLE
        rate.text = speed?.let { String.format(Locale.ROOT, "↓ %.1f Mbps", it) }
        rate.visibility = if (speed == null) GONE else VISIBLE
        if (captionsOn != watch.captionsOn) {
            captionsOn = watch.captionsOn
            captions.setImageResource(if (watch.captionsOn) R.drawable.tv_captions_on else R.drawable.tv_captions_off)
            captions.imageTintList = ColorStateList.valueOf(if (watch.captionsOn) TvColor.accent else 0xFFC2C0BD.toInt())
            captions.contentDescription = if (watch.captionsOn) "כתוביות מופעלות" else "כתוביות כבויות"
        }
        elapsed.text = clock(position)
        elapsed.contentDescription = (if (preview) "זמן יעד " else "זמן נוכחי ") + elapsed.text
        elapsed.setTextColor(if (preview) TvColor.accent else TvColor.primary)
        duration.text = if (watch.duration > 0) clock(watch.duration) else "—"
        duration.contentDescription = "משך כולל " + duration.text
        timeline.update(if (watch.duration > 0) (position / watch.duration).coerceIn(0.0, 1.0).toFloat() else 0f, preview)
        if (paused != watch.paused) {
            paused = watch.paused
            playback.text = if (watch.paused) "המשך ניגון" else "השהיה"
            playback.setIcon(if (watch.paused) R.drawable.tv_play else R.drawable.tv_pause)
        }
        val nextHadFocus = next.hasFocus()
        next.visibility = if (watch.nextAvailable) VISIBLE else GONE
        if (nextHadFocus && !watch.nextAvailable) select("quality")
    }

    fun message(text: String?) {
        notice.text = text.orEmpty()
        notice.visibility = if (text == null) GONE else VISIBLE
    }

    private fun select(id: String) {
        val buttons = activeButtons
        val target = buttons.firstOrNull { it.first == id } ?: buttons.firstOrNull() ?: return
        selected = target.first
        target.second.requestFocus()
    }

    private fun number(value: String, size: Float) = context.label(value, size, bold = true).apply {
        fontFeatureSettings = "tnum"
        textDirection = TEXT_DIRECTION_LTR
        includeFontPadding = false
    }

    private fun playerButton(id: String, title: String, icon: Int = 0) = Button(context).apply {
        text = title
        textSize = 17f
        isAllCaps = false
        stateListAnimator = null
        minWidth = 0
        minHeight = 0
        includeFontPadding = false
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        layoutDirection = LAYOUT_DIRECTION_RTL
        textDirection = TEXT_DIRECTION_FIRST_STRONG
        gravity = Gravity.CENTER
        isFocusableInTouchMode = true
        setPaddingRelative(context.dp(14), 0, context.dp(14), 0)
        val focused = intArrayOf(android.R.attr.state_focused)
        setTextColor(ColorStateList(arrayOf(focused, intArrayOf()), intArrayOf(0xFF191613.toInt(), TvColor.primary)))
        background = StateListDrawable().apply {
            addState(focused, context.panel(TvColor.accent, 10))
            addState(intArrayOf(), context.panel(0xFF30302E.toInt(), 10))
        }
        if (icon != 0) setIcon(icon)
        setOnClickListener { onAction(id) }
        setOnFocusChangeListener { _, hasFocus -> if (hasFocus) selected = id }
    }

    private fun Button.setIcon(resource: Int) {
        val drawable = context.getDrawable(resource)?.mutate() ?: return
        drawable.setTintList(textColors)
        compoundDrawablePadding = context.dp(8)
        setCompoundDrawablesRelativeWithIntrinsicBounds(drawable, null, null, null)
    }
}

private class PlaybackTimeline(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val radius = context.dp(7).toFloat()
    private val thickness = context.dp(4).toFloat()
    private var fraction = 0f
    private var seeking = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun update(fraction: Float, seeking: Boolean) {
        if (this.fraction == fraction && this.seeking == seeking) return
        this.fraction = fraction
        this.seeking = seeking
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val center = height / 2f
        val corner = thickness / 2
        val start = radius
        val end = (width - radius).coerceAtLeast(start)
        val filled = start + (end - start) * fraction
        paint.color = 0xFF797673.toInt()
        canvas.drawRoundRect(start, center - corner, end, center + corner, corner, corner, paint)
        paint.color = TvColor.accent
        if (filled > start) canvas.drawRoundRect(start, center - corner, filled, center + corner, corner, corner, paint)
        if (seeking) canvas.drawCircle(filled, center, radius + thickness, paint)
        paint.color = if (seeking) 0xFF161310.toInt() else TvColor.primary
        canvas.drawCircle(filled, center, radius, paint)
    }
}
