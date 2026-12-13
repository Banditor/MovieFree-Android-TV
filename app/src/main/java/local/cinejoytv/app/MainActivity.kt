package local.cinejoytv.app

import android.app.Activity
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.Future

@androidx.media3.common.util.UnstableApi
class MainActivity : Activity() {
    private data class OkPress(val key: Int, val page: String, val player: String) {
        var handled = false
        fun matches(watch: WatchState?) = watch != null && page == watch.page && player == watch.player
    }

    private val timer = Handler(Looper.getMainLooper())
    private val meter = DownloadMeter()
    private lateinit var stage: FrameLayout
    private lateinit var recents: RecentItems
    private lateinit var preferences: SharedPreferences
    private lateinit var address: CinejoyAddress
    private val directoryWorker = Executors.newSingleThreadExecutor()
    private var alternative = false
    private var lookup: Future<*>? = null
    private var lookupGeneration = 0
    private val allowAlternatives get() = preferences.getBoolean("compatible-sources", true)
    private val siteName get() = address.catalog?.label ?: if (alternative) address.host else "Cinejoy"
    private var settingsOpen = false
    private var showingFavorites = false
    private var settingsResult = ""
    private var site: SiteSession? = null
    private var transport: CinejoyTransport? = null
    private var chrome: PlayerChrome? = null
    private var busy: ProgressBar? = null
    private var errorView: View? = null
    private var watch: WatchState? = null
    private var nativePlayback: NativePlayback? = null
    private var nativeAttempt: String? = null
    private var currentRoute = ""
    private var resumedFrom: Recent? = null
    private var resumePending = false
    private var captionAttempts = 0
    private val retryCaptions = Runnable {
        val browser = site ?: return@Runnable
        val model = watch ?: return@Runnable
        applyPreferredCaption(browser, model)
    }
    private var activePlayback = false
    private var lastSaved = 0L
    private var speed: Double? = null
    private var seekDirection = 0
    private var seekStarted = 0L
    private var previewPosition: Double? = null
    private var requestedPosition: Double? = null
    private var requestedUntil = 0L
    private var qualityRequest = false
    private var nextPending = false
    private var isForeground = false
    private var pageFullscreen = false
    private var customViewFullscreen = false
    private val mobileFullscreen get() = pageFullscreen || customViewFullscreen
    private var gestureBounds: ClosedFloatingPointRange<Float>? = null
    private val mobileGestures by lazy { MobilePlaybackGestures(this, stage, timer) }
    private var okPress: OkPress? = null
    private val holdOk = Runnable { activateHeldPrompt() }
    private val hideControls = Runnable { dismissChrome() }
    private var originalControls = false
    private var originalRequest = 0
    private val hideOriginal = Runnable { closeOriginalControls() }
    private val hideMessage = Runnable { chrome?.message(null) }
    private val nativeTick = object : Runnable {
        override fun run() {
            val engine = nativePlayback ?: return
            if (!isForeground) return
            updateNativeClock(engine)
            timer.postDelayed(this, 250)
        }
    }
    private val pollSpeed = object : Runnable {
        override fun run() {
            if (!isForeground || watch == null) return
            speed = meter.sample(SystemClock.elapsedRealtime(), transport?.bytesReceived ?: -1L)
            updateChrome()
            timer.postDelayed(this, 1000)
        }
    }
    private val advanceSeek = object : Runnable {
        override fun run() {
            if (seekDirection == 0) return
            val step = if (SystemClock.uptimeMillis() - seekStarted >= 1750) 30.0 else 10.0
            val model = watch ?: return
            val before = previewPosition ?: displayedPosition(model)
            previewPosition = model.seekTarget(before + seekDirection * step, seekDirection > 0)
            updateChrome()
            timer.postDelayed(this, 250)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        preferences = getSharedPreferences("cinejoy-tv", MODE_PRIVATE)
        recents = RecentItems(preferences)
        address = savedPrimary()
        stage = FrameLayout(this).apply { setBackgroundColor(TvColor.background) }
        var keyboardVisible = false
        stage.setOnApplyWindowInsetsListener { _, insets ->
            val showing = insets.isVisible(WindowInsets.Type.ime())
            val browser = site
            if (keyboardVisible && !showing && browser?.editing == true) {
                browser.editing = false
                browser.send("back")
            }
            keyboardVisible = showing
            if (BuildConfig.TOUCH_UI) {
                if (mobileFullscreen) stage.setPadding(0, 0, 0, 0)
                else {
                    val safe = insets.getInsets(WindowInsets.Type.systemBars() or
                        WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                    stage.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                }
                WindowInsets.CONSUMED
            } else insets
        }
        setContentView(stage)
        if (BuildConfig.TOUCH_UI) volumeControlStream = AudioManager.STREAM_MUSIC
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                back()
            }
        }
        immersive()
        home()
    }

