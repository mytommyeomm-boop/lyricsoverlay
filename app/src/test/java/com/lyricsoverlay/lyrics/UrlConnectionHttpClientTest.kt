package com.lyricsoverlay.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Uses real sockets on 127.0.0.1; no internet needed. */
class UrlConnectionHttpClientTest {
    private val client = UrlConnectionHttpClient(connectTimeoutMs = 3_000, readTimeoutMs = 3_000)

    private fun get(c: UrlConnectionHttpClient, server: TinyServer, path: String = "/api/get") =
        runBlocking { c.get(server.url(path), mapOf("User-Agent" to "TestAgent/1.0 (https://example.org)")) }

    @Test fun readsStatusAndBodyAndSendsHeaders() {
        TinyServer { httpReply(200, "OK", """{"hello":"wörld"}""") }.use { server ->
            val r = get(client, server)
            assertEquals(200, r.code)
            assertEquals("""{"hello":"wörld"}""", r.body)
            assertNull(r.retryAfterSec)
            assertTrue(server.headerLines.any { it.equals("User-Agent: TestAgent/1.0 (https://example.org)", ignoreCase = true) })
        }
    }

    @Test fun errorStatusStillReturnsItsBody() {
        TinyServer { httpReply(404, "Not Found", """{"name":"TrackNotFound"}""") }.use { server ->
            val r = get(client, server)
            assertEquals(404, r.code)
            assertTrue(r.body.contains("TrackNotFound"))
        }
    }

    @Test fun parsesRetryAfterSecondsOn503() {
        TinyServer { httpReply(503, "Service Unavailable", "busy", "Retry-After: 7") }.use { server ->
            val r = get(client, server)
            assertEquals(503, r.code)
            assertEquals(7L, r.retryAfterSec)
        }
    }

    @Test fun parsesRetryAfterHttpDateOn429() {
        val date = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(30))
        TinyServer { httpReply(429, "Too Many Requests", "", "Retry-After: $date") }.use { server ->
            val r = get(client, server)
            assertEquals(429, r.code)
            val seconds = r.retryAfterSec
            assertTrue("was $seconds", seconds != null && seconds in 25L..31L)
        }
    }

    @Test fun refusedConnectionIsAnIOException() {
        val port = ServerSocket(0).use { it.localPort } // closed again: nothing listens there
        try {
            runBlocking { client.get("http://127.0.0.1:$port/", emptyMap()) }
            fail("expected IOException")
        } catch (e: IOException) {
            // expected: reported as a network failure, never as "not found"
        }
    }

    @Test fun readTimeoutIsAnIOException() {
        TinyServer { null }.use { server ->
            val c = UrlConnectionHttpClient(connectTimeoutMs = 2_000, readTimeoutMs = 300)
            try {
                get(c, server)
                fail("expected IOException")
            } catch (e: IOException) {
                // expected
            }
        }
    }

    @Test fun tooLargeResponseIsRejected() {
        TinyServer { httpReply(200, "OK", "x".repeat(5_000)) }.use { server ->
            val c = UrlConnectionHttpClient(maxBytes = 1_000)
            try {
                get(c, server)
                fail("expected IOException")
            } catch (e: IOException) {
                // expected
            }
        }
    }

    @Test fun cancellingAHungRequestReturnsPromptly() {
        runBlocking {
            TinyServer { null }.use { server ->
                val slow = UrlConnectionHttpClient(connectTimeoutMs = 5_000, readTimeoutMs = 30_000)
                val job = launch(Dispatchers.Default) { slow.get(server.url("/"), emptyMap()) }
                withTimeout(3_000) { while (server.connections.get() == 0) delay(20) }
                val start = System.nanoTime()
                withTimeout(3_000) { job.cancelAndJoin() }
                val tookMs = (System.nanoTime() - start) / 1_000_000
                assertTrue("cancel took $tookMs ms", tookMs < 2_000)
                assertTrue(job.isCancelled)
            }
        }
    }
}
