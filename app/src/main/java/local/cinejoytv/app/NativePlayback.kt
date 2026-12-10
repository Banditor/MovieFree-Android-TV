package local.cinejoytv.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import okhttp3.OkHttpClient
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal fun nativeMaster(url: String): String? {
    val uri = httpsUri(url) ?: return null
    if (uri.host != "lightspeed.st" || (uri.port != -1 && uri.port != 443) ||
        !uri.path.startsWith("/hls/") || !uri.path.endsWith("/master.m3u8")) return null
    return url
}

@UnstableApi
internal class NativePlayback(
    context: Context,
    val source: String,
    val page: String,
    val playerId: String,
    initial: WatchState,
    client: OkHttpClient,
    private val changed: () -> Unit,
    private val failed: (NativePlayback) -> Unit,
) : FrameLayout(context) {
    private val surface = SurfaceView(context)
    private val caption = context.label("", 23f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER
        textLocale = Locale.forLanguageTag("he")
        setShadowLayer(context.dp(4).toFloat(), 0f, 2f, Color.BLACK)
        background = context.panel(0xB8000000.toInt(), 7)
        setPadding(context.dp(14), context.dp(6), context.dp(14), context.dp(6))
        maxLines = 4
        visibility = GONE
    }
    private val hint = context.label("", 16f, Color.WHITE, true).apply {
        background = context.panel(0xE633302C.toInt(), 10)
        setPadding(context.dp(15), context.dp(10), context.dp(15), context.dp(10))
        visibility = GONE
    }
    private val engine = ExoPlayer.Builder(context).build()
    private var picture = VideoSize.UNKNOWN
    private var readyFrame = false
    private var closed = false
    private val fallbackPosition = initial.position
    private var lastMeasurement = SystemClock.elapsedRealtime()
    val position: Double
        get() = if (closed) fallbackPosition else engine.currentPosition / 1000.0
    val paused: Boolean
        get() = !engine.playWhenReady
    val ended: Boolean
        get() = engine.playbackState == Player.STATE_ENDED
    val duration: Double
        get() = engine.duration.takeIf { it != C.TIME_UNSET }?.div(1000.0) ?: 0.0
    val isReady: Boolean
        get() = readyFrame

    init {
        setBackgroundColor(Color.BLACK)
        keepScreenOn = true
        place(surface, MATCH_PARENT, MATCH_PARENT, Gravity.CENTER)
        place(caption, WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL) {
            setMargins(context.dp(110), 0, context.dp(110), context.dp(88))
        }
        place(hint, WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.RIGHT) {
            rightMargin = context.dp(42)
            bottomMargin = context.dp(70)
        }
        engine.setVideoSurfaceView(surface)
        engine.trackSelectionParameters = engine.trackSelectionParameters.buildUpon()
            .setMinVideoSize(3800, 1300)
            .setForceHighestSupportedBitrate(true)
            .build()
        val network = OkHttpDataSource.Factory(client).setDefaultRequestProperties(
            mapOf("Referer" to initial.page.substringBefore("/watch/") + "/",
                "Origin" to initial.page.substringBefore("/watch/")),
        )
        engine.setMediaSource(HlsMediaSource.Factory(network).createMediaSource(MediaItem.fromUri(Uri.parse(source))),
            (initial.position * 1000).roundToLong())
        engine.playWhenReady = !initial.paused
        engine.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                picture = videoSize
                resizeSurface()
                if (videoSize.width in 1 until 3800) post { if (!closed) failed(this@NativePlayback) }
            }

            override fun onRenderedFirstFrame() {
                readyFrame = true
                visibility = VISIBLE
                changed()
            }

            override fun onPlaybackStateChanged(playbackState: Int) = changed()

            override fun onPlayerError(error: PlaybackException) {
                post { if (!closed) failed(this@NativePlayback) }
            }
        })
    }

    fun prepare() {
        engine.prepare()
    }

    fun play(value: Boolean) {
        engine.playWhenReady = value
        changed()
    }

    fun seek(seconds: Double) {
        if (!seconds.isFinite()) return
        engine.seekTo((seconds.coerceIn(0.0, duration.takeIf { it > 0 } ?: seconds.coerceAtLeast(0.0)) * 1000)
            .roundToLong())
        changed()
    }

    fun volume(value: Double) {
        if (value in 0.0..1.0) engine.volume = value.toFloat()
    }

    fun speed(value: Double) {
        if (value in 0.25..4.0) engine.setPlaybackSpeed(value.toFloat())
    }

    fun updateOverlays(text: String, prompt: PlaybackPrompt?) {
        if (caption.text != text) caption.text = text
        caption.visibility = if (text.isBlank()) GONE else VISIBLE
        hint.text = when (prompt) {
            PlaybackPrompt.INTRO -> "דילוג על הפתיח · לחיצה ארוכה על OK"
            PlaybackPrompt.NEXT -> "הפרק הבא · לחיצה ארוכה על OK"
            null -> ""
        }
        hint.visibility = if (prompt == null) GONE else VISIBLE
    }

    fun snapshot(base: WatchState): WatchState {
        val now = SystemClock.elapsedRealtime()
        if (readyFrame && now - lastMeasurement >= 8_000 &&
            (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            lastMeasurement = now
            engine.videoDecoderCounters?.let { counters ->
                counters.ensureUpdated()
                Log.i("CinejoyPlayback", "${picture.width}x${picture.height} at=${engine.currentPosition} " +
                    "rendered=${counters.renderedOutputBufferCount} dropped=${counters.droppedBufferCount}")
            }
        }
        val length = duration.takeIf { it > 0 } ?: base.duration
        return base.copy(position = position, duration = length, paused = paused, ended = ended, hasPlayback = true,
            seekable = if (length > 0 && engine.isCurrentMediaItemSeekable) listOf(0.0..length) else base.seekable,
            dimension = if (picture.width > 0 && picture.height > 0) picture.width to picture.height else base.dimension)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resizeSurface()
    }

    private fun resizeSurface() {
        if (width <= 0 || height <= 0 || picture.width <= 0 || picture.height <= 0) return
        val displayWidth = picture.width * picture.pixelWidthHeightRatio
        if (displayWidth <= 0) return
        val scale = min(width / displayWidth, height.toFloat() / picture.height)
        val parameters = surface.layoutParams as LayoutParams
        val w = (displayWidth * scale).roundToInt()
        val h = (picture.height * scale).roundToInt()
        if (parameters.width != w || parameters.height != h) {
            parameters.width = w
            parameters.height = h
            surface.layoutParams = parameters
        }
    }

    fun release() {
        if (closed) return
        closed = true
        engine.release()
    }
}
