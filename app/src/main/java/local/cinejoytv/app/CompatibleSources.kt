package local.cinejoytv.app

import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal data class SourceChoice(val site: CinejoyAddress, val alternative: Boolean)

// Inspect public frontend metadata as text. Neither WebView nor a JS engine runs during discovery.
// Compatibility is independent from trust: only candidates from the configured directory are eligible.
internal object PlayerContract {
    fun sevenMovies(read: (String) -> String): Boolean {
        // Fixed catalog samples, independent of the user's history.
        val moviePage = read("/movie/550/watch")
        if ("7Movies" !in moviePage || "/app/movie/%5Bid%5D/watch/page-" !in moviePage ||
            "vidrift:" !in moviePage) return false
        val episodePage = read("/tv/66732/watch?season=1&episode=2")
        if ("/app/tv/%5Bid%5D/watch/page-" !in episodePage ||
            "/tv/66732/watch?season=1&amp;episode=2" !in episodePage) return false
        val player = read("/embed2/play")
        return listOf("video", "subtitleLangList", "qualityOptions", "serverPanel", "nextUpPlay",
            "introSkip", "playBtn").all { "id=\"" + it + "\"" in player }
    }

    private val app = Regex("""["'](/_app/immutable/entry/app\.[a-zA-Z0-9_-]{4,64}\.js)["']""")
    private val node = Regex("""["']\.\./nodes/([0-9]{1,4})\.([a-zA-Z0-9_-]{4,64})\.js["']""")
    private val movie = Regex(""""/watch/movie/\[id]":\[(\d{1,4})]""")
    private val episode = Regex(""""/watch/tv/\[id]/\[season]/\[episode]":\[(\d{1,4})]""")

    fun matches(primary: Boolean, catalog: Catalog? = null, read: (String) -> String): Boolean {
        val home = read("/")
        if (primary && !CinejoyAddress.isCinejoyPage(home)) return false
        if ("data-sveltekit-preload-data" !in home || "/_app/immutable/entry/start." !in home) return false
        val entry = app.find(home)?.groupValues?.get(1) ?: return false
        val routes = read(entry)
        if (catalog == Catalog.FLY) {
            if (!home.contains("Fly Stream", true) || "\"/movie/[id]\"" !in routes ||
                "\"/tv/[id]\"" !in routes || "\"/watchlist\"" !in routes) return false
            return listOf("/movie/550?play=1", "/tv/66732?play=1&season=1&episode=2").all { path ->
                val page = read(path)
                "FlyStream" in page && entry in page
            }
        }
        if (catalog == Catalog.CAT) {
            if (!home.contains("Catflix", true) || "\"/media/[media]\"" !in routes ||
                "\"/media/[media]/[season]/[episode]\"" !in routes || "\"/tv/watch/[media]\"" !in routes) return false
            return listOf("/media/tmdb-movie-550", "/media/tmdb-tv-66732").all { path ->
                val page = read(path)
                page.contains("Catflix", true) && entry in page
            }
        }
        if (listOf("\"/search\":", "\"/movies\":", "\"/series\":", "\"/settings/player\":")
                .any { it !in routes }) return false
        val movieId = movie.find(routes)?.groupValues?.get(1) ?: return false
        val episodeId = episode.find(routes)?.groupValues?.get(1) ?: return false
        if (movieId == episodeId) return false
        val nodes = node.findAll(routes).associate { it.groupValues[1] to it.groupValues[2] }
        for (id in listOf(movieId, episodeId)) {
            val hash = nodes[id] ?: return false
            val player = read("/_app/immutable/nodes/" + id + "." + hash + ".js")
            if (listOf("respectStartTime", "get subtitles()", "get mp4Qualities()", "onSourceChange")
                    .any { it !in player }) return false
            if (id == episodeId && ("get enableAutoNext()" !in player || "onNearEnd" !in player)) return false
        }
        return true
    }
}

internal fun chooseSource(
    directory: SourceDirectory,
    excluded: Set<String>,
    allowAlternatives: Boolean,
    check: (CinejoyAddress, Boolean) -> Boolean,
): SourceChoice? {
    val primary = directory.primary
    if (primary != null && primary.home !in excluded && check(primary, true)) return SourceChoice(primary, false)
    if (!allowAlternatives || Thread.currentThread().isInterrupted) return null
    val available = directory.alternatives.filter { site -> excluded.none { site.contains(it) } }
    for (catalog in Catalog.entries) {
        if (Thread.currentThread().isInterrupted) return null
        available.firstOrNull { it.catalog == catalog }?.let { if (check(it, false)) return SourceChoice(it, true) }
    }
    val candidates = available.filter { it.catalog == null }
    if (candidates.isEmpty()) return null
    // Bound parallelism and total elapsed time even if several sites are unavailable.
    val pool = Executors.newFixedThreadPool(4)
    return try {
        pool.invokeAny(candidates.map { candidate ->
            Callable {
                if (!check(candidate, false)) throw IOException("Incompatible player")
                SourceChoice(candidate, true)
            }
        }, 24, TimeUnit.SECONDS)
    } catch (_: ExecutionException) {
        null
    } catch (_: TimeoutException) {
        null
    } finally {
        pool.shutdownNow()
    }
}
