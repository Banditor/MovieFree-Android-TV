package local.cinejoytv.app

import kotlin.math.abs

internal enum class PlaybackAdjustment { VOLUME, BRIGHTNESS }

internal class PlaybackSwipe(private val slop: Float) {
    private var side: PlaybackAdjustment? = null
    private var startX = 0f
    private var startY = 0f
    private var previousY = 0f
    var active = false
        private set

    fun begin(x: Float, y: Float, width: Int, height: Int, volumeAvailable: Boolean) {
        end()
        if (width <= 0 || height <= 0 || y / height !in 0.16f..0.80f) return
        val horizontal = x / width
        side = when {
            horizontal in 0f..0.38f && volumeAvailable -> PlaybackAdjustment.VOLUME
            horizontal in 0.62f..1f -> PlaybackAdjustment.BRIGHTNESS
            else -> null
        }
        startX = x
        startY = y
        previousY = y
    }

    fun move(x: Float, y: Float, height: Int): Pair<PlaybackAdjustment, Float>? {
        val adjustment = side ?: return null
        if (height <= 0) return null
        if (!active) {
            val horizontal = abs(x - startX)
            val vertical = abs(y - startY)
            if (horizontal > slop && horizontal >= vertical) {
                end()
                return null
            }
            if (vertical <= slop || vertical <= horizontal * 1.3f) return null
            active = true
        }
        val delta = (previousY - y) / (height * .6f)
        previousY = y
        return adjustment to delta
    }

    fun end() {
        side = null
        active = false
    }
}
