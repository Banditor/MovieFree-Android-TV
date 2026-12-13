package local.cinejoytv.app

import android.app.Activity
import android.media.AudioManager
import android.os.Handler
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import kotlin.math.roundToInt

internal class MobilePlaybackGestures(
    private val activity: Activity,
    private val viewport: FrameLayout,
    private val timer: Handler,
) {
    private val audio = activity.getSystemService(AudioManager::class.java)
    private val swipe = PlaybackSwipe(maxOf(ViewConfiguration.get(activity).scaledTouchSlop, activity.dp(12)).toFloat())
    private val position = IntArray(2)
    private var originalBrightness: Float? = null
    private var level = 0f
    private var volumeMin = 0
    private var volumeRange = 0
    private var interrupted = false
    private val indicator = activity.label("", 17f, bold = true).apply {
        background = activity.panel(0xED20182C.toInt(), 24)
        setPadding(activity.dp(18), activity.dp(10), activity.dp(18), activity.dp(10))
        gravity = Gravity.CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val hideIndicator = Runnable { viewport.removeView(indicator) }

    fun consumes(event: MotionEvent, bounds: ClosedFloatingPointRange<Float>?, cancelWebTouch: () -> Unit): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            swipe.end()
            interrupted = false
        }
        val wasActive = swipe.active
        if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_UP) {
            swipe.end()
            return wasActive
        }
        if (bounds == null || event.pointerCount != 1 || interrupted) {
            if (wasActive) interrupted = true else swipe.end()
            return wasActive
        }
        val width = viewport.width - viewport.paddingLeft - viewport.paddingRight
        val height = viewport.height - viewport.paddingTop - viewport.paddingBottom
        val videoHeight = (height * (bounds.endInclusive - bounds.start)).roundToInt()
        viewport.getLocationInWindow(position)
        val x = event.x - position[0] - viewport.paddingLeft
        val y = event.y - position[1] - viewport.paddingTop - height * bounds.start
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            swipe.begin(x, y, width, videoHeight, audio?.isVolumeFixed == false)
        }
        if (event.actionMasked == MotionEvent.ACTION_MOVE) {
            val (adjustment, delta) = swipe.move(x, y, videoHeight) ?: return wasActive
            if (!wasActive) {
                cancelWebTouch()
                level = currentLevel(adjustment)
            }
            adjust(adjustment, delta)
            return true
        }
        return wasActive
    }

    private fun currentLevel(adjustment: PlaybackAdjustment): Float = when (adjustment) {
        PlaybackAdjustment.BRIGHTNESS -> {
            val brightness = activity.window.attributes.screenBrightness
            if (originalBrightness == null) originalBrightness = brightness
            if (brightness >= 0f) brightness else
                Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
        }
        PlaybackAdjustment.VOLUME -> {
            val manager = checkNotNull(audio)
            volumeMin = manager.getStreamMinVolume(AudioManager.STREAM_MUSIC)
            volumeRange = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) - volumeMin
            (manager.getStreamVolume(AudioManager.STREAM_MUSIC) - volumeMin).toFloat() / volumeRange.coerceAtLeast(1)
        }
    }

    private fun adjust(adjustment: PlaybackAdjustment, delta: Float) {
        val percentage = when (adjustment) {
            PlaybackAdjustment.BRIGHTNESS -> {
                level = (level + delta).coerceIn(.02f, 1f)
                setBrightness(level)
                (level * 100).roundToInt()
            }
            PlaybackAdjustment.VOLUME -> {
                level = (level + delta).coerceIn(0f, 1f)
                val manager = checkNotNull(audio)
                val requested = volumeMin + (level * volumeRange).roundToInt()
                if (manager.getStreamVolume(AudioManager.STREAM_MUSIC) != requested) {
                    runCatching { manager.setStreamVolume(AudioManager.STREAM_MUSIC, requested, 0) }
                }
                val actual = manager.getStreamVolume(AudioManager.STREAM_MUSIC) - volumeMin
                (actual * 100f / volumeRange.coerceAtLeast(1)).roundToInt()
            }
        }
        indicator.text = if (adjustment == PlaybackAdjustment.BRIGHTNESS) "בהירות $percentage%" else "עוצמת קול $percentage%"
        if (indicator.parent == null) viewport.place(indicator, WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER)
        timer.removeCallbacks(hideIndicator)
        timer.postDelayed(hideIndicator, 1250)
    }

    private fun setBrightness(value: Float) {
        val window = activity.window
        window.attributes = window.attributes.apply { screenBrightness = value }
    }

    fun reset() {
        swipe.end()
        timer.removeCallbacks(hideIndicator)
        hideIndicator.run()
        originalBrightness?.let(::setBrightness)
        originalBrightness = null
    }
}