    private fun immersive() {
        window.setDecorFitsSystemWindows(false)
        window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (!BuildConfig.TOUCH_UI || mobileFullscreen) hide(WindowInsets.Type.systemBars())
            else show(WindowInsets.Type.systemBars())
        }
    }

    private fun fullscreenChanged(fullscreen: Boolean) {
        if (!BuildConfig.TOUCH_UI) return
        val previous = mobileFullscreen
        customViewFullscreen = fullscreen
        if (mobileFullscreen != previous) updateMobileFullscreen()
    }

    private fun updatePageFullscreen(fullscreen: Boolean) {
        val previous = mobileFullscreen
        pageFullscreen = fullscreen
        if (mobileFullscreen != previous) updateMobileFullscreen()
    }

    private fun updateMobileFullscreen() {
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (mobileFullscreen) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        if (mobileFullscreen) stage.setPadding(0, 0, 0, 0)
        else restoreOrientation()
        immersive()
        stage.requestApplyInsets()
    }

    private fun rotatePlayback(page: String, player: String) {
        val model = watch ?: return
        if (!BuildConfig.TOUCH_UI || !isForeground || !pageFullscreen || errorView != null ||
            !model.hasPlayback || model.page != page || model.player != player) return
        requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun restoreOrientation() {
        if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!BuildConfig.TOUCH_UI) return
        if (settingsOpen) settings()
        else if (site == null) {
            val scroll = (stage.getChildAt(0) as? HomeScreen)?.scrollY ?: 0
            home()
            stage.getChildAt(0)?.let { screen -> screen.post { screen.scrollTo(0, scroll) } }
        } else errorView?.let { error ->
            error.layoutParams = error.layoutParams.apply { width = panelWidth(425) }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
        else if (::stage.isInitialized) {
            site?.pointer?.stop()
            clearOkPress()
            if (seekDirection != 0) {
                cancelSeek()
                renewControls()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
        site?.takeUnless { it.dead }?.web?.onResume()
        startMeter()
        if (nativePlayback != null) timer.post(nativeTick)
    }

    override fun onPause() {
        isForeground = false
        if (BuildConfig.TOUCH_UI) mobileGestures.reset()
        timer.removeCallbacks(retryCaptions)
        nativePlayback?.play(false)
        timer.removeCallbacks(nativeTick)
        clearOkPress()
        cancelSeek()
        dismissChrome()
        closeOriginalControls()
        saveProgress()
        timer.removeCallbacks(pollSpeed)
        site?.takeUnless { it.dead }?.let { browser ->
            watch?.let { browser.send("pause", it.player) }
            browser.web.onPause()
        }
        super.onPause()
    }

    override fun onDestroy() {
        cancelLookup()
        stopNative(false)
        site?.dispose()
        directoryWorker.shutdownNow()
        transport?.release(mainExecutor)
        timer.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun home(restore: Media? = null, focusSettings: Boolean = false, focusCollection: Boolean = false) {
        cancelLookup()
        saveProgress()
        site?.dispose()
        site = null
        resetPlayer()
        currentRoute = ""
        resumedFrom = null
        resumePending = false
        chrome = null
        errorView = null
        busy = null
        settingsOpen = false
        stage.removeAllViews()
        val favorites = recents.favorites()
        val entries = if (showingFavorites) favorites else recents.visible()
        val screen = HomeScreen(
            this, address, siteName, entries, favorites.map { it.media }.toSet(), showingFavorites,
            restore, focusSettings, focusCollection,
            openSite = { open(address.home) },
            changeCollection = {
                showingFavorites = !showingFavorites
                home(focusCollection = true)
            },
            resume = ::openRecent,
            toggleFavorite = {
                recents.toggleFavorite(it)
                val remaining = if (showingFavorites) recents.favorites() else entries
                val target = remaining.getOrNull(entries.indexOf(it)) ?: remaining.lastOrNull()
                home(target?.media, focusCollection = true)
            },
            remove = {
                recents.remove(it.media)
                val remaining = recents.visible()
                val target = remaining.getOrNull(entries.indexOf(it)) ?: remaining.lastOrNull()
                home(target?.media, focusCollection = true)
            },
            settings = ::settings,
        )
        stage.addView(screen, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun openRecent(entry: Recent) {
        // Catflix uses season and episode IDs, not ordinal numbers. Never guess an episode.
        if (entry.media.catIds != null && address.catalog != Catalog.CAT) {
            if (!allowAlternatives || lookup != null) {
                Toast.makeText(this, "הפרק שמור ב־Catflix. יש להפעיל מקורות חלופיים בהגדרות.", Toast.LENGTH_LONG).show()
                return
            }
            Toast.makeText(this, "בודק את Catflix…", Toast.LENGTH_SHORT).show()
            findSource(emptySet(), Catalog.CAT) { choice ->
                if (choice == null) Toast.makeText(this, "Catflix אינו זמין כרגע.", Toast.LENGTH_LONG).show()
                else {
                    applySource(choice)
                    openRecent(entry)
                }
            }
            return
        }
        if (entry.media.season != null && address.catalog == Catalog.CAT) {
            address = savedPrimary()
            alternative = false
            Toast.makeText(this, "פותח את הפרק במקור שתומך במספור שלו.", Toast.LENGTH_SHORT).show()
        }
        open(address.watchUrl(entry.page), entry.takeUnless(Recent::finished))
    }

    private fun settings() {
        if (site != null) home()
        if (!settingsOpen) cancelLookup()
        settingsOpen = true
        stage.removeAllViews()
        val dialog = LinearLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            orientation = LinearLayout.VERTICAL
            background = panel(TvColor.surface, 18)
            val pad = dp(22)
            setPadding(pad, pad, pad, pad)
        }
        dialog.addView(label("הגדרות", 25f, bold = true))
        dialog.addView(label(if (alternative) "מקור חלופי זמני" else "כתובת Cinejoy", 15f, TvColor.secondary))
        val current = label(address.home, 16f, TvColor.accent).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        dialog.addView(current, MATCH_PARENT, dp(38))
        val status = label(settingsResult, 15f, TvColor.secondary).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = if (settingsResult.isBlank()) View.GONE else View.VISIBLE
        }
        val refresh = action("רענן כתובת מ־GitHub", primary = true) {
            if (lookup == null) {
                settingsResult = "בודק את Cinejoy ברשימת FMHY ואת תאימות הנגן…"
                status.text = settingsResult
                status.visibility = View.VISIBLE
                findSource(emptySet()) { result ->
                    settingsResult = result?.let { applySource(it) } ?: "לא נמצא מקור תואם. הכתובת הקיימת נשמרה."
                    settings()
                }
            }
        }
        dialog.addView(refresh, MATCH_PARENT, WRAP_CONTENT)
        if (allowAlternatives) for (catalog in Catalog.entries) {
            if (catalog == address.catalog) continue
            dialog.addView(action("בדיקה ופתיחה של " + catalog.label) {
                if (lookup == null) {
                    settingsResult = "בודק את " + catalog.label + " ואת תאימות האתר…"
                    status.text = settingsResult
                    status.visibility = View.VISIBLE
                    findSource(emptySet(), catalog) { result ->
                        if (result != null) {
                            settingsResult = applySource(result)
                            open(address.home)
                        } else {
                            settingsResult = catalog.label + " לא עבר את בדיקת הזמינות והתאימות."
                            settings()
                        }
                    }
                }
            }, MATCH_PARENT, WRAP_CONTENT)
        }
        dialog.addView(action("מעבר אוטומטי למקור תואם · " + if (allowAlternatives) "פעיל" else "כבוי") {
            cancelLookup()
            val enable = !allowAlternatives
            preferences.edit().putBoolean("compatible-sources", enable).apply()
            if (!enable && alternative) {
                address = savedPrimary()
                alternative = false
            }
            settingsResult = if (enable) "אם Cinejoy לא זמין, ייבדקו מקורות מומלצים ב־FMHY."
                else "האפליקציה תשתמש רק ב־Cinejoy."
            settings()
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        dialog.addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        dialog.addView(action("חזרה") { home(focusSettings = true) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        stage.place(ScrollView(this).apply { addView(dialog) }, panelWidth(475), WRAP_CONTENT, Gravity.CENTER)
        if (!BuildConfig.TOUCH_UI) refresh.post { refresh.requestFocus() }
    }

    private fun panelWidth(preferred: Int): Int = dp(if (BuildConfig.TOUCH_UI)
        minOf(preferred, (resources.configuration.screenWidthDp - 32).coerceAtLeast(1)) else preferred)

    private fun savedPrimary() = preferences.getString("site-home", SITE_URL)?.let(CinejoyAddress::parse)
        ?: checkNotNull(CinejoyAddress.parse(SITE_URL))

    private fun cancelLookup() {
        lookupGeneration++
        if (lookup != null) {
            lookup?.cancel(true)
            lookup = null
            settingsResult = ""
        }
    }

    private fun findSource(excluded: Set<String>, requested: Catalog? = null, done: (SourceChoice?) -> Unit) {
        cancelLookup()
        val generation = lookupGeneration
        val alternatives = allowAlternatives
        val connection = runCatching { transport ?: CinejoyTransport().also { transport = it } }.getOrNull()
        lookup = directoryWorker.submit {
            val result = runCatching { connection?.refreshSite(excluded, alternatives, requested) }.getOrNull()
            timer.post {
                if (isDestroyed || isFinishing || generation != lookupGeneration) return@post
                lookup = null
                done(result)
            }
        }
    }

    private fun applySource(choice: SourceChoice): String {
        address = choice.site
        alternative = choice.alternative
        if (alternative) return "מקור חלופי להפעלה זו בלבד · " + address.host
        preferences.edit().putString("site-home", address.home).apply()
        return "כתובת Cinejoy נבדקה וזמינה · " + address.host
    }

    private fun open(url: String, entry: Recent? = null, attempted: Set<String> = emptySet()) {
        cancelLookup()
        site?.dispose()
        resetPlayer()
        currentRoute = ""
        resumedFrom = entry
        resumePending = false
        stage.removeAllViews()
        errorView = null
        settingsOpen = false
        val browser = SiteSession(
            this, address, timer, ::routeChanged, ::watchChanged, ::browse, ::nativeSeek, ::nativeControl,
            ::rememberCaption,
            onLoading = { loading -> busy?.visibility = if (loading) View.VISIBLE else View.GONE },
            onError = { message, recover ->
                val failed = site
                timer.post {
                    if (!isDestroyed && site === failed) {
                        val page = currentRoute.takeIf(address::contains) ?: url
                        showLoadError(message, page, if (recover) attempted else null)
                    }
                }
            },
            onFullscreen = ::fullscreenChanged,
            onRotate = ::rotatePlayback,
        )
        site = browser
        stage.addView(browser, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        chrome = if (BuildConfig.TOUCH_UI) null else PlayerChrome(this, ::activate).also {
            stage.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        busy = ProgressBar(this)
        stage.place(busy!!, dp(38), dp(38), Gravity.CENTER)
        if (!browser.supportsControls) {
            showLoadError("נדרש עדכון ל־Android System WebView כדי להפעיל את הנגן.")
            return
        }
        val configured = runCatching {
            val connector = transport ?: CinejoyTransport().also { transport = it }
            browser.subtitleReader = connector::readHebrewSubtitle
            connector.install(mainExecutor) { if (site === browser && !browser.dead) browser.open(url) }
        }.getOrDefault(false)
        if (!configured) showLoadError("רכיב הדפדפן אינו מצליח להפעיל את החיבור ל־Cinejoy. אפשר לנסות לעדכן אותו.")
    }

    private fun showLoadError(message: String, reload: String = resumedFrom?.page?.let(address::watchUrl) ?: address.home,
        attempted: Set<String>? = null) {
        saveProgress()
        val resume = resumedFrom ?: watch?.let { recents.find(it.media) }?.takeUnless(Recent::finished)
        resumedFrom = resume
        resetPlayer()
        site?.dispose()
        val media = Media.from(reload)
        if (attempted != null && attempted.size < 5 && lookup == null && media?.catIds == null) {
            busy?.visibility = View.VISIBLE
            val info = label(if (allowAlternatives) "בודק את Cinejoy ומקורות תואמים…" else "בודק כתובת עדכנית של Cinejoy…",
                17f, TvColor.accent).apply { gravity = Gravity.CENTER }
            stage.place(info, MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER) { topMargin = dp(78) }
            val previous = address
            val excluded = attempted.toMutableSet()
            if (alternative) excluded.add(address.home)
            if (media?.season != null) excluded.add("https://catflix.mov/")
            findSource(excluded) { choice ->
                stage.removeView(info)
                if (choice == null) {
                    showLoadError(message + " לא נמצא מקור זמין שעבר את הבדיקה.", reload)
                } else {
                    val status = applySource(choice)
                    if (!previous.sameSite(address)) Toast.makeText(this, status, Toast.LENGTH_LONG).show()
                    open(address.watchUrl(reload), resume, attempted + previous.home + address.home)
                }
            }
            return
        }
        busy?.visibility = View.GONE
        errorView?.let(stage::removeView)
        val error = LinearLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            orientation = LinearLayout.VERTICAL
            background = panel(TvColor.surface, 16)
            val pad = dp(20)
            setPadding(pad, pad, pad, pad)
            addView(label("החיבור ל־" + siteName, 23f, bold = true))
            addView(label(message, 16f, TvColor.secondary), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(18)
            })
            addView(action("נסה שוב", primary = true) { open(reload, resume) })
            addView(action("הגדרות מקורות צפייה") { settings() })
            addView(action("חזרה למסך הבית") { home() }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
        }
        errorView = error
        stage.place(error, panelWidth(425), WRAP_CONTENT, Gravity.CENTER)
        if (!BuildConfig.TOUCH_UI) error.getChildAt(2).requestFocus()
    }

    private fun routeChanged(page: String) {
        if (page == currentRoute) return
        site?.pointer?.show(false)
        site?.resetPlaybackFullscreen()
        val outgoing = watch
        val incoming = Media.from(page)
        if (outgoing != null && incoming != null && outgoing.media.id == incoming.id &&
            outgoing.media.episode != null && incoming.episode != null && outgoing.media != incoming &&
            (outgoing.ended || outgoing.duration > 0 && outgoing.duration - outgoing.position in 0.0..1.2)) {
            recents.save(outgoing, finished = true)
        } else saveProgress()
        resetPlayer()
        currentRoute = page
        if (incoming != resumedFrom?.media) resumedFrom = null
        resumePending = false
    }

    private fun browse() {
        saveProgress()
        resetPlayer()
        site?.web?.requestFocus()
        if (!BuildConfig.TOUCH_UI) site?.pointer?.show(true)
    }

    private fun resetPlayer() {
        if (BuildConfig.TOUCH_UI) {
            mobileGestures.reset()
            updatePageFullscreen(false)
            restoreOrientation()
        }
        gestureBounds = null
        resetCaptionAttempts()
        closeOriginalControls()
        stopNative(false)
        nativeAttempt = null
        timer.removeCallbacks(holdOk)
        cancelSeek()
        dismissChrome()
        timer.removeCallbacks(pollSpeed)
        timer.removeCallbacks(hideMessage)
        chrome?.message(null)
        meter.reset()
        speed = null
        watch = null
        stage.keepScreenOn = false
        requestedPosition = null
        requestedUntil = 0L
        lastSaved = 0L
        activePlayback = false
        qualityRequest = false
        nextPending = false
    }

    private fun watchChanged(page: String, data: JSONObject) {
        val webModel = WatchState.read(page, data) ?: return
        nativePlayback?.takeIf { it.page != page || it.playerId != webModel.player }?.let { stopNative(false) }
        val native = nativePlayback
        val model = native?.snapshot(webModel) ?: webModel
        val before = watch
        if (before != null && (before.player != model.player || before.media != model.media)) {
            resetCaptionAttempts()
            closeOriginalControls()
            cancelSeek()
            renewControls()
            requestedPosition = null
        }
        watch = model
        if (BuildConfig.TOUCH_UI) {
            updatePageFullscreen(data.optBoolean("touchFullscreen"))
            stage.keepScreenOn = model.hasPlayback && !model.paused && !model.ended
            val bounds = data.optJSONArray("touchGestureBounds")
            val top = bounds?.optDouble(0)?.toFloat() ?: Float.NaN
            val bottom = bounds?.optDouble(1)?.toFloat() ?: Float.NaN
            gestureBounds = if (model.hasPlayback && !model.ended && top in 0f..1f && bottom in 0f..1f &&
                bottom - top >= .12f) top..bottom else null
        }
        if (model.hasPlayback) site?.pointer?.show(address.pointerPlayer && originalControls)
        if (before == null) startMeter()
        val browser = site ?: return
        if (captionAttempts == 0) applyPreferredCaption(browser, model)
        if (native != null) {
            native.updateOverlays(data.optString("nativeCaption").take(1200), model.prompt)
        } else if (!BuildConfig.TOUCH_UI && model.hasPlayback && model.dimension.first > 0) {
            if (address.catalog == null && (!data.optBoolean("fixed2160p") || !startNative(browser, model))) {
                browser.preferPlaybackFullscreen(model.player)
            }
        }
        val entry = resumedFrom
        if (!resumePending && entry?.media == model.media) {
            resumePending = browser.send("resume", model.player, mapOf("seconds" to entry.position), 20_000) { result ->
                if (resumedFrom == entry && watch?.media == entry.media) {
                    resumedFrom = null
                    resumePending = false
                    if (!result.optBoolean("ok")) message("נקודת ההמשך עדיין לא זמינה")
                }
            }
        }
        val event = data.optString("event")
        if (event == "seeked") requestedPosition = null
        val playbackChanged = isForeground && activePlayback && !qualityRequest && !model.ended &&
            before != null && before.player == model.player && before.media == model.media &&
            before.hasPlayback && model.hasPlayback && before.paused != model.paused
        if (model.hasPlayback && !model.paused && !model.ended) activePlayback = true
        if (model.ended || event == "ended") recents.save(model, finished = true)
        else if (event in setOf("pause", "pagehide") || SystemClock.uptimeMillis() - lastSaved >= 5000) saveProgress()
        if (model.prompt == PlaybackPrompt.NEXT && before?.prompt != PlaybackPrompt.NEXT) {
            cancelSeek()
            dismissChrome()
            closeOriginalControls()
        } else if (playbackChanged && !originalControls && model.prompt != PlaybackPrompt.NEXT) {
            if (chrome?.mode == ChromeMode.HIDDEN) show(ChromeMode.PEEK)
            else renewControls()
        }
        updateChrome()
    }

    private fun startNative(browser: SiteSession, model: WatchState): Boolean {
        val source = browser.mediaSource ?: return false
        if (source == nativeAttempt || resumedFrom != null || qualityRequest || model.dimension.first < 3800 ||
            model.ended || !isForeground) return false
        val client = transport?.mediaClient ?: return false
        nativeAttempt = source
        closeOriginalControls()
        browser.exitFullscreen()
        val engine = NativePlayback(
            this, source, model.page, model.player, model, client,
            changed = {
                val active = nativePlayback
                if (active != null) updateNativeClock(active)
            },
            failed = { failed -> if (nativePlayback === failed) stopNative(true) },
        )
        nativePlayback = engine
        stage.addView(engine, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val sent = browser.send("nativeStart", model.player,
            mapOf("seconds" to model.position, "paused" to model.paused)) { result ->
            if (nativePlayback !== engine) return@send
            if (result.optBoolean("ok")) engine.prepare() else stopNative(true)
        }
        if (!sent) {
            stopNative(true)
            return false
        }
        timer.postDelayed({
            if (nativePlayback === engine && !engine.isReady) stopNative(true)
        }, 24_000)
        timer.post(nativeTick)
        return true
    }

    private fun updateNativeClock(engine: NativePlayback) {
        if (engine.isReady && !originalControls) site?.alpha = 0f
        watch = watch?.let(engine::snapshot)
        sendNativeClock(engine)
        updateChrome()
    }

    private fun sendNativeClock(engine: NativePlayback) {
        site?.send("nativeClock", engine.playerId, mapOf(
            "seconds" to engine.position, "paused" to engine.paused, "ended" to engine.ended,
        ))
    }

    private fun nativeSeek(player: String, seconds: Double) {
        nativePlayback?.takeIf { it.playerId == player }?.seek(seconds)
    }

    private fun nativeControl(player: String, action: String, value: Double) {
        val engine = nativePlayback?.takeIf { it.playerId == player } ?: return
        when (action) {
            "play" -> engine.play(true)
            "pause" -> engine.play(false)
            "volume" -> engine.volume(value)
            "speed" -> engine.speed(value)
            "source" -> if (originalControls) {
                stopNative(true, restoreSource = true)
                nativeAttempt = null
            }
        }
    }

    private fun stopNative(restore: Boolean, restoreSource: Boolean = false) {
        val engine = nativePlayback ?: return
        closeOriginalControls()
        val position = engine.position
        val paused = engine.paused
        nativePlayback = null
        timer.removeCallbacks(nativeTick)
        engine.release()
        stage.removeView(engine)
        site?.let { browser ->
            browser.alpha = 1f
            if (restore) browser.send("nativeStop", engine.playerId,
                mapOf("seconds" to position, "paused" to paused, "restoreSource" to restoreSource))
        }
    }

    private fun showOriginalControls(browser: SiteSession, model: WatchState) {
        cancelSeek()
        clearOkPress()
        dismissChrome()
        originalControls = true
        if (address.pointerPlayer) {
            browser.pointer.show(true)
            browser.send("originalControls", model.player, mapOf("open" to true))
            renewOriginalControls()
            return
        }
        val request = ++originalRequest
        val native = nativePlayback != null
        if (native) browser.alpha = 0f
        renewOriginalControls()
        if (!browser.send("originalControls", model.player, mapOf("open" to true, "native" to native)) { result ->
                if (site !== browser || request != originalRequest || !originalControls) return@send
                if (!result.optBoolean("ok")) closeOriginalControls()
                else if (nativePlayback != null) {
                    browser.overlayNativePlayback(true)
                    browser.alpha = 1f
                }
            }) closeOriginalControls()
    }

    private fun renewOriginalControls() {
        timer.removeCallbacks(hideOriginal)
        timer.postDelayed(hideOriginal, 8000)
    }

    private fun closeOriginalControls() {
        if (!originalControls) return
        originalControls = false
        timer.removeCallbacks(hideOriginal)
        site?.let { browser ->
            if (address.pointerPlayer) browser.pointer.show(false)
            if (nativePlayback?.isReady == true) browser.alpha = 0f
            browser.overlayNativePlayback(false)
            browser.send("originalControls", values = mapOf("open" to false))
        }
    }

    private fun saveProgress() {
        val model = watch ?: return
        if (model.ended) {
            recents.save(model)
            return
        }
        if (!activePlayback || resumedFrom != null || !model.hasPlayback) return
        recents.save(model)
        lastSaved = SystemClock.uptimeMillis()
    }

    private fun startMeter() {
        timer.removeCallbacks(pollSpeed)
        meter.reset()
        speed = null
        if (!BuildConfig.TOUCH_UI && isForeground && watch != null) timer.post(pollSpeed)
    }

    private fun qualityLabel(value: String) = when (value) {
        "Auto" -> "אוטומטי"
        "2160p" -> "4K · 2160p"
        else -> value
    }

    private fun show(mode: ChromeMode, choices: List<Pair<String, String>> = emptyList(), focus: String? = null) {
        chrome?.show(mode, choices, focus)
        updateChrome()
        renewControls()
    }

    private fun renewControls() {
        timer.removeCallbacks(hideControls)
        val mode = chrome?.mode ?: return
        if (mode == ChromeMode.HIDDEN || seekDirection != 0) return
        timer.postDelayed(hideControls, if (mode in setOf(ChromeMode.QUALITY, ChromeMode.SOURCES)) 10_000 else 4_000)
    }

    private fun dismissChrome() {
        timer.removeCallbacks(hideControls)
        chrome?.show(ChromeMode.HIDDEN)
        site?.takeUnless { it.dead }?.web?.requestFocus()
    }

    private fun displayedPosition(model: WatchState): Double =
        if (SystemClock.uptimeMillis() < requestedUntil) requestedPosition ?: model.position else model.position

    private fun updateChrome() {
        val panel = chrome?.takeUnless { it.mode == ChromeMode.HIDDEN } ?: return
        val model = watch ?: return
        val at = previewPosition ?: displayedPosition(model)
        panel.update(model, at, speed, previewPosition != null || requestedPosition != null && at != model.position)
    }

    private fun message(value: String) {
        if (BuildConfig.TOUCH_UI) {
            if (isForeground) Toast.makeText(this, value, Toast.LENGTH_SHORT).show()
            return
        }
        timer.removeCallbacks(hideMessage)
        chrome?.message(value)
        timer.postDelayed(hideMessage, 1750)
    }

    private fun beginSeek(direction: Int) {
        val model = watch ?: return
        if (model.seekable.isEmpty()) {
            if (chrome?.mode == ChromeMode.HIDDEN) show(ChromeMode.PEEK)
            message("דילוג עדיין לא זמין")
            return
        }
        cancelSeek()
        seekDirection = direction
        seekStarted = SystemClock.uptimeMillis()
        previewPosition = model.seekTarget(displayedPosition(model) + direction * 10, direction > 0)
        if (chrome?.mode == ChromeMode.HIDDEN) show(ChromeMode.PEEK)
        else renewControls()
        updateChrome()
        timer.postDelayed(advanceSeek, 430)
    }

    private fun endSeek(direction: Int, canceled: Boolean) {
        if (seekDirection != direction) return
        val target = previewPosition
        cancelSeek()
        if (!canceled && target != null) {
            requestedPosition = target
            requestedUntil = SystemClock.uptimeMillis() + 1800
            if (!command("seek", mapOf("seconds" to target)) { result ->
                    if (!result.optBoolean("ok")) {
                        requestedPosition = null
                        message("הדילוג אינו זמין כרגע")
                        updateChrome()
                    }
                }) requestedPosition = null
        }
        updateChrome()
        renewControls()
    }

    private fun cancelSeek() {
        timer.removeCallbacks(advanceSeek)
        seekDirection = 0
        previewPosition = null
    }

    private fun command(
        action: String, values: Map<String, Any?> = emptyMap(), done: ((JSONObject) -> Unit)? = null,
    ): Boolean {
        val model = watch ?: return false
        val engine = nativePlayback
        if (engine != null) {
            when (action) {
                "toggle" -> engine.play(engine.paused)
                "play" -> engine.play(true)
                "pause" -> engine.play(false)
                "seek" -> engine.seek((values["seconds"] as Number).toDouble())
                else -> return site?.send(action, model.player, values, done = done) ?: false
            }
            done?.invoke(JSONObject().put("ok", true))
            return true
        }
        return site?.send(action, model.player, values, done = done) ?: false
    }

    private fun subtitle(mode: String) {
        val media = watch?.media ?: return
        captionAttempts = 2
        timer.removeCallbacks(retryCaptions)
        command("caption", mapOf("mode" to mode)) { result ->
            if (watch?.media == media && result.optBoolean("ok") && result.optInt("count") > 0) {
                message("עברית " + (result.optInt("index") + 1) + " מתוך " + result.optInt("count"))
            }
        }
    }

    private fun resetCaptionAttempts() {
        timer.removeCallbacks(retryCaptions)
        captionAttempts = 0
    }

    private fun applyPreferredCaption(browser: SiteSession, model: WatchState) {
        if (!isForeground || !model.hasPlayback || model.ended || originalControls || captionAttempts >= 2) return
        val attempt = ++captionAttempts
        val preferred = preferences.getString("caption:${model.media.key}", "").orEmpty()
        val sent = browser.send("caption", model.player, mapOf("mode" to "auto", "preferred" to preferred), 7500) { result ->
            if (site !== browser || watch?.page != model.page || watch?.player != model.player ||
                captionAttempts != attempt || result.optBoolean("ok") || result.optString("reason") == "stale") return@send
            if (attempt < 2) timer.postDelayed(retryCaptions, 2200)
        }
        if (!sent && attempt < 2) timer.postDelayed(retryCaptions, 2200)
    }

    private fun rememberCaption(player: String, key: String) {
        val model = watch?.takeIf { it.player == player } ?: return
        if (key.length in 6..190 && (key.startsWith("site:") || key.startsWith("track:"))) {
            preferences.edit().putString("caption:${model.media.key}", key).apply()
        }
    }

    private fun nextEpisode() {
        if (nextPending) return
        nextPending = command("next") { result ->
            if (!result.optBoolean("ok")) message("הפרק הבא אינו זמין כרגע")
            timer.postDelayed({ nextPending = false }, 1100)
        }
        if (nextPending) dismissChrome()
    }

    private fun activate(id: String) {
        renewControls()
        when {
            id == "playback" -> controlPlayback()
            id == "next" -> nextEpisode()
            id == "quality" && !qualityRequest -> {
                val model = watch ?: return
                if (address.pointerPlayer) {
                    site?.let { showOriginalControls(it, model) }
                    return
                }
                qualityRequest = command("qualities") { result ->
                    qualityRequest = false
                    if (watch?.media != model.media || chrome?.mode != ChromeMode.ACTIONS) return@command
                    val list = result.optJSONArray("levels")
                    val options = if (list == null) emptyList() else (0 until minOf(list.length(), 32)).mapNotNull { index ->
                        list.optString(index).takeIf { it == "Auto" || it.matches(Regex("\\d{3,4}p")) }
                    }
                    val actions = options.map { "level:" + it to qualityLabel(it) } + ("servers" to "שרת צפייה")
                    show(
                        ChromeMode.QUALITY, actions,
                        "level:" + result.optString("selected"),
                    )
                }
            }
            id == "servers" && !qualityRequest -> {
                qualityRequest = command("servers") { result ->
                    qualityRequest = false
                    if (chrome?.mode != ChromeMode.QUALITY) return@command
                    val list = result.optJSONArray("servers")
                    val options = if (list == null) emptyList() else (0 until minOf(list.length(), 8)).map { index ->
                        val name = list.optString(index)
                        "server:$name" to name
                    }
                    if (options.isNotEmpty()) show(ChromeMode.SOURCES, options, "server:" + result.optString("selected"))
                    else message("לא נמצאו שרתי צפייה נוספים")
                }
            }
            id.startsWith("server:") && !qualityRequest -> {
                stopNative(true)
                nativeAttempt = null
                qualityRequest = command("server", mapOf("server" to id.substringAfter(':'))) { result ->
                    qualityRequest = false
                    if (chrome?.mode == ChromeMode.SOURCES) show(ChromeMode.ACTIONS, focus = "quality")
                    if (!result.optBoolean("ok")) message("שרת הצפייה אינו זמין כרגע")
                }
            }
            id.startsWith("level:") && !qualityRequest -> {
                val level = id.substringAfter(':')
                if (level == "2160p" && nativePlayback != null) {
                    show(ChromeMode.ACTIONS, focus = "quality")
                    return
                }
                stopNative(true)
                nativeAttempt = null
                qualityRequest = command("quality", mapOf("level" to level)) { result ->
                    qualityRequest = false
                    if (chrome?.mode == ChromeMode.QUALITY) show(ChromeMode.ACTIONS, focus = "quality")
                    if (!result.optBoolean("ok")) message("האיכות שבחרת אינה זמינה כרגע")
                }
            }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (BuildConfig.TOUCH_UI && ::stage.isInitialized) {
            val bounds = gestureBounds.takeIf { isForeground && errorView == null && site?.editing != true }
            if (mobileGestures.consumes(event, bounds) {
                    val canceled = MotionEvent.obtain(event)
                    try {
                        canceled.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(canceled)
                    } finally { canceled.recycle() }
                }) return true
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (BuildConfig.TOUCH_UI) return super.dispatchKeyEvent(event)
        if (Build.VERSION.SDK_INT < 33 && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) back()
            return true
        }
        val browser = site
        if (browser == null || browser.dead || errorView != null || !browser.connected || browser.editing) {
            return super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return super.dispatchKeyEvent(event)
        val down = event.action == KeyEvent.ACTION_DOWN
        val newPress = down && event.repeatCount == 0
        val key = event.keyCode
        val ok = key in setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
        val arrow = key in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
        val model = watch
        if (ok && !originalControls && (model?.hasPlayback == true || okPress?.key == key)) {
            playbackOk(event, model?.takeIf { it.hasPlayback })
            return true
        }
        if (model == null || !model.hasPlayback) {
            return browser.pointer.handle(event, arrow, ok) || super.dispatchKeyEvent(event)
        }
        if (key == KeyEvent.KEYCODE_INFO || key == KeyEvent.KEYCODE_I ||
            key == KeyEvent.KEYCODE_UNKNOWN && event.scanCode == 358) {
            if (newPress) {
                if (originalControls) closeOriginalControls() else showOriginalControls(browser, model)
            }
            return true
        }
        if (originalControls && (arrow || ok)) {
            if (address.pointerPlayer) {
                renewOriginalControls()
                return browser.pointer.handle(event, arrow, ok) || super.dispatchKeyEvent(event)
            }
            if (down && (event.repeatCount == 0 || arrow && event.repeatCount % 3 == 0)) {
                renewOriginalControls()
                if (ok) command("originalActivate")
                else command("originalMove", mapOf("direction" to direction(key)))
            }
            return true
        }
        when (key) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (newPress) {
                    closeOriginalControls()
                    subtitle(if (key == KeyEvent.KEYCODE_CHANNEL_UP) "next" else "previous")
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                val sign = if (key == KeyEvent.KEYCODE_DPAD_RIGHT || key == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) 1 else -1
                if (newPress) beginSeek(sign)
                else if (!down) endSeek(sign, event.isCanceled)
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (down && (event.repeatCount == 0 || event.repeatCount % 3 == 0)) {
                    if (model.prompt == PlaybackPrompt.NEXT) browser.send("move", values = mapOf("direction" to direction(key)))
                    else if (chrome?.mode in setOf(ChromeMode.ACTIONS, ChromeMode.QUALITY, ChromeMode.SOURCES)) {
                        chrome?.move(if (key == KeyEvent.KEYCODE_DPAD_UP) -1 else 1)
                        renewControls()
                    } else show(ChromeMode.ACTIONS, focus = "quality")
                }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (newPress) controlPlayback(when (key) {
                    KeyEvent.KEYCODE_MEDIA_PLAY -> "play"
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> "pause"
                    else -> "toggle"
                })
            }
            else -> return super.dispatchKeyEvent(event)
        }
        return true
    }

    private fun playbackOk(event: KeyEvent, model: WatchState?) {
        val key = event.keyCode
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0 && model != null) {
                clearOkPress()
                okPress = OkPress(key, model.page, model.player)
                timer.postDelayed(holdOk, ViewConfiguration.getLongPressTimeout().toLong())
            } else if (event.isLongPress && okPress?.key == key) activateHeldPrompt()
            return
        }
        val press = okPress?.takeIf { it.key == key } ?: return
        clearOkPress()
        if (event.isCanceled || press.handled || !press.matches(model) || model?.prompt == PlaybackPrompt.NEXT) return
        if (chrome?.mode in setOf(ChromeMode.ACTIONS, ChromeMode.QUALITY, ChromeMode.SOURCES)) chrome?.activate()
        else controlPlayback()
    }

    private fun activateHeldPrompt() {
        val press = okPress ?: return
        if (press.handled) return
        press.handled = true
        if (!press.matches(watch)) return
        command("prompt") { result ->
            if (result.optBoolean("ok") && press.matches(watch)) dismissChrome()
        }
    }

    private fun clearOkPress() {
        timer.removeCallbacks(holdOk)
        okPress = null
    }

    private fun controlPlayback(action: String = "toggle") {
        if (originalControls) renewOriginalControls()
        else if (watch?.prompt != PlaybackPrompt.NEXT) show(ChromeMode.PEEK)
        command(action) { result -> if (!result.optBoolean("ok")) message("הניגון אינו זמין כרגע") }
    }

    private fun direction(key: Int) = when (key) {
        KeyEvent.KEYCODE_DPAD_UP -> "up"
        KeyEvent.KEYCODE_DPAD_DOWN -> "down"
        KeyEvent.KEYCODE_DPAD_LEFT -> "left"
        else -> "right"
    }

    private fun back() {
        if (settingsOpen) { home(focusSettings = true); return }
        if (site == null && showingFavorites) {
            showingFavorites = false
            home(focusCollection = true)
            return
        }
        val browser = site ?: return finish()
        if (originalControls) { closeOriginalControls(); return }
        if (errorView != null || browser.dead) { home(); return }
        if (seekDirection != 0) {
            cancelSeek()
            dismissChrome()
            return
        }
        when (chrome?.mode) {
            ChromeMode.QUALITY, ChromeMode.SOURCES -> { show(ChromeMode.ACTIONS, focus = "quality"); return }
            ChromeMode.ACTIONS, ChromeMode.PEEK -> { dismissChrome(); return }
            else -> Unit
        }
        val playbackFullscreen = browser.playbackFullscreen
        if (browser.exitFullscreen() && !playbackFullscreen) return
        if (browser.editing) {
            browser.editing = false
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(browser.web.windowToken, 0)
            browser.send("back")
            immersive()
            return
        }
        if (!browser.send("back", timeout = 600) { response ->
                if (site === browser && !response.optBoolean("handled")) backHistory(browser)
            }) backHistory(browser)
    }

    private fun backHistory(browser: SiteSession) {
        if (browser.dead) { home(); return }
        saveProgress()
        if (browser.web.canGoBack()) browser.web.goBack()
        else home(watch?.media)
    }
}
