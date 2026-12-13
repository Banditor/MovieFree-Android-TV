package local.cinejoytv.app

import java.net.URI
import java.util.Locale

internal const val SITE_URL = "https://cinejoy.pk/"
internal const val DIRECTORY_URL = "https://raw.githubusercontent.com/wiki/fmhy/FMHY/Streaming.md"

internal fun httpsUri(value: String): URI? {
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    return uri.takeIf {
        it.scheme.equals("https", true) && it.host != null && it.rawUserInfo == null && it.port in setOf(-1, 443)
    }
}

internal data class SourceDirectory(val primary: CinejoyAddress?, val alternatives: List<CinejoyAddress>)

internal enum class Catalog(val domain: String, val label: String) {
    SEVEN("7movies.mn", "7Movies"), FLY("flystream.net", "FlyStream"), CAT("catflix.mov", "Catflix");

    companion object {
        fun forHost(host: String) = entries.firstOrNull { it.domain == host.lowercase(Locale.ROOT).removePrefix("www.") }
    }
}

internal class CinejoyAddress private constructor(val home: String, val host: String) {
    private val canonicalHost = host.removePrefix("www.")
    val catalog = Catalog.forHost(host)
    val sevenMovies = catalog == Catalog.SEVEN
    val pointerPlayer = catalog == Catalog.FLY || catalog == Catalog.CAT
    private val hosts = setOf(canonicalHost, "www.$canonicalHost")
    val origins = hosts.map { "https://$it" }.toSet()

    fun contains(url: String): Boolean = httpsUri(url)?.host?.lowercase(Locale.ROOT) in hosts

    fun allowsNavigation(url: String, mainFrame: Boolean): Boolean {
        if (mainFrame) return contains(url)
        return when (url.substringBefore(':').lowercase(Locale.ROOT)) {
            "https" -> httpsUri(url) != null
            "about" -> url in setOf("about:blank", "about:srcdoc")
            "blob", "data" -> true
            else -> false
        }
    }

    fun sameSite(other: CinejoyAddress) = canonicalHost == other.canonicalHost

    // Recreate only the catalog ID. URL parameters can contain account or session data.
    fun watchUrl(page: String): String {
        val media = Media.from(page) ?: return home
        if (media.catIds != null) return if (catalog == Catalog.CAT)
            home + "media/tmdb-tv-" + media.id + "/" + media.catIds else home
        if (catalog == Catalog.CAT) return if (media.season == null)
            home + "media/tmdb-movie-" + media.id else home
        if (catalog == Catalog.FLY) return if (media.season == null) home + "movie/" + media.id + "?play=1"
            else home + "tv/" + media.id + "?play=1&season=" + media.season + "&episode=" + media.episode
        if (!sevenMovies) return home + "watch/" + media.key
        return if (media.season == null) home + "movie/" + media.id + "/watch"
            else home + "tv/" + media.id + "/watch?season=" + media.season + "&episode=" + media.episode
    }

    companion object {
        private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
        private val entry = Regex("""^\s*[*+-]\s+(?:[^\[\r\n]*?)\[Cinejoy]\(\s*<?(https://[^\s)>]+)>?\s*\)""", RegexOption.IGNORE_CASE)
        private val heading = Regex("""^\s{0,3}(#{1,6})\s+(.*)$""")
        private val sectionName = Regex("""^(?:▷\s*)?Stream Aggregators$""", RegexOption.IGNORE_CASE)
        private val recommended = Regex("""^\s*[*+-]\s+(?:🌟|⭐)\uFE0F?\s+\*{0,2}\[""")
        private val link = Regex("""\[([^\[\]]{1,60})]\(<?(https://[^\s)>]+)>?\)""")
        private val brand = Regex("""<title\b[^>]*>[^<]{0,140}\bcinejoy\b[^<]{0,140}</title\s*>""", RegexOption.IGNORE_CASE)

        fun parse(value: String): CinejoyAddress? {
            val uri = httpsUri(value) ?: return null
            val host = uri.host.lowercase(Locale.ROOT)
            val labels = host.removePrefix("www.").split('.')
            if (host.length > 253 || labels.size < 2 || !labels.last().matches(Regex("[a-z]{2,63}")) ||
                labels.last() in setOf("localhost", "local", "internal", "home", "lan", "onion", "arpa") ||
                labels.any { it.startsWith("xn--") } ||
                labels.any { !label.matches(it) } || uri.rawQuery != null || uri.rawFragment != null ||
                uri.rawPath.orEmpty() !in setOf("", "/")) return null
            return CinejoyAddress("https://$host/", host)
        }

        fun fromDirectory(markdown: String): CinejoyAddress? = directory(markdown).primary

        fun directory(markdown: String): SourceDirectory {
            val options = linkedMapOf<String, CinejoyAddress>()
            val backups = linkedMapOf<String, CinejoyAddress>()
            var depth = 0
            for (line in markdown.lineSequence()) {
                if (line.length > 4096) continue
                val section = heading.find(line)
                if (section != null) {
                    val level = section.groupValues[1].length
                    if (sectionName.matches(section.groupValues[2].trim())) depth = level
                    else if (depth > 0 && level <= depth) depth = 0
                    continue
                }
                if (depth == 0) continue
                entry.find(line)?.groupValues?.get(1)?.let(::parse)?.let {
                    options.putIfAbsent(it.canonicalHost, it)
                }
                // Never follow the status, Discord, or other metadata links after the separator.
                if (!recommended.containsMatchIn(line) || !line.substringAfter(" - ", "").contains("4K", true)) continue
                for (match in link.findAll(line.substringBefore(" - "))) {
                    if (match.groupValues[1].contains("cinejoy", true)) continue
                    val other = parse(match.groupValues[2]) ?: continue
                    backups.putIfAbsent(other.canonicalHost, other)
                }
            }
            return SourceDirectory(options.values.singleOrNull(), backups.filterKeys { it !in options }.values
                .sortedBy { it.catalog?.ordinal ?: Int.MAX_VALUE }.take(32))
        }

        fun isCinejoyPage(html: String) = brand.containsMatchIn(html)
    }
}
