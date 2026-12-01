package com.lyricsoverlay.lyrics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import kotlin.random.Random

/**
 * https://lrclib.net : free, no API key. Endpoints: GET /api/get (exact: track, artist, album, duration)
 * and GET /api/search. Every record is verified by [LyricsMatcher] before it is used.
 *
 * Request policy:
 * - At most [maxRequests] HTTP requests per song (retries included), spaced by [minIntervalMs].
 * - The exact endpoint (/api/get) is used only when title, artist and album are known and the duration is
 *   [MIN_EXACT_DURATION_SEC]..[MAX_EXACT_DURATION_SEC] s. LRCLIB documents `duration` as "between 1 and 3600"
 *   and answers anything else with HTTP 400 ValidationError, so an unknown or longer duration always goes
 *   to search instead. HTTP 400 is a [FailureKind.BAD_RESPONSE] failure, never "not found".
 * - HTTP 429 and 503 are handled by one rule ([serverRequestedWait]): the full Retry-After (seconds, or an
 *   HTTP-date) is honoured, with no upper clamp (a lower clamp would mean retrying too early; only a
 *   30-day sanity bound protects against overflow), and a random jitter of up to [RetryDelay.MAX_JITTER_FRACTION]
 *   of that time is added AFTER it. The jittered total is used for the one inline wait, for the provider block
 *   and for the retryAfterMs reported to the caller, so nothing retries earlier and nothing waits twice.
 *   If the required Retry-After is at most [MAX_INLINE_WAIT_MS] the request is retried once after waiting;
 *   otherwise the provider reports a failure and refuses further requests until the time has passed.
 * - 502/504 and 503 without Retry-After are retried once after [TRANSIENT_BACKOFF_MS].
 * - Network errors are not retried here (the engine retries when the connection returns).
 * - Server/network/parse problems are always Failure, never NotFound.
 */
