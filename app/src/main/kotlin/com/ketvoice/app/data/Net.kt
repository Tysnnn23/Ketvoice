package com.ketvoice.app.data

import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * 9.2 (owner: « Améliore la rapidité de chargement »): the connections of the catalogue, the covers and Ketvoice's own services.
 * Android's own HttpURLConnection speaks HTTP/1.1 only: every request made beside another one to the same server opened
 * and secured a connection of its own (twenty covers of a page: as many handshakes). Here one HTTP/2 connection per
 * server carries them all, kept open between requests. [open] answers as a HttpURLConnection, so the callers keep their
 * time limits, headers and error handling. Playback, downloads and uploads keep the platform's connections.
 */
internal object Net {
    /** After this long without a request the line may have died unseen (a router's or a carrier's memory, the phone asleep). */
    internal const val IDLE_MS = 2 * 60_000L
    private fun pool() = ConnectionPool(6, IDLE_MS, TimeUnit.MILLISECONDS)

    private val first = lazy { OkHttpClient.Builder().connectionPool(pool()).eventListener(FirstConnection).addNetworkInterceptor(SameHostSecrets).build() }
    private var kept: OkHttpClient? = null
    private var usedAt = 0L
    /** The clock on the wall: the other ones, the pool's with them, stop while the phone sleeps. */
    internal var clock: () -> Long = System::currentTimeMillis

    /** The connections of now: after [IDLE_MS] at rest, new ones rather than a request lost on a dead one until its time limit. */
    val client: OkHttpClient @Synchronized get() {
        val now = clock()
        if (kept != null && now - usedAt !in 0..IDLE_MS) renew()
        usedAt = now
        return kept ?: first.value.also { kept = it }
    }

    /**
     * The network changed (NetWatch): what comes next opens its own connection on the new one. What is under way goes on
     * where it is: Android keeps the former network a while, or ends its sockets at once.
     */
    @Synchronized fun renew() {
        val old = kept ?: return
        kept = old.newBuilder().connectionPool(pool()).build()
        FirstConnection.forget()
        runCatching { old.connectionPool.evictAll() }
    }

    /** Replaced by the host tests (FakeNet). */
    @Volatile internal var opener: (URL) -> HttpURLConnection = { NetConnection(client, it) }

    fun open(url: String): HttpURLConnection = open(URL(url))
    fun open(url: URL): HttpURLConnection = opener(url)
}

/** A redirection to another server never carries what was meant for the first one: its keys, sessions and cookies stay behind. */
internal object SameHostSecrets : Interceptor {
    private val plain = setOf("host", "connection", "accept", "accept-encoding", "accept-language", "user-agent", "content-type", "content-length", "transfer-encoding", "range")
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host == chain.call().request().url.host) return chain.proceed(request)
        val clean = request.newBuilder()
        request.headers.names().filter { it.lowercase() !in plain }.forEach { clean.removeHeader(it) }
        return chain.proceed(clean.build())
    }
}

/**
 * The first request to a server opens its connection; those that come meanwhile wait for it and share it, instead of each
 * securing one that is thrown away a moment later (twenty covers, from a fast line: 360 ms, then 234 ms). They wait for
 * the connection only, never for the answer, and no longer than [WAIT_MS].
 */
internal object FirstConnection : EventListener() {
    private const val WAIT_MS = 1_500L
    private class Opening { val done = java.util.concurrent.CountDownLatch(1); @Volatile var usedAt = now() }
    private val servers = java.util.concurrent.ConcurrentHashMap<String, Opening>()
    private fun now() = System.nanoTime() / 1_000_000

    /** Returns at once when [stopped]. */
    fun await(host: String, stopped: () -> Boolean = { false }) {
        val known = servers.compute(host) { _, o -> o?.takeIf { now() - it.usedAt < Net.IDLE_MS } } ?: run {
            // This one opens it.
            servers.putIfAbsent(host, Opening()) ?: return
        }
        known.usedAt = now()
        val until = now() + WAIT_MS
        while (!stopped() && now() < until) if (known.done.await(50, TimeUnit.MILLISECONDS)) return
    }

    fun forget() = servers.values.toList().forEach { it.done.countDown() }.also { servers.clear() }

