package com.lyricsoverlay.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class LrclibRetryPolicyTest {
    private val query = TrackQuery("Song", "Artist", "Album", 200)
    private val delays = mutableListOf<Long>()
    private var now = 1_000L
    private val ua = "LyricsOverlay/1.0 (https://example.org/project)"

    private fun provider(http: HttpClient, maxRequests: Int = 4) = LrclibProvider(
        http, userAgent = ua, minIntervalMs = 0, maxRequests = maxRequests,
        clock = { now }, delayFn = { delays.add(it) }, jitter = { 0.0 },
    )

    private fun fetch(p: LrclibProvider, qs: List<TrackQuery> = listOf(query)) = runBlocking { p.fetch(qs) }

    private fun failure(o: ProviderOutcome) = o as ProviderOutcome.Failure

    // ---------- 429 ----------

    @Test fun shortRetryAfterOn429IsWaitedOnceThenRetried() {
        var calls = 0
        val http = FakeHttp { calls++; if (calls == 1) HttpResponse(429, "", 2) else ok(lrclibRecord()) }
        val out = fetch(provider(http))
        assertTrue(out is ProviderOutcome.Found)
        assertEquals(listOf(2_000L), delays)
        assertEquals(2, http.urls.size)
    }

    @Test fun longRetryAfterOn429IsNotWaitedAndBlocksTheProvider() {
        val http = FakeHttp { HttpResponse(429, "", 60) }
        val p = provider(http)
        val first = failure(fetch(p))
        assertEquals(FailureKind.RATE_LIMITED, first.kind)
        assertEquals(60_000L, first.retryAfterMs)
        assertTrue(delays.isEmpty())
        assertEquals(1, http.urls.size)

        assertEquals(FailureKind.RATE_LIMITED, failure(fetch(p)).kind) // still blocked: no request
        assertEquals(1, http.urls.size)

        now += 61_000
        fetch(p)
        assertEquals(2, http.urls.size)
    }

    // Phase 2.2: the old 300 s clamp could retry earlier than the server asked, so it is gone.
    @Test fun retryAfterIsHonoredInFullAndOnlyRaisedToOneSecond() {
        val big = FakeHttp { HttpResponse(429, "", 100_000) }
        assertEquals(100_000_000L, failure(fetch(provider(big))).retryAfterMs)

        val zero = FakeHttp { HttpResponse(429, "", 0) }
        val out = failure(fetch(provider(zero)))
        assertEquals(1_000L, out.retryAfterMs)
        assertEquals(2, zero.urls.size) // 1 s is short enough for one retry
    }

    @Test fun missingRetryAfterOn429UsesThirtySeconds() {
        val http = FakeHttp { HttpResponse(429, "", null) }
        assertEquals(30_000L, failure(fetch(provider(http))).retryAfterMs)
        assertEquals(1, http.urls.size)
    }

    // ---------- 503 ----------

    @Test fun shortRetryAfterOn503IsWaitedOnceThenRetried() {
        var calls = 0
        val http = FakeHttp { calls++; if (calls == 1) HttpResponse(503, "busy", 3) else ok(lrclibRecord()) }
        assertTrue(fetch(provider(http)) is ProviderOutcome.Found)
        assertEquals(listOf(3_000L), delays)
    }

    @Test fun longRetryAfterOn503IsAServerFailureNotNotFoundAndBlocks() {
        val http = FakeHttp { HttpResponse(503, "maintenance", 120) }
        val p = provider(http)
        val out = failure(fetch(p))
        assertEquals(FailureKind.SERVER, out.kind)
        assertEquals(120_000L, out.retryAfterMs)
        assertTrue(out.message.contains("120"))
        assertEquals(1, http.urls.size)

        assertEquals(FailureKind.SERVER, failure(fetch(p)).kind)
        assertEquals(1, http.urls.size) // blocked, no new request
    }

    @Test fun missingRetryAfterOn503RetriesOnceWithBackoff() {
        val http = FakeHttp { HttpResponse(503, "busy", null) }
        val out = failure(fetch(provider(http)))
        assertEquals(FailureKind.SERVER, out.kind)
        assertNull(out.retryAfterMs)
        assertEquals(2, http.urls.size)
        assertEquals(listOf(LrclibProvider.TRANSIENT_BACKOFF_MS), delays)
    }

    @Test fun gatewayErrorsAreRetriedOnceButPlain500IsNot() {
        val gw = FakeHttp { HttpResponse(502, "", null) }
        fetch(provider(gw))
        assertEquals(2, gw.urls.size)

        val plain = FakeHttp { HttpResponse(500, "", null) }
        assertEquals(FailureKind.SERVER, failure(fetch(provider(plain))).kind)
        assertEquals(1, plain.urls.size)
    }

    @Test fun serverErrorOnSearchAfterExact404IsFailureNotNotFound() {
        val http = FakeHttp { url ->
            if (url.contains("/get?")) notFoundResponse() else HttpResponse(503, "", 120)
        }
        val out = fetch(provider(http))
        assertEquals(FailureKind.SERVER, failure(out).kind)
    }

    @Test fun blockEndsAfterASuccessfulReply() {
        var mode = 0
        val http = FakeHttp { if (mode == 0) HttpResponse(503, "", 60) else ok(lrclibRecord()) }
        val p = provider(http)
        fetch(p)
        mode = 1
        now += 61_000
        assertTrue(fetch(p) is ProviderOutcome.Found)
    }

    // ---------- bounded retries / request cap ----------

    @Test fun retriesCountTowardTheRequestCap() {
        val one = FakeHttp { HttpResponse(503, "", null) }
        fetch(provider(one, maxRequests = 1))
        assertEquals(1, one.urls.size)

        val two = FakeHttp { HttpResponse(503, "", null) }
        fetch(provider(two, maxRequests = 2))
        assertEquals(2, two.urls.size)
    }

    @Test fun neverMoreThanTwoAttemptsPerRequest() {
        val http = FakeHttp { HttpResponse(502, "", null) }
        fetch(provider(http, maxRequests = 10))
        assertEquals(2, http.urls.size)
    }

    // ---------- duration handling ----------

    @Test fun exactEndpointIsSkippedForMissingInvalidOrExcessiveDurations() {
        for (duration in listOf<Int?>(null, 0, -5, 3_601, 10_800, 50_000)) {
            val http = FakeHttp { url -> if (url.contains("/get?")) notFoundResponse() else ok("[]") }
            fetch(provider(http), listOf(TrackQuery("Song", "Artist", "Album", duration)))
            assertEquals("duration=$duration", 1, http.urls.size)
            assertTrue("duration=$duration", http.urls.single().contains("/search?"))
        }
    }

    @Test fun exactEndpointIsUsedAtTheBoundsOfTheSupportedRange() {
        for (duration in listOf(1, 200, LrclibProvider.MAX_EXACT_DURATION_SEC)) {
            val http = FakeHttp { url -> if (url.contains("/get?")) notFoundResponse() else ok("[]") }
            fetch(provider(http), listOf(TrackQuery("Song", "Artist", "Album", duration)))
            assertTrue("duration=$duration", http.urls.first().contains("/get?"))
            assertTrue(http.urls.first().contains("duration=$duration"))
        }
    }

    @Test fun blankAlbumSkipsTheExactEndpoint() {
        val http = FakeHttp { ok("[]") }
        fetch(provider(http), listOf(TrackQuery("Song", "Artist", "  ", 200)))
        assertTrue(http.urls.single().contains("/search?"))
    }

    // ---------- headers / network ----------

    @Test fun userAgentIsSentOnEveryRequest() {
        val http = FakeHttp { url -> if (url.contains("/get?")) notFoundResponse() else ok("[]") }
        fetch(provider(http))
        assertEquals(2, http.headerLog.size)
        assertTrue(http.headerLog.all { it["User-Agent"] == ua })
        assertTrue(ua.contains("LyricsOverlay") && ua.contains("1.0") && ua.contains("https://example.org/project"))
    }

    @Test fun networkFailureIsNotRetriedAndNeverNotFound() {
        val http = FakeHttp { throw IOException("Unable to resolve host") }
        val out = failure(fetch(provider(http)))
        assertEquals(FailureKind.NETWORK, out.kind)
        assertEquals(1, http.urls.size)
        assertTrue(delays.isEmpty())
    }

    // ---------- cancellation ----------

    @Test fun cancellingAFetchEndsPromptlyEvenIfTheServerNeverAnswers() {
        runBlocking {
            val http = SuspendFakeHttp { awaitCancellation() }
            val job = launch(Dispatchers.Default) { provider(http).fetch(listOf(query)) }
            delay(100)
            withTimeout(2_000) { job.cancelAndJoin() }
            assertTrue(job.isCancelled)
            assertFalse(job.isActive)
        }
    }

    @Test fun aHungRequestDoesNotPoisonLaterFetches() {
        runBlocking {
            var hang = true
            val http = SuspendFakeHttp { if (hang) awaitCancellation() else ok(lrclibRecord()) }
            val p = provider(http)
            val job = launch(Dispatchers.Default) { p.fetch(listOf(query)) }
            delay(100)
            withTimeout(2_000) { job.cancelAndJoin() }
            hang = false
            assertTrue(withTimeout(2_000) { p.fetch(listOf(query)) } is ProviderOutcome.Found)
        }
    }
}
