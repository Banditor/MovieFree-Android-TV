package local.cinejoytv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class HebrewSubtitlesTest {
    private fun proxy(origin: String) = "https://subs2.wing.st/sub/" +
        Base64.getUrlEncoder().withoutPadding().encodeToString(origin.toByteArray(Charsets.UTF_8))

    @Test
    fun recoversAnOriginalHebrewSubRipWithoutChangingTheTimings() {
        val subtitle = "1\r\n00:00:20,000 --> 00:00:23,100\r\nזאת כתובית עברית לבדיקת הקידוד.\r\n"
        assertEquals(subtitle, decodeHebrewSubRip(subtitle.toByteArray(charset("windows-1255"))))
        assertEquals(subtitle, decodeHebrewSubRip(subtitle.toByteArray(Charsets.UTF_8)))
        assertNull(decodeHebrewSubRip(subtitle.replace('א', '\uFFFD').toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun resolvesOnlyPublicHebrewSubRipPathsOnTheExpectedProvider() {
        val origin = "https://mbpimages.chuaxin.com/movie_box/movie/srt/42/Demo.Heb.srt"
        assertEquals(origin, hebrewSubtitleOrigin(proxy(origin)).toString())
        assertNull(hebrewSubtitleOrigin(proxy(origin.replace("Demo.Heb", "Demo.English"))))
        assertNull(hebrewSubtitleOrigin(proxy(origin.replace("mbpimages.chuaxin.com", "private.example"))))
        assertNull(hebrewSubtitleOrigin(proxy(origin.replace("42/", "42/%2e%2e/"))))
        assertNull(hebrewSubtitleOrigin(proxy(origin).replace("subs2.wing.st", "other.example")))
    }
}