class LrclibProvider(
    private val http: HttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val minIntervalMs: Long = 500L,
    private val maxRequests: Int = 4,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    /** Returns a fraction in [0, 1] that scales the Retry-After jitter. Injectable so tests are deterministic. */
    private val jitter: () -> Double = { Random.nextDouble() },
) : LyricsProvider {

    companion object {
        const val DEFAULT_BASE_URL = "https://lrclib.net/api"
        const val DEFAULT_USER_AGENT = "LyricsOverlay/unknown (Android)"
        const val MIN_EXACT_DURATION_SEC = 1
        /** LRCLIB docs, GET /api/get: duration "must be between 1 and 3600". */
        const val MAX_EXACT_DURATION_SEC = 3_600
        /** Sanity bound against overflow/garbage only (30 days). Not a clamp for realistic server values. */
        const val MAX_RETRY_AFTER_SEC = 30L * 24 * 60 * 60
        const val DEFAULT_RETRY_AFTER_SEC = 30L
        const val MAX_INLINE_WAIT_MS = 8_000L
        const val TRANSIENT_BACKOFF_MS = 1_000L
        const val MAX_ATTEMPTS_PER_REQUEST = 2
    }

    override val name: String = "LRCLIB"

    private val gate = Mutex()
    private var lastRequestAt = 0L

    private class Block(val untilMs: Long, val kind: FailureKind, val httpCode: Int)

    @Volatile private var block: Block? = null

    private class Budget(var left: Int)

    private sealed interface Reply {
        data class Ok(val body: String) : Reply
        data object Missing : Reply
        data class Fail(val failure: ProviderOutcome.Failure, val transient: Boolean, val waitMs: Long) : Reply
    }

    override suspend fun fetch(queries: List<TrackQuery>): ProviderOutcome {
        blockedFailure()?.let { return it }

        val budget = Budget(maxRequests)
        for ((index, q) in queries.withIndex()) {
            val album = q.album
            val duration = q.durationSec
            if (index == 0 && budget.left > 0 && exactEligible(q, album, duration)) {
                when (val reply = request(getUrl(q, album!!, duration!!), budget)) {
                    is Reply.Fail -> return reply.failure
                    Reply.Missing -> Unit
                    is Reply.Ok -> {
                        val candidate = try {
                            parseCandidate(JSONObject(reply.body))
                        } catch (e: JSONException) {
                            return badResponse()
                        }
                        val hit = candidate?.let { LyricsMatcher.best(queries, listOf(it)) }
                        if (hit != null) return found(hit)
                    }
                }
            }
            if (budget.left <= 0) break
            when (val reply = request(searchUrl(q), budget)) {
                is Reply.Fail -> return reply.failure
                Reply.Missing -> Unit
                is Reply.Ok -> {
                    val candidates = try {
                        val arr = JSONArray(reply.body)
                        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { parseCandidate(it) } }
                    } catch (e: JSONException) {
                        return badResponse()
                    }
                    val hit = LyricsMatcher.best(queries, candidates)
                    if (hit != null) return found(hit)
                }
            }
        }
        return ProviderOutcome.NotFound
    }

    private fun exactEligible(q: TrackQuery, album: String?, durationSec: Int?): Boolean =
        q.title.isNotBlank() && q.artist.isNotBlank() && // track_name and artist_name are required by /api/get
            !album.isNullOrBlank() &&
            durationSec != null && durationSec in MIN_EXACT_DURATION_SEC..MAX_EXACT_DURATION_SEC

    private fun found(hit: LyricsMatcher.Scored): ProviderOutcome.Found {
        val c = hit.candidate
        return ProviderOutcome.Found(
            LyricsData.create(
                provider = name,
                matchedTitle = c.trackName,
                matchedArtist = c.artistName,
                durationSec = c.durationSec,
                instrumental = c.instrumental,
                syncedRaw = c.synced,
                plain = c.plain,
            )
        )
    }

    // ---------- HTTP with bounded retry ----------

    private suspend fun request(url: String, budget: Budget): Reply {
        var last: Reply.Fail? = null
        var attempt = 0
        while (attempt < MAX_ATTEMPTS_PER_REQUEST && budget.left > 0) {
            attempt++
            budget.left--
            throttle()
            when (val reply = once(url)) {
                is Reply.Fail -> {
                    last = reply
                    val canRetry = reply.transient && attempt < MAX_ATTEMPTS_PER_REQUEST && budget.left > 0
                    if (!canRetry) return reply
                    delayFn(reply.waitMs)
                }
                else -> return reply
            }
        }
        return last ?: Reply.Fail(badResponse(), transient = false, waitMs = 0)
    }

    private suspend fun throttle() {
        gate.withLock {
            val wait = lastRequestAt + minIntervalMs - clock()
            if (wait > 0) delayFn(wait)
            lastRequestAt = clock()
        }
    }

    private suspend fun once(url: String): Reply {
        val response = try {
            http.get(url, mapOf("User-Agent" to userAgent, "Accept" to "application/json"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return Reply.Fail(
                ProviderOutcome.Failure(
                    FailureKind.NETWORK,
                    "No internet connection, or the lyrics server can't be reached. " +
                        "Lyrics will retry automatically when the connection returns, or tap Retry.",
                ),
                transient = false,
                waitMs = 0,
            )
        } catch (e: Exception) {
            return Reply.Fail(badResponse(), transient = false, waitMs = 0)
        }

        val code = response.code
        if (code in 200..299 || code == 404) block = null // the server is answering normally again
        return when {
            code in 200..299 -> Reply.Ok(response.body)
            code == 404 -> Reply.Missing
            code == 429 ->
                serverRequestedWait(FailureKind.RATE_LIMITED, 429, response.retryAfterSec ?: DEFAULT_RETRY_AFTER_SEC)
            code == 503 -> {
                val requested = response.retryAfterSec
                if (requested == null) Reply.Fail(failureFor(FailureKind.SERVER, 503, null), true, TRANSIENT_BACKOFF_MS)
                else serverRequestedWait(FailureKind.SERVER, 503, requested)
            }
            code == 502 || code == 504 ->
                Reply.Fail(failureFor(FailureKind.SERVER, code, null), true, TRANSIENT_BACKOFF_MS)
            code in 500..599 -> Reply.Fail(failureFor(FailureKind.SERVER, code, null), false, 0)
            else -> Reply.Fail(
                ProviderOutcome.Failure(FailureKind.BAD_RESPONSE, "Unexpected reply from the lyrics server (HTTP $code)."),
                false,
                0,
            )
        }
    }

    /**
     * One rule for every server-requested wait (HTTP 429 and 503 with Retry-After): required time = the full
     * Retry-After (at least 1 s), total = required + jitter. The block ends at the TOTAL, so no later request
     * can leave earlier than the server asked.
     */
    private fun serverRequestedWait(kind: FailureKind, httpCode: Int, retryAfterSec: Long): Reply.Fail {
        val requiredMs = retryAfterSec.coerceIn(1L, MAX_RETRY_AFTER_SEC) * 1000
        val totalMs = RetryDelay.withJitter(requiredMs, jitter())
        block = Block(clock() + totalMs, kind, httpCode)
        return Reply.Fail(failureFor(kind, httpCode, totalMs), requiredMs <= MAX_INLINE_WAIT_MS, totalMs)
    }

    private fun blockedFailure(): ProviderOutcome.Failure? {
        val b = block ?: return null
        val remaining = b.untilMs - clock()
        if (remaining <= 0) {
            block = null
            return null
        }
        return failureFor(b.kind, b.httpCode, remaining)
    }

    private fun failureFor(kind: FailureKind, httpCode: Int, retryAfterMs: Long?): ProviderOutcome.Failure {
        val wait = retryAfterMs?.let { " Try again in about ${(it + 999) / 1000} s." }.orEmpty()
        val message = when (kind) {
            FailureKind.RATE_LIMITED -> "The lyrics server asked us to slow down.$wait"
            else ->
                if (retryAfterMs != null) "The lyrics server is temporarily unavailable (HTTP $httpCode).$wait"
                else "The lyrics server had an error (HTTP $httpCode). Try again later."
        }
        return ProviderOutcome.Failure(kind, message, retryAfterMs)
    }

    private fun badResponse() = ProviderOutcome.Failure(
        FailureKind.BAD_RESPONSE,
        "The lyrics server sent a response this app can't read. Try again later.",
    )

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun getUrl(q: TrackQuery, album: String, durationSec: Int): String =
        "$baseUrl/get?track_name=${enc(q.title)}&artist_name=${enc(q.artist)}" +
            "&album_name=${enc(album)}&duration=$durationSec"

    private fun searchUrl(q: TrackQuery): String =
        "$baseUrl/search?track_name=${enc(q.title)}&artist_name=${enc(q.artist)}"

    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else getString(key)

    private fun JSONObject.dbl(key: String): Double? =
        if (isNull(key)) null else optDouble(key).takeIf { !it.isNaN() }

    private fun parseCandidate(o: JSONObject): LyricsCandidate? {
        val track = o.str("trackName") ?: return null
        val artist = o.str("artistName") ?: return null
        return LyricsCandidate(
            trackName = track,
            artistName = artist,
            albumName = o.str("albumName"),
            durationSec = o.dbl("duration"),
            instrumental = o.optBoolean("instrumental", false),
            plain = o.str("plainLyrics"),
            synced = o.str("syncedLyrics"),
        )
    }
}

/** Retry-After jitter: waits the required time first, then adds up to [MAX_JITTER_FRACTION] of it on top. */
internal object RetryDelay {
    const val MAX_JITTER_FRACTION = 0.30

    /** [fraction] is clamped to [0, 1] (NaN counts as 0), so the result is always in required..required*1.3. */
    fun withJitter(requiredMs: Long, fraction: Double): Long {
        val f = if (fraction.isNaN()) 0.0 else fraction.coerceIn(0.0, 1.0)
        val maxExtraMs = requiredMs * 3 / 10 // integer bound, so floating-point rounding can never exceed 30%
        return requiredMs + minOf((requiredMs * MAX_JITTER_FRACTION * f).toLong(), maxExtraMs)
    }
}
