package local.cinejoytv.app

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.SafeBrowsingResponse
import android.webkit.ServiceWorkerController
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

internal class SiteSession(
    context: Context,
    private val address: CinejoyAddress,
    private val handler: Handler,
    private val onRoute: (String) -> Unit,
    private val onWatch: (String, JSONObject) -> Unit,
    private val onBrowse: () -> Unit,
    private val onNativeSeek: (String, Double) -> Unit,
    private val onNativeControl: (String, String, Double) -> Unit,
    private val onCaptionSelected: (String, String) -> Unit,
    private val onLoading: (Boolean) -> Unit,
    private val onError: (String, Boolean) -> Unit,
    private val onFullscreen: (Boolean) -> Unit,
    private val onRotate: (String, String) -> Unit,
) : FrameLayout(context) {
    private data class Request(val callback: (JSONObject) -> Unit)

    val web = WebView(context)
    val pointer = CatalogPointer(web)
    private val requests = mutableMapOf<Int, Request>()
    private var requestId = 0
    private var frameId = ""
    private var framePage = ""
    @Volatile private var watchDocument = ""
    @Volatile var subtitleReader: ((String) -> WebResourceResponse?)? = null
    var mediaSource: String? = null
        private set
    private var reply: JavaScriptReplyProxy? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var fullscreenPlayer = ""
    private var fullscreenPending = false
    var playbackFullscreen = false
        private set
    private val clearFullscreenPending = Runnable { fullscreenPending = false }
    private var mainError = false
    private val loadTimeout = Runnable {
        if (!dead && !mainError) {
            if (!connected) fail("האתר לא הגיב בזמן.", recover = true)
            else {
                // A successful HTTP response and our injected 'ready' event can still mean a blank SPA.
                val current = frameId
                web.evaluateJavascript("!!document.querySelector('a[href],button,input,iframe,video,[role=button]')") {
                    if (it == "false" && current == frameId) fail("ממשק האתר לא נטען.", recover = true)
                }
            }
        }
    }
    private var firstCommit = true
    var editing = false
        set(value) {
            field = value
            if (value) pointer.stop()
        }
    var dead = false
        private set
    var supportsControls = false
        private set
    val connected: Boolean get() = reply != null && !dead
    val page: String get() = framePage.ifBlank { web.url.orEmpty() }

    init {
        setBackgroundColor(Color.BLACK)
        addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(pointer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        web.setBackgroundColor(Color.BLACK)
        web.isFocusable = true
        web.isFocusableInTouchMode = true
        web.importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        web.setOnLongClickListener { true }
        web.setDownloadListener { _, _, _, _, _ -> }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        ServiceWorkerController.getInstance().serviceWorkerWebSettings.apply {
            allowFileAccess = false
            allowContentAccess = false
        }
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            javaScriptCanOpenWindowsAutomatically = false
            // Route new windows to WebChromeClient's default denial, never into the current page.
            setSupportMultipleWindows(true)
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = BuildConfig.TOUCH_UI
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val blocked = !address.allowsNavigation(request.url.toString(), request.isForMainFrame)
                if (blocked && request.isForMainFrame && request.isRedirect && !connected) {
                    fail("האתר הפנה לכתובת אחרת.", recover = true)
                }
                return blocked
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (!address.allowsNavigation(request.url.toString(), request.isForMainFrame)) {
                    return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), null)
                }
                val route = watchDocument
                if (route.isNotEmpty() && !request.isForMainFrame && request.method == "GET" &&
                    request.url.host == "subs2.wing.st") {
                    subtitleReader?.invoke(request.url.toString())?.let { return it }
                }
                val source = if (BuildConfig.TOUCH_UI) null else nativeMaster(request.url.toString())
                if (route.isNotEmpty() && source != null) handler.post {
                    if (!dead && watchDocument == route) mediaSource = source
                }
                return null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (dead || mainError) return
                if (!address.contains(url)) {
                    view.stopLoading()
                    fail("הניווט מחוץ לכתובת Cinejoy נחסם.")
                    return
                }
                disconnect()
                handler.postDelayed(loadTimeout, 20_000)
                onRoute(url)
                onLoading(true)
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                if (dead || mainError) return
                if (firstCommit && address.contains(url)) {
                    view.clearHistory()
                    firstCommit = false
                }
                onLoading(false)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (dead || mainError) return
                onLoading(false)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail("לא ניתן להתחבר לאתר כרגע.",
                    recover = error.errorCode in setOf(ERROR_HOST_LOOKUP, ERROR_CONNECT, ERROR_IO,
                        ERROR_TIMEOUT, ERROR_REDIRECT_LOOP, ERROR_PROXY_AUTHENTICATION, ERROR_UNKNOWN))
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                if (request.isForMainFrame && error.statusCode >= 400) {
                    val root = request.url.path.orEmpty() in setOf("", "/")
                    fail("האתר החזיר שגיאה (" + error.statusCode + ").",
                        recover = error.statusCode >= 500 || error.statusCode == 408 ||
                            address.catalog != null && error.statusCode == 403 ||
                            root && error.statusCode in setOf(404, 410))
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if (error.url == view.url || error.url == view.originalUrl) {
                    fail("לא ניתן לאמת את החיבור המאובטח לאתר.")
                }
            }

            override fun onSafeBrowsingHit(
                view: WebView, request: WebResourceRequest, threatType: Int, callback: SafeBrowsingResponse,
            ) {
                callback.backToSafety(false)
                if (request.isForMainFrame) fail("העמוד נחסם על ידי הגלישה הבטוחה.")
            }

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                fail("רכיב הדפדפן נסגר. אפשר לטעון אותו מחדש.")
                dispose()
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()

            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
                callback.invoke(origin, false, false)

            override fun onShowFileChooser(
                webView: WebView, filePathCallback: ValueCallback<Array<Uri>>, fileChooserParams: FileChooserParams,
            ): Boolean {
                filePathCallback.onReceiveValue(null)
                return true
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customView = view
                customCallback = callback
                playbackFullscreen = fullscreenPending
                fullscreenPending = false
                addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                web.visibility = GONE
                onFullscreen(true)
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            supportsControls = true
            WebViewCompat.addWebMessageListener(web, "CinejoyTvHost", address.origins) { view, message, origin, main, handle ->
                if (!dead && !mainError && main && view === web && message.type == WebMessageCompat.TYPE_STRING) {
                    receive(origin, message.data, handle)
                }
            }
            fun script(vararg names: String): String {
                val source = names.joinToString("\n") { asset ->
                    context.assets.open(asset).bufferedReader().use { it.readText() }
                }
                return "(() => {\nconst movieFreeTouchPlayback = ${BuildConfig.TOUCH_UI};\n$source\n})();"
            }
            if (address.sevenMovies) {
                // Only the top-level site has a WebMessageListener. The embedded player has none.
                WebViewCompat.addDocumentStartJavaScript(web, script("seven-catalog.js"), address.origins)
                WebViewCompat.addDocumentStartJavaScript(web,
                    script("site-navigation.js", "subtitle-text.js", "seven-player.js"), setOf("https://embed.vidrift.net"))
            } else WebViewCompat.addDocumentStartJavaScript(web,
                script("site-navigation.js", "subtitle-text.js", "site-player.js"), address.origins)
        }
    }

    fun open(url: String) {
        if (!address.contains(url)) return
        handler.postDelayed(loadTimeout, 20_000)
        web.loadUrl(url)
        web.requestFocus()
    }

    fun preferPlaybackFullscreen(player: String) {
        if (customView != null || fullscreenPlayer == player) return
        fullscreenPlayer = player
        send("prepareFullscreen", player) { result ->
            if (dead || fullscreenPlayer != player || customView != null || !result.optBoolean("ok")) return@send
            fullscreenPending = true
            handler.removeCallbacks(clearFullscreenPending)
            handler.postDelayed(clearFullscreenPending, 2000)
            // The page prepares a hit target for WebView's fullscreen activation.
            web.tapAt(web.width / 2f, web.height / 2f)
        }
    }

    fun resetPlaybackFullscreen() {
        fullscreenPlayer = ""
        fullscreenPending = false
        handler.removeCallbacks(clearFullscreenPending)
        if (playbackFullscreen) exitFullscreen()
    }

    fun overlayNativePlayback(show: Boolean) {
        val color = if (show) Color.TRANSPARENT else Color.BLACK
        setBackgroundColor(color)
        web.setBackgroundColor(color)
    }

    fun send(
        command: String,
        player: String? = null,
        values: Map<String, Any?> = emptyMap(),
        timeout: Long = 3700,
        done: ((JSONObject) -> Unit)? = null,
    ): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return false
        val target = reply ?: return false
        val objectToSend = JSONObject().put("command", command).put("document", frameId).put("page", framePage)
        player?.let { objectToSend.put("player", it) }
        values.forEach { (key, value) -> objectToSend.put(key, value ?: JSONObject.NULL) }
        val id = if (done == null) null else ++requestId
        if (id != null && done != null) {
            objectToSend.put("request", id)
            requests[id] = Request(done)
            handler.postDelayed({
                requests.remove(id)?.callback?.invoke(JSONObject().put("ok", false).put("reason", "timeout"))
            }, timeout)
        }
        return try {
            target.postMessage(objectToSend.toString())
            true
        } catch (_: IllegalStateException) {
            if (id != null) requests.remove(id)
            false
        }
    }

    private fun receive(origin: Uri, payload: String?, handle: JavaScriptReplyProxy) {
        if (payload == null || payload.length > 32_000 || !address.contains(origin.toString())) return
        val data = runCatching { JSONObject(payload) }.getOrNull() ?: return
        val page = data.optString("page")
        val parsed = httpsUri(page) ?: return
        if (!address.contains(page) || !parsed.host.equals(origin.host, true)) return
        val id = data.optString("document")
        if (id.length !in 1..40) return
        val type = data.optString("type")
        if (type == "ready") {
            if (frameId == id && framePage == page) return
            if (frameId.isNotEmpty() && frameId != id) return
            frameId = id
            framePage = page
            watchDocument = page.takeIf { Media.from(it) != null }.orEmpty()
            mediaSource = null
            reply = handle
            editing = false
            requests.clear()
            onRoute(page)
            onLoading(false)
            return
        }
        if (id != frameId || page != framePage) return
        when (type) {
            "watch" -> onWatch(page, data)
            "stream" -> if (!BuildConfig.TOUCH_UI) nativeMaster(data.optString("url"))?.let { mediaSource = it }
            "nativeSeek" -> if (!BuildConfig.TOUCH_UI) onNativeSeek(data.optString("player"), data.optDouble("seconds"))
            "nativeControl" -> if (!BuildConfig.TOUCH_UI) onNativeControl(
                data.optString("player"), data.optString("action"), data.optDouble("value"),
            )
            "captionSelected" -> onCaptionSelected(data.optString("player"), data.optString("key"))
            "rotate" -> onRotate(page, data.optString("player"))
            "browse" -> onBrowse()
            "result" -> requests.remove(data.optInt("request"))?.callback?.invoke(data)
            "editingStarted" -> editing = true
            "editingEnded" -> editing = false
        }
    }

    private fun disconnect() {
        handler.removeCallbacks(loadTimeout)
        frameId = ""
        framePage = ""
        watchDocument = ""
        mediaSource = null
        reply = null
        requests.clear()
        editing = false
        pointer.show(false)
    }

    private fun fail(message: String, recover: Boolean = false) {
        if (dead || mainError) return
        mainError = true
        disconnect()
        onLoading(false)
        onError(message, recover)
    }

    fun exitFullscreen(): Boolean {
        val view = customView ?: return false
        removeView(view)
        customView = null
        playbackFullscreen = false
        if (!dead) web.visibility = VISIBLE
        val callback = customCallback
        customCallback = null
        callback?.onCustomViewHidden()
        onFullscreen(false)
        return true
    }

    fun dispose() {
        if (dead) return
        dead = true
        disconnect()
        resetPlaybackFullscreen()
        exitFullscreen()
        removeView(web)
        web.destroy()
    }
}