    private fun opened(call: Call) { servers[call.request().url.host]?.done?.countDown() }
    override fun connectionAcquired(call: Call, connection: Connection) = opened(call)
    override fun callEnd(call: Call) = opened(call)
    override fun callFailed(call: Call, ioe: IOException) {
        // The next one tries again in front.
        servers.remove(call.request().url.host)?.done?.countDown()
    }
}

/** One request of [base] seen as a HttpURLConnection: sent when its answer is first asked for. */
internal class NetConnection(private val base: OkHttpClient, url: URL) : HttpURLConnection(url) {
    private val sent = LinkedHashMap<String, String>()
    private var body: ByteArrayOutputStream? = null
    private var failure: IOException? = null
    private var response: Response? = null
    @Volatile private var call: Call? = null
    @Volatile private var stopped = false
    private val owner = Thread.currentThread()

    override fun usingProxy() = false
    override fun connect() { answer() }
    override fun setRequestProperty(key: String, value: String?) { sent.keys.removeAll { it.equals(key, true) }; if (value != null) sent[key] = value }
    override fun addRequestProperty(key: String, value: String?) = setRequestProperty(key, value)
    override fun getRequestProperty(key: String): String? = sent.entries.firstOrNull { it.key.equals(key, true) }?.value
    override fun getRequestProperties(): Map<String, List<String>> = sent.mapValues { listOf(it.value) }
    override fun getOutputStream(): OutputStream = body ?: ByteArrayOutputStream().also { body = it; if (method == "GET") method = "POST" }

    private fun answer(): Response {
        response?.let { return it }
        failure?.let { throw it }
        try {
            if (stopped) throw IOException("Canceled")
            val target = url.toString().toHttpUrlOrNull() ?: throw MalformedURLException("Unsupported address")
            val client = base.newBuilder().followRedirects(instanceFollowRedirects).followSslRedirects(false)
                .connectTimeout(connectTimeout.toLong(), TimeUnit.MILLISECONDS).readTimeout(readTimeout.toLong(), TimeUnit.MILLISECONDS)
                .writeTimeout(readTimeout.toLong(), TimeUnit.MILLISECONDS).build()
            val request = Request.Builder().url(target)
            sent.forEach { (key, value) -> request.header(key, value) }
            // The platform's own name, as its connections send it when the caller gives none (a phone's name may hold any letter).
            if (getRequestProperty("User-Agent") == null) System.getProperty("http.agent")
                ?.let { name -> request.header("User-Agent", name.map { if (it in ' '..'~') it else '?' }.joinToString("")) }
            val bytes = body?.toByteArray() ?: ByteArray(0).takeIf { method == "POST" || method == "PUT" }
            request.method(method, bytes?.toRequestBody(null))
            val next = client.newCall(request.build()).also { call = it }
            FirstConnection.await(target.host) { stopped }
            if (stopped) next.cancel()
            return next.execute().also { response = it; connected = true; url = it.request.url.toUrl() }
        } catch (refused: IllegalArgumentException) {
            throw IOException(refused.message, refused).also { failure = it }
        } catch (failed: IOException) { failure = failed; throw failed }
    }

    override fun getResponseCode(): Int = answer().code.also { responseCode = it }
    override fun getResponseMessage(): String = answer().message
    override fun getInputStream(): InputStream {
        val r = answer()
        if (r.code >= 400) throw FileNotFoundException("HTTP ${r.code}")
        return r.body!!.byteStream()
    }
    override fun getErrorStream(): InputStream? = response?.takeIf { it.code >= 400 }?.body?.byteStream()

    // As the platform's: a header asked for sends the request, and a failure reads as an absent header.
    private fun headers() = runCatching { answer().headers }.getOrNull()
    override fun getHeaderField(name: String?): String? = name?.let { headers()?.get(it) }
    override fun getHeaderField(n: Int): String? = headers()?.let { if (n in 0 until it.size) it.value(n) else null }
    override fun getHeaderFieldKey(n: Int): String? = headers()?.let { if (n in 0 until it.size) it.name(n) else null }
    override fun getHeaderFields(): Map<String, List<String>> = headers()?.toMultimap().orEmpty()

    /** Ends the request, from any thread. An answer read to its end leaves the connection open for the next request. */
    override fun disconnect() {
        stopped = true
        if (Thread.currentThread() === owner) response?.let { runCatching { it.close() }; return }
        call?.cancel()
    }
}
