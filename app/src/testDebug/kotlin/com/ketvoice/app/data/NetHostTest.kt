package com.ketvoice.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** 9.3: the shared connections (Net) behave as the platform's HttpURLConnection for the callers that use them, on a real local server. */
class NetHostTest {
    /** A minimal HTTP/1.1 server that keeps connections open and counts them. */
    private class Server(private val answer: (String) -> String) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val connections = AtomicInteger(); val requests = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val address = "http://127.0.0.1:${socket.localPort}"
        init {
            thread(isDaemon = true) { while (!socket.isClosed) { val s = try { socket.accept() } catch (_: IOException) { break }; connections.incrementAndGet()
                thread(isDaemon = true) { try { s.use {
                    val input = s.getInputStream().buffered(); val out = s.getOutputStream()
                    while (true) {
                        val head = StringBuilder()
                        while (!head.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) return@use; head.append(b.toChar()) }
                        val length = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                        val body = String(input.readNBytes(length))
                        requests += head.toString() + body
                        out.write(answer(head.toString() + body).toByteArray()); out.flush()
                    }
                } } catch (_: IOException) { } } } }
        }
        override fun close() = socket.close()
    }
    private fun ok(body: String, code: String = "200 OK", more: String = "") = "HTTP/1.1 $code\r\nContent-Type: application/json\r\n${more}Content-Length: ${body.toByteArray().size}\r\n\r\n$body"
    private fun open(url: String): HttpURLConnection = NetConnection(Net.client, URL(url))

    @Test fun requestsOneAfterTheOtherShareTheirConnection() = Server { ok("{}") }.use { server ->
        repeat(5) { i ->
            val c = open("${server.address}/a$i").apply { connectTimeout = 2_000; readTimeout = 2_000; setRequestProperty("Accept", "application/json") }
            assertEquals(200, c.responseCode)
            assertEquals("{}", c.inputStream.bufferedReader().use { it.readText() })
            c.disconnect()
        }
        assertEquals("one connection for five requests", 1, server.connections.get())
        assertTrue(server.requests.all { "Accept: application/json" in it })
    }

    @Test fun aPostSendsItsBodyAndItsType() = Server { ok("""{"ok":true}""") }.use { server ->
        val c = open("${server.address}/p").apply { requestMethod = "POST"; doOutput = true; setRequestProperty("Content-Type", "application/json") }
        c.outputStream.use { it.write("""{"q":"é"}""".toByteArray()) }
        assertEquals(200, c.responseCode)
        val got = server.requests.single()
        assertTrue(got, got.startsWith("POST /p ") && "Content-Type: application/json\r\n" in got && got.contains("\"q\""))
    }

    @Test fun errorsReadAsThePlatformsDo() = Server { ok("nope", "404 Not Found") }.use { server ->
        val c = open("${server.address}/x")
        assertEquals(404, c.responseCode)
        assertTrue(runCatching { c.inputStream }.exceptionOrNull() is IOException)
        assertEquals("nope", c.errorStream.bufferedReader().use { it.readText() })
        assertEquals("application/json", c.contentType)
        c.disconnect()
    }

    @Test fun redirectsAreFollowedOnlyWhenAsked() = Server { if ("GET /from" in it) ok("", "302 Found", "Location: /to\r\n") else ok("there") }.use { server ->
        val stay = open("${server.address}/from").apply { instanceFollowRedirects = false }
        assertEquals(302, stay.responseCode); assertEquals("/to", stay.getHeaderField("Location")); stay.disconnect()
        assertEquals("there", open("${server.address}/from").inputStream.bufferedReader().use { it.readText() })
    }

    @Test fun aDeadServerFailsWithAnIOException() {
        val port = ServerSocket(0).use { it.localPort }
        val c = open("http://127.0.0.1:$port/").apply { connectTimeout = 500 }
        assertTrue(runCatching { c.responseCode }.exceptionOrNull() is IOException)
        assertNull(c.errorStream); assertNull(c.contentType)
        c.disconnect()
    }

    @Test fun stoppingFromAnotherThreadEndsTheWait() = Server { Thread.sleep(5_000); ok("late") }.use { server ->
        val c = open("${server.address}/slow").apply { readTimeout = 10_000 }
        val started = System.nanoTime()
        var failure: Throwable? = null
        val reader = thread { failure = runCatching { c.responseCode }.exceptionOrNull() }
        Thread.sleep(300); c.disconnect(); reader.join(3_000)
        assertTrue("stopped at once", !reader.isAlive && (System.nanoTime() - started) / 1_000_000 < 3_000)
        assertTrue(failure is IOException)
    }

    @Test fun requestsTogetherWaitForTheFirstConnectionOnly() = Server { ok("{}") }.use { server ->
        val pool = Executors.newFixedThreadPool(6)
        val codes = (1..6).map { i -> pool.submit<Int> { open("${server.address}/t$i").let { c -> c.responseCode.also { c.inputStream.close(); c.disconnect() } } } }.map { it.get() }
        pool.shutdown()
        assertTrue(codes.all { it == 200 })
    }

    // ---- one HTTP/2 connection for everything ------------------------------------------------------------------

    private fun h2(server: MockWebServer.() -> Unit) = MockWebServer().apply { protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE); server(); start(InetAddress.getByName("127.0.0.1"), 0) }
    private fun shared() = OkHttpClient.Builder().connectionPool(ConnectionPool()).eventListener(FirstConnection).addNetworkInterceptor(SameHostSecrets).protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE)).build()
    private fun routes(answer: (RecordedRequest) -> MockResponse) = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = answer(request) }
    private fun NetConnection.text() = try { inputStream.bufferedReader().use { it.readText() } } finally { disconnect() }
    private fun ms(from: Long) = (System.nanoTime() - from) / 1_000_000

    @Test fun aSlowAnswerHoldsNobodyBackOnTheSharedConnection() = h2 { dispatcher = routes {
        if (it.path == "/slow") MockResponse().setHeadersDelay(2, TimeUnit.SECONDS).setBody("slow") else MockResponse().setBody("quick") } }.use { server ->
        val base = shared(); val pool = Executors.newFixedThreadPool(13)
        val slow = pool.submit<String> { NetConnection(base, server.url("/slow").toUrl()).text() }
        Thread.sleep(200)
        val started = System.nanoTime()
        val quick = (1..12).map { i -> pool.submit<String> { NetConnection(base, server.url("/q$i").toUrl()).text() } }.map { it.get() }
        val took = ms(started)
        assertTrue(quick.all { it == "quick" }); assertTrue("twelve beside a slow one: $took ms", took < 1_200)
        assertEquals("slow", slow.get()); pool.shutdown()
        val sequence = (1..13).map { server.takeRequest().sequenceNumber }
        assertEquals("thirteen requests on one connection", (0..12).toSet(), sequence.toSet())
    }

    @Test fun twentyAtOnceShareTheFirstOnesConnection() = h2 { dispatcher = routes { MockResponse().setBody("x") } }.use { server ->
        FirstConnection.forget()
        val base = shared(); val pool = Executors.newFixedThreadPool(20)
        (1..20).map { i -> pool.submit<String> { NetConnection(base, server.url("/c$i").toUrl()).text() } }.forEach { assertEquals("x", it.get()) }
        pool.shutdown()
        assertEquals("connections opened", 1, (1..20).count { server.takeRequest().sequenceNumber == 0 })
    }

    @Test fun aServerThatSaysGoodbyeIsAskedOnANewConnection() = h2 {
        enqueue(MockResponse().setBody("one").setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)); enqueue(MockResponse().setBody("two")) }.use { server ->
        val base = shared()
        assertEquals("one", NetConnection(base, server.url("/1").toUrl()).text())
        assertEquals("two", NetConnection(base, server.url("/2").toUrl()).text())
        server.takeRequest(); assertEquals("on a connection of its own", 0, server.takeRequest().sequenceNumber)
    }

    /** A line that dies without a word (a carrier forgets it): the bytes go nowhere, no end is ever seen. */
    private class Relay(private val port: Int) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")); val lines = AtomicInteger(); @Volatile var dead = 0
        val address = "http://127.0.0.1:${socket.localPort}"
        init { thread(isDaemon = true) { while (!socket.isClosed) { val near = try { socket.accept() } catch (_: IOException) { break }
            val n = lines.incrementAndGet(); val far = Socket("127.0.0.1", port)
            fun pump(from: Socket, to: Socket) = thread(isDaemon = true) { runCatching { val b = ByteArray(8192)
                while (true) { val r = from.getInputStream().read(b); if (n <= dead) continue; if (r < 0) break; to.getOutputStream().write(b, 0, r) }; to.close() } }
            pump(near, far); pump(far, near) } } }
        override fun close() = socket.close()
    }

    @Test fun aLineThatDiedUnseenCostsOneRequestNotTheNext() = h2 { dispatcher = routes { MockResponse().setBody("x") } }.use { server -> Relay(server.port).use { relay ->
        val base = shared()
        assertEquals("x", NetConnection(base, URL(relay.address + "/1")).text())
        relay.dead = 1
        val lost = NetConnection(base, URL(relay.address + "/2")).apply { readTimeout = 700 }
        val started = System.nanoTime()
        assertTrue(runCatching { lost.responseCode }.exceptionOrNull() is IOException); lost.disconnect()
        assertTrue("its own time limit", ms(started) in 600..1_600)
        Thread.sleep(1_100) // The line is asked for a sign of life when a request ran out of time.
        assertEquals("x", NetConnection(base, URL(relay.address + "/3")).apply { readTimeout = 700 }.text())
        assertEquals(2, relay.lines.get())
    } }

    @Test fun afterARestOrOnAnotherNetworkConnectionsAreNew() = Server { ok("{}") }.use { server ->
        fun ask() { val c = Net.open("${server.address}/a") as NetConnection; assertEquals("{}", c.text()) }
        var now = 1_000_000L
        Net.clock = { now }
        try {
            ask(); now += 60_000; ask()
            assertEquals("a minute later, the same", 1, server.connections.get())
            now += Net.IDLE_MS + 1; ask()
            assertEquals("after a rest, a new one", 2, server.connections.get())
            Net.renew(); ask()
            assertEquals("on another network, a new one", 3, server.connections.get())
        } finally { Net.clock = System::currentTimeMillis }
    }

    @Test fun whatIsUnderWayGoesOnWhenTheNetworkChanges() = Server { Thread.sleep(600); ok("late") }.use { server ->
        val c = Net.open("${server.address}/slow") as NetConnection
        var got: String? = null
        val reader = thread { got = c.inputStream.bufferedReader().use { it.readText() } }
        Thread.sleep(200); Net.renew(); reader.join(3_000)
        assertEquals("late", got)
    }

    // ---- headers, bodies, ranges -------------------------------------------------------------------------------

    @Test fun keysAndCookiesNeverFollowARedirectionToAnotherServer() = Server { ok("there") }.use { other ->
        val elsewhere = other.address.replace("127.0.0.1", "localhost")
        Server { if ("GET /here" in it) ok("", "302 Found", "Location: /same\r\n") else ok("", "302 Found", "Location: $elsewhere/x\r\n") }.use { server ->
            val c = open("${server.address}/here")
            mapOf("Authorization" to "Bearer secret", "Cookie" to "SID=secret", "apikey" to "secret", "x-ketvoice-admin" to "secret", "User-Agent" to "Ketvoice", "Accept" to "text/plain").forEach { (k, v) -> c.setRequestProperty(k, v) }
            assertEquals("there", c.inputStream.bufferedReader().use { it.readText() })
            assertEquals("the address that answered", "$elsewhere/x", c.url.toString())
            assertEquals("the same server gets them again", 2, server.requests.count { "x-ketvoice-admin: secret" in it && "Cookie: SID=secret" in it })
            val got = other.requests.single()
            assertTrue(got, "secret" !in got && "User-Agent: Ketvoice" in got && "Accept: text/plain" in got)
        }
    }

    @Test fun compressedAnswersAreOpenedAndPartialOnesLeftAsTheyAre() {
        val zipped = java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write("plain".toByteArray()) } }.toByteArray()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Encoding", "gzip").setBody(Buffer().write(zipped)))
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 2-4/9").setBody("cde"))
            assertEquals("plain", NetConnection(Net.client, server.url("/z").toUrl()).text())
            assertEquals("gzip", server.takeRequest().getHeader("Accept-Encoding"))
            val part = NetConnection(Net.client, server.url("/r").toUrl()).apply { setRequestProperty("Range", "bytes=2-4") }
            assertEquals(206, part.responseCode); assertEquals(3L, part.contentLengthLong); assertEquals("bytes 2-4/9", part.getHeaderField("content-range"))
            assertEquals("cde", part.text())
            val asked = server.takeRequest()
            assertEquals("bytes=2-4", asked.getHeader("Range")); assertNull("a part is asked as it is", asked.getHeader("Accept-Encoding"))
        }
    }

    @Test fun nothingIsKeptOnDiskNorAnsweredFromACache() = Server { ok("{}", more = "Cache-Control: max-age=600\r\n") }.use { server ->
        repeat(2) { (Net.open("${server.address}/a") as NetConnection).text() }
        assertNull(Net.client.cache); assertEquals(2, server.requests.size)
    }

    @Test fun aNameWithAnyLetterIsSent() = Server { ok("{}") }.use { server ->
        val before = System.getProperty("http.agent")
        try {
            System.setProperty("http.agent", "Dalvik/2.1.0 (Linux; HONOR 荣耀)")
            assertEquals(200, open("${server.address}/a").responseCode)
            assertTrue(server.requests.single(), "User-Agent: Dalvik/2.1.0 (Linux; HONOR ??)" in server.requests.single())
        } finally { if (before == null) System.clearProperty("http.agent") else System.setProperty("http.agent", before) }
    }

    @Test fun aStoppedRaceClosesItsRequestAtOnce() = Server { Thread.sleep(5_000); ok("late") }.use { server ->
        val started = System.nanoTime()
        kotlinx.coroutines.runBlocking {
            val asked = launch(Dispatchers.IO) { runCatching { CancellableConnection.use({ Net.open("${server.address}/slow") }) { it.responseCode } } }
            delay(300); asked.cancel(); asked.join()
        }
        assertTrue("stopped in ${ms(started)} ms", ms(started) < 1_500)
    }
}
