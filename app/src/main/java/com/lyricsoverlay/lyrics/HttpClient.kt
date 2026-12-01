package com.lyricsoverlay.lyrics

import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** [retryAfterSec] is the parsed Retry-After header (seconds or HTTP-date), or null. */
data class HttpResponse(val code: Int, val body: String, val retryAfterSec: Long?)

interface HttpClient {
    /** GET. Throws [IOException] on connection problems or timeouts. Must react to coroutine cancellation. */
    suspend fun get(url: String, headers: Map<String, String>): HttpResponse
}

/** Retry-After is either a number of seconds or an HTTP-date (RFC 9110). Negative or unparseable -> null/0. */
object RetryAfter {
    fun parseSeconds(header: String?, nowMs: Long): Long? {
        val v = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        v.toLongOrNull()?.let { return it.coerceAtLeast(0L) }
        return try {
            val atMs = ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            ((atMs - nowMs + 999) / 1000).coerceAtLeast(0L)
        } catch (e: DateTimeParseException) {
            null
        }
    }
}

/**
 * HttpURLConnection on a background thread. Cancelling the coroutine calls disconnect(), which makes
 * the blocked read fail immediately, so an outdated request never keeps a newer one waiting.
 */
class UrlConnectionHttpClient(
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 10_000,
    private val maxBytes: Int = 2_000_000,
) : HttpClient {

    private companion object {
        val executor = Executors.newCachedThreadPool { r -> Thread(r, "lyrics-http").apply { isDaemon = true } }
    }

    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse =
        suspendCancellableCoroutine { cont ->
            val conn = URL(url).openConnection() as HttpURLConnection
            cont.invokeOnCancellation {
                try {
                    conn.disconnect()
                } catch (e: Exception) {
                    // already closed
                }
            }
            executor.execute {
                try {
                    val response = execute(conn, headers)
                    if (cont.isActive) cont.resume(response)
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resumeWithException(t)
                } finally {
                    conn.disconnect()
                }
            }
        }

    private fun execute(conn: HttpURLConnection, headers: Map<String, String>): HttpResponse {
        conn.requestMethod = "GET"
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = true
        for ((k, v) in headers) conn.setRequestProperty(k, v)
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.use { readLimited(it) } ?: ""
        val retry = RetryAfter.parseSeconds(conn.getHeaderField("Retry-After"), System.currentTimeMillis())
        return HttpResponse(code, body, retry)
    }

    private fun readLimited(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > maxBytes) throw IOException("Response too large")
        }
        return out.toString(Charsets.UTF_8.name())
    }
}

/** Builds "App/1.2.3 (https://homepage)". Control and non-ASCII characters are dropped (header safety). */
object UserAgent {
    fun build(appName: String, version: String, homepage: String?): String {
        val url = clean(homepage.orEmpty())
        val head = "${clean(appName)}/${clean(version)}"
        return if (url.isEmpty()) "$head (Android)" else "$head ($url)"
    }

    private fun clean(s: String): String = s.filter { it.code in 0x21..0x7E }
}
