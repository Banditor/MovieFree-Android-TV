package local.cinejoytv.app

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal data class Media(val id: String, val season: Int? = null, val episode: Int? = null) {
    val key: String get() = if (season == null) "movie/$id" else "tv/$id/$season/$episode"
    val episodeLabel: String? get() = season?.let { "עונה $it · פרק $episode" }

    companion object {
        private val movie = Regex("/watch/movie/(\\d{1,12})/?")
        private val episode = Regex("/watch/(?:tv|series)/(\\d{1,12})/(\\d{1,3})/(\\d{1,4})/?")

        fun from(url: String): Media? {
            val uri = httpsUri(url) ?: return null
            movie.matchEntire(uri.path)?.let { return Media(it.groupValues[1]) }
            episode.matchEntire(uri.path)?.destructured?.let { (id, season, episode) ->
                return Media(id, season.toInt(), episode.toInt())
            }
            return null
        }
    }
}

internal enum class PlaybackPrompt(val action: String) { INTRO("intro"), NEXT("next") }

internal data class WatchState(
    val page: String,
    val media: Media,
    val player: String,
    val title: String,
    val poster: String,
    val position: Double,
    val duration: Double,
    val seekable: List<ClosedFloatingPointRange<Double>>,
    val paused: Boolean,
    val ended: Boolean,
    val hasPlayback: Boolean,
    val quality: String,
    val captionsOn: Boolean,
    val nextAvailable: Boolean,
    val prompt: PlaybackPrompt?,
    val dimension: Pair<Int, Int>,
) {
    val decodedQuality: String
        get() {
            val (width, height) = dimension
            if (!hasPlayback || width <= 0 || height <= 0) return "—"
            if (width in 3840..4096 && height in 1300..2160) {
                return if (height == 2160) "4K · 2160p" else "4K · $width×$height"
            }
            return if (height in standardHeights && width * 9 == height * 16) {
                height.toString() + "p"
            } else "$width×$height"
        }

    fun seekTarget(seconds: Double, forward: Boolean): Double? {
        if (!seconds.isFinite() || seekable.isEmpty()) return null
        if (seekable.any { seconds in it }) return seconds
        return if (forward) {
            seekable.firstOrNull { it.start > seconds }?.start ?: seekable.last().endInclusive
        } else {
            seekable.lastOrNull { it.endInclusive < seconds }?.endInclusive ?: seekable.first().start
        }
    }

    companion object {
        private val standardHeights = setOf(180, 240, 360, 480, 540, 720, 1080, 1440, 2160)

        fun read(page: String, message: JSONObject): WatchState? {
            val media = Media.from(page) ?: return null
            val player = message.optString("player").takeIf { it.length in 1..40 } ?: return null
            val position = message.optDouble("position").takeIf { it.isFinite() && it >= 0 } ?: 0.0
            val duration = message.optDouble("duration").takeIf { it.isFinite() && it > 0 } ?: 0.0
            val ranges = message.optJSONArray("seekable") ?: JSONArray()
            val seekable = (0 until minOf(ranges.length(), 32)).mapNotNull { i ->
                val range = ranges.optJSONArray(i) ?: return@mapNotNull null
                val start = range.optDouble(0)
                val end = range.optDouble(1)
                if (start.isFinite() && end.isFinite() && start in 0.0..end) start..end else null
            }.sortedBy { it.start }
            return WatchState(
                page, media, player,
                message.optString("title").take(200), message.optString("poster").take(1500),
                position, duration, seekable,
                message.optBoolean("paused", true), message.optBoolean("ended"),
                message.optBoolean("hasPlayback"), message.optString("quality").take(16),
                message.optBoolean("captionsOn"), message.optBoolean("nextAvailable"),
                PlaybackPrompt.entries.firstOrNull { it.action == message.optString("prompt") },
                message.optInt("width").coerceIn(0, 16384) to message.optInt("height").coerceIn(0, 16384),
            )
        }
    }
}

