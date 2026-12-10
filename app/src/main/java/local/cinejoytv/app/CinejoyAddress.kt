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

internal class CinejoyAddress private constructor(val home: String, private val host: String) {
    private val canonicalHost = host.removePrefix("www.")
    private val hosts = setOf(canonicalHost, "www.$canonicalHost")
    val origins = hosts.map { "https://$it" }.toSet()

    fun contains(url: String): Boolean = httpsUri(url)?.host?.lowercase(Locale.ROOT) in hosts

    fun sameSite(other: CinejoyAddress) = canonicalHost == other.canonicalHost

    fun watchUrl(page: String): String {
        if (Media.from(page) == null) return home
        if (contains(page)) return page
        val path = httpsUri(page)?.path ?: return home
        return URI("https", host, path, null).toString()
    }

    companion object {
        private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
        private val entry = Regex("""^\s*[*+-]\s+(?:[^\[\r\n]*?)\[Cinejoy]\(\s*<?(https://[^\s)>]+)>?\s*\)""", RegexOption.IGNORE_CASE)
        private val heading = Regex("""^\s{0,3}(#{1,6})\s+(.*)$""")
        private val brand = Regex("""<title\b[^>]*>[^<]{0,140}\bcinejoy\b[^<]{0,140}</title\s*>""", RegexOption.IGNORE_CASE)

        fun parse(value: String): CinejoyAddress? {
            val uri = httpsUri(value) ?: return null
            val host = uri.host.lowercase(Locale.ROOT)
            val labels = host.removePrefix("www.").split('.')
            if (host.length > 253 || labels.size < 2 || labels.last().none(Char::isLetter) ||
                labels.any { !label.matches(it) } || uri.rawQuery != null || uri.rawFragment != null ||
                uri.rawPath.orEmpty() !in setOf("", "/")) return null
            return CinejoyAddress("https://$host/", host)
        }

        fun fromDirectory(markdown: String): CinejoyAddress? {
            val options = linkedMapOf<String, CinejoyAddress>()
            var depth = 0
            for (line in markdown.lineSequence()) {
                val section = heading.find(line)
                if (section != null) {
                    val level = section.groupValues[1].length
                    if (section.groupValues[2].contains("Stream Aggregators", true)) depth = level
                    else if (depth > 0 && level <= depth) depth = 0
                    continue
                }
                if (depth == 0) continue
                val url = entry.find(line)?.groupValues?.get(1) ?: continue
                val candidate = parse(url) ?: continue
                options.putIfAbsent(candidate.canonicalHost, candidate)
            }
            return options.values.singleOrNull()
        }

        fun isCinejoyPage(html: String) = brand.containsMatchIn(html)
    }
}
