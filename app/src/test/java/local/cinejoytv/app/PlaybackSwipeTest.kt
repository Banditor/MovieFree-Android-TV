package local.cinejoytv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSwipeTest {
    private val swipe = PlaybackSwipe(12f)

    @Test
    fun rightChangesBrightnessAndLeftChangesVolumeInEitherDirection() {
        swipe.begin(320f, 300f, 400, 700, volumeAvailable = true)
        assertNull(swipe.move(319f, 294f, 700))
        val brighter = checkNotNull(swipe.move(319f, 230f, 700))
        assertEquals(PlaybackAdjustment.BRIGHTNESS, brighter.first)
        assertTrue(brighter.second > 0f)
        assertTrue(checkNotNull(swipe.move(318f, 270f, 700)).second < 0f)

        swipe.begin(71f, 300f, 400, 700, volumeAvailable = true)
        val quieter = checkNotNull(swipe.move(72f, 370f, 700))
        assertEquals(PlaybackAdjustment.VOLUME, quieter.first)
        assertTrue(quieter.second < 0f)
        swipe.end()
        assertFalse(swipe.active)
    }

    @Test
    fun tapsHorizontalScrubsAndControlAreaDoNotActivateAdjustments() {
        swipe.begin(70f, 300f, 400, 700, volumeAvailable = true)
        assertNull(swipe.move(70f, 296f, 700))
        assertNull(swipe.move(160f, 296f, 700))
        assertNull(swipe.move(162f, 220f, 700))

        swipe.begin(320f, 650f, 400, 700, volumeAvailable = true)
        assertNull(swipe.move(320f, 450f, 700))
        swipe.begin(200f, 300f, 400, 700, volumeAvailable = true)
        assertNull(swipe.move(200f, 210f, 700))
        swipe.begin(70f, 300f, 400, 700, volumeAvailable = false)
        assertNull(swipe.move(70f, 200f, 700))
    }
}
