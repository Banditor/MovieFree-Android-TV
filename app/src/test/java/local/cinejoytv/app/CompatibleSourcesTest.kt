package local.cinejoytv.app

import java.net.InetAddress
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class CompatibleSourcesTest {
    private val primary = CinejoyAddress.parse("https://cinejoy.example/")!!
    private val other = CinejoyAddress.parse("https://other.example/")!!
    private val directory = SourceDirectory(primary, listOf(other))
    private val seven = CinejoyAddress.parse("https://7movies.mn/")!!
    private val fly = CinejoyAddress.parse("https://flystream.net/")!!
    private val cat = CinejoyAddress.parse("https://catflix.mov/")!!

    @Test fun mapsOnlyKnownMovieAndEpisodeIdentifiers() {
        val movie = primary.home + "watch/movie/99"
        val episode = primary.home + "watch/tv/17/3/4"
        assertEquals(fly.home + "movie/99?play=1", fly.watchUrl(movie))
        assertEquals(fly.home + "tv/17?play=1&season=3&episode=4", fly.watchUrl(episode))
        assertEquals(episode, primary.watchUrl(fly.watchUrl(episode)))
        assertEquals(movie, primary.watchUrl(cat.home + "media/tmdb-movie-99-title"))
        assertEquals(cat.home + "media/tmdb-movie-99", cat.watchUrl(fly.watchUrl(movie)))
        val catEpisode = cat.home + "media/tmdb-tv-17/77680/1198665"
        assertEquals(catEpisode, cat.watchUrl(catEpisode + "?secret=test"))
        assertEquals("catflix/17/77680/1198665", Media.from(catEpisode)?.key)
        assertEquals(primary.home, primary.watchUrl(catEpisode))
        assertEquals(cat.home, cat.watchUrl(episode))
        assertNull(Media.from(cat.home + "media/tmdb-tv-17"))
        assertNull(Media.from(fly.home + "tv/17?season=not-a-number&episode=4"))
        assertNull(Media.from(other.home + "movie/99?play=1"))
        assertNull(Media.from(other.home + "media/tmdb-movie-99"))
    }

    @Test fun verifiesAdditionalCatalogsAndSkipsFailedSources() {
        val sources = SourceDirectory(primary, listOf(cat, fly, seven))
        val visited = mutableListOf<CinejoyAddress>()
        assertEquals(cat, chooseSource(sources, emptySet(), true) { site, _ ->
            visited.add(site)
            site == cat
        }?.site)
        assertEquals(listOf(primary, seven, fly, cat), visited)
        assertEquals(fly, chooseSource(sources, setOf(primary.home, seven.home), true) { _,_ -> true }?.site)
        for (site in listOf(fly, cat)) {
            val brand = if (site == fly) "Fly Stream FlyStream" else "Catflix"
            val doc = home.replace("Cinejoy", brand)
            val routes = if (site == fly) "\"/movie/[id]\" \"/tv/[id]\" \"/watchlist\""
                else "\"/media/[media]\" \"/media/[media]/[season]/[episode]\" \"/tv/watch/[media]\""
            assertTrue(PlayerContract.matches(false, site.catalog) { if (it.endsWith(".js")) routes else doc })
            assertFalse(PlayerContract.matches(false, site.catalog) { if (it == "/") doc else "Not available" })
        }
    }

    @Test fun recoversToSevenMoviesAndKeepsEpisodeIdentityAcrossCatalogs() {
        val sources = SourceDirectory(primary, listOf(other, seven))
        val visited = mutableListOf<String>()
        val found = chooseSource(sources, emptySet(), true) { site, _ ->
            visited.add(site.host)
            site.sevenMovies
        }!!
        assertEquals(listOf(primary.host, seven.host), visited)
        assertTrue(found.alternative)
        val page = primary.home + "watch/tv/99/2/3"
        val adapted = found.site.watchUrl(page + "?session=private")
        assertEquals("https://7movies.mn/tv/99/watch?season=2&episode=3", adapted)
        assertEquals(page, primary.watchUrl(adapted + "&private=1"))
        assertEquals(Media("99", 2, 3), Media.from(adapted))
        assertEquals(Media("99", 1, 1), Media.from(seven.home + "tv/99/watch"))
        assertNull(Media.from(adapted + "&season=9"))
        assertNull(Media.from(seven.home + "tv/99/watch?episode=bad"))
        assertNull(Media.from(other.home + "tv/99/watch?season=2&episode=3"))
        assertEquals("https://7movies.mn/movie/12/watch", seven.watchUrl(primary.home + "watch/movie/12"))
        assertEquals(Media("12"), Media.from(seven.home + "movie/12/watch"))
        assertFalse(seven.contains("https://embed.vidrift.net/embed2/play"))
        assertFalse(seven.contains("https://7movies.mn.bad.example/"))
    }

    @Test fun requiresSevenMoviesRoutesAndPlayer() {
        val html = mapOf(
            "/movie/550/watch" to "7Movies vidrift: /app/movie/%5Bid%5D/watch/page-",
            "/tv/66732/watch?season=1&episode=2" to
                "/app/tv/%5Bid%5D/watch/page- /tv/66732/watch?season=1&amp;episode=2",
            "/embed2/play" to listOf("video", "subtitleLangList", "qualityOptions", "serverPanel",
                "nextUpPlay", "introSkip", "playBtn").joinToString { "id=\"$it\"" },
        )
        assertTrue(PlayerContract.sevenMovies(html::getValue))
        for (path in html.keys) assertFalse(PlayerContract.sevenMovies { if (it == path) "" else html.getValue(it) })
    }
    private val home = """<title>Cinejoy</title><body data-sveltekit-preload-data="hover">
        import("/_app/immutable/entry/start.1234.js")
        import("/_app/immutable/entry/app.v2_1.js")"""
    private val routes = """["../nodes/3.aB-3.js","../nodes/4.xyz4.js"]
        {"/search":[1],"/movies":[2],"/series":[5],"/settings/player":[6],
        "/watch/movie/[id]":[3],"/watch/tv/[id]/[season]/[episode]":[4]}"""
    private val player = "respectStartTime get subtitles() get mp4Qualities() onSourceChange"
    private val pages = mapOf(
        "/" to home,
        "/_app/immutable/entry/app.v2_1.js" to routes,
        "/_app/immutable/nodes/3.aB-3.js" to player,
        "/_app/immutable/nodes/4.xyz4.js" to "$player get enableAutoNext() onNearEnd",
    )

    @Test fun confirmsBothPlayersBeforeAcceptingADifferentBrand() {
        val clone = pages + ("/" to home.replace("Cinejoy", "Other"))
        assertTrue(PlayerContract.matches(true, read = pages::getValue))
        assertTrue(PlayerContract.matches(false, read = clone::getValue))
        assertFalse(PlayerContract.matches(true, read = clone::getValue))
        for (missing in listOf("get subtitles()", "mp4Qualities", "enableAutoNext", "/settings/player",
            "/watch/movie/[id]", "/watch/tv/[id]/[season]/[episode]", "onSourceChange", "onNearEnd")) {
            assertFalse(missing, PlayerContract.matches(false) { clone.getValue(it).replace(missing, "") })
        }
    }

    @Test fun neverFollowsUrlsProvidedByAnUntrustedPage() {
        for (bad in listOf("<title>Cinejoy</title>", home.replace("/_app/immutable/entry/app", "https://other.example/_app/immutable/entry/app"),
            home.replace("app.v2_1", "app.../../file"), home.replace(".v2_1.js", ".v2_1.js?user=123"))) {
            assertFalse(PlayerContract.matches(true) { assertEquals("/", it); bad })
        }
    }

    @Test fun limitsFallbackToDirectoryRecommendationsAndRejectsMetadataLinks() {
        val listing = """
            ## Other Sites
            * 🌟 **[NotListed](https://wrong.example/)** - 4K
            ## ▷ Stream Aggregators
            * 🌟 **[Cinejoy](https://cinejoy.example/)** - 4K / Dual Audio / External Subs
            * 🌟 **[Other](https://other.example/)** or [2](https://www.other.example/) - 4K / [Status](https://bad.example/)
            * ⭐ **[Old](https://old.example)** - 1080p
            * [Unrated](https://low.example/) - 4K
            * 🌟 **[IP](https://127.0.0.1/)** - 4K
            * 🌟 **[LAN](https://unit.local/)** - 4K
            * 🌟 **[Lookalike](https://xn--e1awd7f.example/)** - 4K
            * 🌟 **[Unsafe](http://bad.example/)** - 4K
            ## Other
            * ⭐ **[Unknown](https://unrelated.example/)** - 4K
        """.trimIndent()
        val parsed = CinejoyAddress.directory(listing)
        assertEquals(primary.home, parsed.primary?.home)
        assertEquals(listOf(other.home), parsed.alternatives.map { it.home })
    }

    @Test fun prefersNewPrimaryAndSkipsAlternativeWhenDisabled() {
        val first = chooseSource(directory, emptySet(), true) { site, official ->
            assertTrue(official)
            site == primary
        }!!
        assertFalse(first.alternative)
        assertEquals(primary, first.site)
        assertNull(chooseSource(directory, emptySet(), false) { _, official -> assertTrue(official); false })
    }

    @Test fun recoversWhenMissingOrOfflineAndNeverSendsSessionData() {
        for (sources in listOf(directory, directory.copy(primary = null))) {
            val found = chooseSource(sources, emptySet(), true) { _, official -> !official }!!
            assertTrue(found.alternative)
            assertEquals(other, found.site)
            assertEquals("https://other.example/watch/tv/13/2/1",
                found.site.watchUrl("https://cinejoy.example/watch/tv/13/2/1?token=test#fragment"))
            assertEquals(other.home, found.site.watchUrl("https://cinejoy.example/search/private"))
            assertNull(chooseSource(sources, setOf(other.home, primary.home), true) { _, _ -> error("Repeated") })
            assertNull(chooseSource(sources, emptySet(), true) { _, _ -> false })
        }
    }

    @Test fun restrictsNativeStreamsAndDns() {
        for (url in listOf("http://cdn.example/", "https://cdn.example:444/", "https://name@cdn.example/",
            "https://localhost/", "https://[::1]/", "https://127.0.0.1/", "https://10.0.0.1/")) {
            assertFalse(url, allowedMediaUrl(url.toHttpUrl()))
        }
        assertTrue(allowedMediaUrl("https://cdn.example/video".toHttpUrl()))
        for (ip in listOf("10.0.0.1", "172.16.1.22", "192.168.0.1", "169.254.1.2", "100.64.0.1",
            "127.0.0.1", "0.0.0.0", "224.0.0.1", "::1")) {
            assertFalse(ip, publicIpv4(InetAddress.getByName(ip)))
        }
        assertTrue(publicIpv4(InetAddress.getByName("1.1.1.1")))
    }
}