internal data class Recent(
    val page: String,
    val media: Media,
    val title: String,
    val poster: String,
    val position: Double,
    val duration: Double,
) {
    val finished get() = position == duration

    fun json() = JSONObject()
        .put("page", page).put("title", title).put("poster", poster)
        .put("position", position).put("duration", duration)

    companion object {
        fun read(value: JSONObject): Recent? {
            val page = value.optString("page")
            val media = Media.from(page) ?: return null
            val position = value.optDouble("position")
            val duration = value.optDouble("duration")
            if (!position.isFinite() || !duration.isFinite() || position !in 0.0..duration || duration <= 0) {
                return null
            }
            return Recent(page, media, value.optString("title"), value.optString("poster"), position, duration)
        }
    }
}

internal class RecentItems(private val prefs: SharedPreferences) {
    private val entries = read(RECENTS).take(10).toMutableList()
    private val favorites = read(FAVORITES).toMutableList()

    private fun read(key: String) = runCatching {
        val list = JSONArray(prefs.getString(key, "[]"))
        (0 until list.length()).mapNotNull { i ->
            list.optJSONObject(i)?.let(Recent::read)
        }.distinctBy { it.media.key }
    }.getOrDefault(emptyList())

    fun visible(): List<Recent> = entries.toList()
    fun favorites(): List<Recent> = favorites.toList()
    fun find(media: Media): Recent? = entries.firstOrNull { it.media == media }
        ?: favorites.firstOrNull { it.media == media }

    fun save(watch: WatchState, finished: Boolean = watch.ended) {
        if (watch.duration <= 0) return
        val prior = find(watch.media)
        if (!finished && watch.position < 10.0 && prior == null) return
        val entry = Recent(
            watch.page, watch.media,
            watch.title.ifBlank { prior?.title ?: "Cinejoy" },
            watch.poster.ifBlank { prior?.poster.orEmpty() },
            if (finished) watch.duration else watch.position.coerceAtMost(watch.duration), watch.duration,
        )
        if (entry == entries.firstOrNull()) return
        entries.removeAll { it.media == entry.media }
        entries.add(0, entry)
        if (entries.size > 10) entries.removeAt(entries.lastIndex)
        val editor = prefs.edit().putString(RECENTS, encode(entries))
        val favoriteIndex = favorites.indexOfFirst { it.media == entry.media }
        if (favoriteIndex >= 0) {
            favorites[favoriteIndex] = entry
            editor.putString(FAVORITES, encode(favorites))
        }
        editor.apply()
    }

    fun remove(media: Media) {
        if (entries.removeAll { it.media == media }) {
            prefs.edit().putString(RECENTS, encode(entries)).apply()
        }
    }

    fun toggleFavorite(entry: Recent) {
        if (!favorites.removeAll { it.media == entry.media }) favorites.add(0, entry)
        prefs.edit().putString(FAVORITES, encode(favorites)).apply()
    }

    private fun encode(items: List<Recent>) = JSONArray(items.map { it.json() }).toString()

    private companion object {
        const val RECENTS = "incomplete"
        const val FAVORITES = "watch-favorites"
    }
}

internal class DownloadMeter {
    private val samples = ArrayDeque<Pair<Long, Long>>()

    fun sample(at: Long, bytes: Long): Double? {
        if (bytes < 0 || (samples.lastOrNull()?.second ?: 0) > bytes) samples.clear()
        if (bytes < 0) return null
        samples.addLast(at to bytes)
        while (samples.size > 1 && at - samples[1].first >= 3000) samples.removeFirst()
        val (before, received) = samples.first()
        if (at - before < 950) return null
        return (bytes - received) * 8.0 / ((at - before) * 1000.0)
    }

    fun reset() = samples.clear()
}

internal fun clock(seconds: Double): String {
    val time = seconds.coerceIn(0.0, 864000.0).toInt()
    val hours = time / 3600
    val minutes = time % 3600 / 60
    return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, time % 60)
    else String.format(Locale.ROOT, "%d:%02d", minutes, time % 60)
}
