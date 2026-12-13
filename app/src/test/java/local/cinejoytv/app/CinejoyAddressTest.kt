package local.cinejoytv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinejoyAddressTest {
    @Test
    fun keepsLocalResourcesAndExternalAppLinksOutOfWebViewNavigation() {
        val address = CinejoyAddress.parse("https://cinejoy.example/")!!
        assertTrue(address.allowsNavigation("https://www.cinejoy.example/watch/movie/12", mainFrame = true))
        assertFalse(address.allowsNavigation("https://cdn.example/player", mainFrame = true))
        assertTrue(address.allowsNavigation("https://cdn.example/player", mainFrame = false))
        assertTrue(address.allowsNavigation("about:blank", mainFrame = false))
        assertTrue(address.allowsNavigation("blob:https://cdn.example/video", mainFrame = false))
        for (url in listOf("http://cinejoy.example/", "file:///local.txt", "content://documents/item", "intent://other-app")) {
            assertFalse(address.allowsNavigation(url, mainFrame = true))
            assertFalse(address.allowsNavigation(url, mainFrame = false))
        }
    }

    @Test
    fun readsTheNamedEntryFromTheAggregatorsSection() {
        val address = CinejoyAddress.fromDirectory(
            """
            ## Other Links
            * [Cinejoy](https://wrong.example/)
            ## ▷ Stream Aggregators
            * [Another player](https://other.example/)
            ## Standalone Sites
            * [Cinejoy](https://wrong.example/)
            ## ▷ Stream Aggregators
            * ⭐ **[Cinejoy](https://cinejoy-new.example/)** - 4K / Dual Audio
            ## Other Sites
            * [Cinejoy](https://unrelated.example/)
            """.trimIndent(),
        )!!
        assertEquals("https://cinejoy-new.example/", address.home)
        assertTrue(address.contains("https://www.cinejoy-new.example/watch/movie/12"))
        assertFalse(address.contains("https://cinejoy-new.example.evil.example/"))
        assertFalse(address.contains("https://cinejoy-new.example@evil.example/"))
    }

    @Test
    fun ignoresAmbiguousOrUnusableEntries() {
        val section = "## Stream Aggregators\n"
        assertNull(CinejoyAddress.fromDirectory(section + "* [Cinejoy Mirrors](https://example.com/)"))
        assertNull(CinejoyAddress.fromDirectory(section + "* [Cinejoy](https://127.0.0.1/)"))
        assertNull(CinejoyAddress.fromDirectory(section + "* [Cinejoy](https://example.com:444/)"))
        assertNull(CinejoyAddress.fromDirectory(section + "* [Cinejoy](https://one.example/)\n* [Cinejoy](https://two.example/)"))
    }

    @Test
    fun resumesRecognizedWatchRoutesOnTheRefreshedDomain() {
        val address = CinejoyAddress.parse("https://cinejoy-new.example/")!!
        assertEquals("https://cinejoy-new.example/watch/tv/12/2/3",
            address.watchUrl("https://cinejoy.pk/watch/tv/12/2/3?old-source=1"))
        assertEquals(address.home, address.watchUrl("https://cinejoy.pk/unrelated"))
        assertTrue(address.sameSite(CinejoyAddress.parse("https://www.cinejoy-new.example/")!!))
        assertTrue(CinejoyAddress.isCinejoyPage("<html><title>Cinejoy</title></html>"))
        assertFalse(CinejoyAddress.isCinejoyPage("<title>Access denied</title><p>Cinejoy</p>"))
    }
}
