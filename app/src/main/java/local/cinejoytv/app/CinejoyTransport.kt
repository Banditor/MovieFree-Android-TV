package local.cinejoytv.app

import android.os.SystemClock
import android.webkit.WebResourceResponse
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import okio.Buffer
import okio.ForwardingSource
import okio.buffer

/**
 * WebView resolves public Cinejoy and CDN endpoints through AdGuard Family DoH.
 * CONNECT carries the browser's original TLS session and leaves trust decisions to WebView.
 */
internal class CinejoyTransport : AutoCloseable {
    private val dnsClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()
    private val dns = DnsOverHttps.Builder()
        .client(dnsClient)
        .url("https://family.adguard-dns.com/dns-query".toHttpUrl())
        .includeIPv6(false)
        .build()
    private data class AddressSet(val addresses: List<InetAddress>, val expires: Long)
    private val addresses = ConcurrentHashMap<String, AddressSet>()
    private val directoryClient = dnsClient.newBuilder()
        .dns(object : Dns {
            override fun lookup(hostname: String) = resolve(hostname)
        })
        .followSslRedirects(false)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()
    private val probeClient = directoryClient.newBuilder()
        .callTimeout(6, TimeUnit.SECONDS)
        .build()
    val mediaClient: OkHttpClient = directoryClient.newBuilder()
        .followRedirects(true)
        .callTimeout(0, TimeUnit.SECONDS)
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            if (!allowedMediaUrl(chain.request().url)) throw IOException("Public HTTPS media required")
            chain.proceed(chain.request())
        }
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (response.isRedirect) {
                val next = response.header("Location")?.let(response.request.url::resolve)
                if (next == null || !allowedMediaUrl(next)) {
                    response.close()
                    throw IOException("Blocked media redirect")
                }
            }
            val body = response.body
            if (body == null) response else response.newBuilder().body(object : ResponseBody() {
                private val counted = object : ForwardingSource(body.source()) {
                    override fun read(sink: Buffer, byteCount: Long): Long = super.read(sink, byteCount).also {
                        if (it > 0) received.addAndGet(it)
                    }
                }.buffer()
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun source() = counted
            }).build()
        }
        .build()
    private val clientLimit = Semaphore(48)
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val received = AtomicLong()
    private val listener = ServerSocket(0, 48, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    private val workers = Executors.newCachedThreadPool { work ->
        Thread(work, "Cinejoy transport").apply { isDaemon = true }
    }
    val bytesReceived: Long get() = received.get()

    init {
        workers.execute(::accept)
    }

    fun install(executor: Executor, ready: Runnable): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return false
        val config = ProxyConfig.Builder()
            .addProxyRule("http://127.0.0.1:" + listener.localPort)
            .removeImplicitRules()
            .build()
        ProxyController.getInstance().setProxyOverride(config, executor, ready)
        return true
    }

    fun refreshSite(excluded: Set<String>, allowAlternatives: Boolean, requested: Catalog?): SourceChoice? {
        val listed = CinejoyAddress.directory(getText(DIRECTORY_URL, 1_250_000))
        val directory = if (requested != null) SourceDirectory(null, listed.alternatives.filter { it.catalog == requested }) else listed
        return chooseSource(directory, excluded, allowAlternatives) { candidate, primary ->
            try {
                if (candidate.sevenMovies && !primary) PlayerContract.sevenMovies { path ->
                    val origin = if (path == "/embed2/play") checkNotNull(CinejoyAddress.parse("https://embed.vidrift.net/"))
                        else candidate
                    getText(origin.home.dropLast(1) + path, 524_288, origin)
                } else PlayerContract.matches(primary, candidate.catalog) { path ->
                    val limit = if (path == "/") 65_536 else 262_144
                    getText(candidate.home.dropLast(1) + path, limit, candidate)
                }
            } catch (_: IOException) {
                false
            }
        }
    }

    fun readHebrewSubtitle(url: String): WebResourceResponse? {
        val origin = hebrewSubtitleOrigin(url) ?: return null
        return runCatching {
            val request = Request.Builder().url(origin.toString()).get().build()
            directoryClient.newCall(request).execute().use { response ->
                if (response.code != 200) return@use null
                val source = response.body?.source() ?: return@use null
                if (source.request(2_000_001L)) return@use null
                val decoded = decodeHebrewSubRip(source.readByteArray()) ?: return@use null
                WebResourceResponse("text/plain", "UTF-8", 200, "OK",
                    mapOf("Access-Control-Allow-Origin" to "*"),
                    ByteArrayInputStream(decoded.toByteArray(Charsets.UTF_8)))
            }
        }.getOrNull()
    }

    private fun getText(
        url: String, maxBytes: Int, candidate: CinejoyAddress? = null,
    ): String {
        var target = url.toHttpUrl()
        val client = if (candidate == null) directoryClient else probeClient
        repeat(3) {
            if (Thread.currentThread().isInterrupted || listener.isClosed) throw IOException("Cancelled")
            val request = Request.Builder().url(target).get().build()
            client.newCall(request).execute().use { response ->
                if (response.code in setOf(301, 302, 303, 307, 308)) {
                    val next = response.header("Location")?.let(target::resolve)
                    if (candidate == null || next == null || !candidate.contains(next.toString()) ||
                        next.encodedPath != target.encodedPath || next.query != null || next.fragment != null) {
                        throw IOException("Unexpected redirect")
                    }
                    target = next
                } else {
                    if (response.code != 200) throw IOException("HTTP " + response.code)
                    val body = response.body ?: throw IOException("Empty response")
                    val type = body.contentType()?.subtype
                    if (candidate != null && (if (!target.encodedPath.endsWith(".js")) type != "html"
                            else type !in setOf("javascript", "x-javascript", "ecmascript"))) {
                        throw IOException("Unexpected content")
                    }
                    val source = body.source()
                    if (source.request(maxBytes + 1L)) throw IOException("Response exceeded the limit")
                    return source.readUtf8()
                }
            }
        }
        throw IOException("Too many redirects")
    }

    fun release(executor: Executor) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            ProxyController.getInstance().clearProxyOverride(executor) {}
        }
        workers.execute(::close)
    }

    private fun accept() {
        while (!listener.isClosed) {
            val client = try {
                listener.accept()
            } catch (_: IOException) {
                return
            }
            if (!clientLimit.tryAcquire()) {
                closeSocket(client)
                continue
            }
            sockets.add(client)
            try {
                workers.execute { serve(client) }
            } catch (_: RejectedExecutionException) {
                closeSocket(client)
                clientLimit.release()
            }
        }
    }

    private fun serve(client: Socket) {
        var remote: Socket? = null
        var established = false
        try {
            client.tcpNoDelay = true
            client.soTimeout = 10_000
            val input = BufferedInputStream(client.getInputStream())
            val host = readDestination(input)
            val upstream = connect(host)
            remote = upstream
            val output = client.getOutputStream()
            output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII))
            output.flush()
            established = true
            client.soTimeout = 120_000
            workers.execute {
                try {
                    input.copyTo(upstream.getOutputStream(), 32_768)
                    upstream.shutdownOutput()
                } catch (_: IOException) {
                    closeSocket(upstream)
                }
            }
            copyDownstream(upstream.getInputStream(), output)
        } catch (_: RejectedExecutionException) {
            // The activity closed while the connection was starting.
        } catch (_: IOException) {
            if (!established) runCatching {
                client.getOutputStream().write(
                    "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII),
                )
            }
        } finally {
            remote?.let(::closeSocket)
            closeSocket(client)
            clientLimit.release()
        }
    }

    private fun resolve(host: String): List<InetAddress> {
        if (CinejoyAddress.parse("https://$host/") == null) throw UnknownHostException(host)
        val now = SystemClock.elapsedRealtime()
        if (addresses.size > 400) addresses.entries.removeIf { it.value.expires <= now }
        return addresses.compute(host) { _, cached ->
            if (cached != null && cached.expires > now) cached
            else {
                val resolved = dns.lookup(host).filter(::publicIpv4).distinct()
                if (resolved.isEmpty()) throw UnknownHostException(host)
                AddressSet(resolved, SystemClock.elapsedRealtime() + 60_000)
            }
        }?.addresses.orEmpty()
    }

    private fun connect(host: String): Socket {
        for (address in resolve(host).take(3)) {
            if (listener.isClosed) throw IOException("Transport closed")
            val remote = Socket()
            sockets.add(remote)
            try {
                remote.connect(InetSocketAddress(address, 443), 5000)
                remote.tcpNoDelay = true
                remote.soTimeout = 120_000
                return remote
            } catch (_: IOException) {
                closeSocket(remote)
            }
        }
        throw IOException("No reachable HTTPS endpoint")
    }

    private fun copyDownstream(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(32_768)
        while (true) {
            val size = input.read(buffer)
            if (size < 0) return
            output.write(buffer, 0, size)
            received.addAndGet(size.toLong())
        }
    }

    private fun closeSocket(socket: Socket) {
        sockets.remove(socket)
        runCatching { socket.close() }
    }

    override fun close() {
        runCatching { listener.close() }
        sockets.forEach(::closeSocket)
        dnsClient.dispatcher.cancelAll()
        dnsClient.connectionPool.evictAll()
        workers.shutdownNow()
    }
}

