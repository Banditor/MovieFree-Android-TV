package local.cinejoytv.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView

internal class CatalogPointer(private val web: WebView) : View(web.context) {
    private val density = resources.displayMetrics.density
    private val margin = 15f * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
    private val arrow = Path().apply {
        moveTo(0f, 0f)
        lineTo(0f, 23f)
        lineTo(6.1f, 17.7f)
        lineTo(10.5f, 26f)
        lineTo(14f, 24f)
        lineTo(9.7f, 16f)
        lineTo(17.5f, 15.4f)
        close()
    }
    private var x = -1f
    private var y = -1f
    private var held = KeyEvent.KEYCODE_UNKNOWN
    private var started = 0L
    private var lastWheel = 0L
    private val repeat = object : Runnable {
        override fun run() {
            if (held == KeyEvent.KEYCODE_UNKNOWN || visibility != VISIBLE || !hasWindowFocus()) return
            move(held, if (SystemClock.uptimeMillis() - started > 700) 15f else 9f)
            postDelayed(this, 20)
        }
    }

    init {
        isFocusable = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    fun show(active: Boolean) {
        if (!active) stop()
        visibility = if (active) VISIBLE else GONE
    }

    fun stop() {
        held = KeyEvent.KEYCODE_UNKNOWN
        removeCallbacks(repeat)
    }

    fun handle(event: KeyEvent, direction: Boolean, select: Boolean): Boolean {
        if (visibility != VISIBLE || width == 0 || (!direction && !select)) return false
        if (select) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) click()
        } else if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            stop()
            held = event.keyCode
            started = SystemClock.uptimeMillis()
            move(held, 23f)
            postDelayed(repeat, 190)
        } else if (event.action == KeyEvent.ACTION_UP && event.keyCode == held) stop()
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        x = if (oldw > 0 && x >= 0f) x * w / oldw else w / 2f
        y = if (oldh > 0 && y >= 0f) y * h / oldh else h / 2f
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(density, density)
        paint.style = Paint.Style.STROKE
        paint.color = Color.BLACK
        paint.strokeWidth = 3.3f
        canvas.drawPath(arrow, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawPath(arrow, paint)
        canvas.restore()
    }

    private fun move(key: Int, distance: Float) {
        if (width <= 2 * margin || height <= 2 * margin) return
        val delta = distance * density
        val dx = when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -delta
            KeyEvent.KEYCODE_DPAD_RIGHT -> delta
            else -> 0f
        }
        val dy = when (key) {
            KeyEvent.KEYCODE_DPAD_UP -> -delta
            KeyEvent.KEYCODE_DPAD_DOWN -> delta
            else -> 0f
        }
        val targetX = x + dx
        val targetY = y + dy
        x = targetX.coerceIn(margin, width - margin)
        y = targetY.coerceIn(margin, height - margin)
        val now = SystemClock.uptimeMillis()
        if ((targetX != x || targetY != y) && now - lastWheel >= 75L) {
            lastWheel = now
            mouseEvent(MotionEvent.ACTION_SCROLL, (targetX - x).sign(), (y - targetY).sign())
        } else if (targetX == x && targetY == y) mouseEvent(MotionEvent.ACTION_HOVER_MOVE)
        invalidate()
    }

    private fun Float.sign() = Math.signum(this) * 1.6f

    private fun mouseEvent(action: Int, horizontal: Float = 0f, vertical: Float = 0f) {
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val coordinates = MotionEvent.PointerCoords().apply {
            x = this@CatalogPointer.x
            y = this@CatalogPointer.y
            setAxisValue(MotionEvent.AXIS_HSCROLL, horizontal)
            setAxisValue(MotionEvent.AXIS_VSCROLL, vertical)
        }
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(
            now, now, action, 1, arrayOf(properties), arrayOf(coordinates),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        web.dispatchGenericMotionEvent(event)
        event.recycle()
    }

    private fun click() {
        web.requestFocus()
        web.tapAt(x, y)
    }
}

internal fun WebView.tapAt(x: Float, y: Float) {
    val now = SystemClock.uptimeMillis()
    for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
        val event = MotionEvent.obtain(now, now, action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        dispatchTouchEvent(event)
        event.recycle()
    }
}
