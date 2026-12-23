package com.ketvoice.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.Executors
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
}