private val connectLine = Regex("CONNECT ([A-Za-z0-9.-]{3,253}):443 HTTP/1\\.[01]")
private val hostnameLabel = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

private fun readDestination(input: InputStream): String {
    val prefix = ByteArrayOutputStream(256)
    var tail = 0
    for (i in 0 until 12_288) {
        val byte = input.read()
        if (byte < 0) break
        prefix.write(byte)
        tail = (tail shl 8) or byte
        if (tail != 0x0d0a0d0a) continue
        val line = prefix.toString(Charsets.US_ASCII.name()).substringBefore("\r\n")
        val host = connectLine.matchEntire(line)?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: break
        val labels = host.split('.')
        if (labels.size < 2 || labels.last().none(Char::isLetter) || labels.any { !hostnameLabel.matches(it) }) break
        return host
    }
    throw IOException("HTTPS CONNECT required")
}

internal fun allowedMediaUrl(url: HttpUrl): Boolean =
    url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
        CinejoyAddress.parse("https://" + url.host + "/") != null

internal fun publicIpv4(address: InetAddress): Boolean {
    val ip = address.address
    if (ip.size != 4) return false
    val first = ip[0].toInt() and 255
    val second = ip[1].toInt() and 255
    val third = ip[2].toInt() and 255
    return when (first) {
        0, 10, 127 -> false
        100 -> second !in 64..127
        169 -> second != 254
        172 -> second !in 16..31
        192 -> second != 168 && (second != 0 || third !in setOf(0, 2))
        198 -> second !in 18..19 && (second != 51 || third != 100)
        203 -> second != 0 || third != 113
        else -> first < 224
    }
}
