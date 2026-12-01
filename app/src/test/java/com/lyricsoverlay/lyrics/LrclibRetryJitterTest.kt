package com.lyricsoverlay.lyrics

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 2.2. LRCLIB docs: honour Retry-After, wait at least that long, add a small random jitter
 * (for example up to 30%). Jitter is injected here so every test is deterministic.
 * The fake clock advances whenever the provider "sleeps", like the real clock would.
 */
class LrclibRetryJitterTest {
    private val query = TrackQuery("Song", "Artist", "Album", 200)
    private val delays = mutableListOf<Long>()
    private var now = 1_000L
    private var fraction = 0.0
    private var jitterCalls = 0

    private fun provider(http: HttpClient, maxRequests: Int = 4, minIntervalMs: Long = 0L) = LrclibProvider(
        http, userAgent = "LyricsOverlay/1.0 (https://example.org/project)",
        minIntervalMs = minIntervalMs, maxRequests = maxRequests,
        clock = { now },
        delayFn = { ms -> delays.add(ms); now += ms },
        jitter = { jitterCalls++; fraction },
    )

    private fun fetch(p: LrclibProvider, qs: List<TrackQuery> = listOf(query)) = runBlocking { p.fetch(qs) }

    private fun failure(o: ProviderOutcome) = o as ProviderOutcome.Failure

    // ---------- the pure jitter function ----------

    @Test fun zeroFractionAddsNothing() = assertEquals(10_000L, RetryDelay.withJitter(10_000L, 0.0))

    @Test fun fullFractionAddsExactlyThirtyPercent() = assertEquals(13_000L, RetryDelay.withJitter(10_000L, 1.0))

    @Test fun halfFractionAddsFifteenPercent() = assertEquals(11_500L, RetryDelay.withJitter(10_000L, 0.5))

    @Test fun jitterIsAlwaysBetweenTheRequiredTimeAndThirtyPercentMore() {
        for (required in listOf(1_000L, 2_000L, 7_777L, 60_000L, 123_456_789L)) {
            var f = 0.0
            while (f <= 1.0) {
                val total = RetryDelay.withJitter(required, f)
                assertTrue("required=$required f=$f total=$total", total >= required)
                assertTrue("required=$required f=$f total=$total", total <= required + required * 3 / 10)
                f += 0.01
            }
        }
    }

    @Test fun outOfRangeRandomSourcesCannotBreakTheBounds() {
        assertEquals(10_000L, RetryDelay.withJitter(10_000L, -3.0))
        assertEquals(10_000L, RetryDelay.withJitter(10_000L, Double.NaN))
        assertEquals(13_000L, RetryDelay.withJitter(10_000L, 7.5))
        assertEquals(13_000L, RetryDelay.withJitter(10_000L, Double.POSITIVE_INFINITY))
        assertEquals(10_000L, RetryDelay.withJitter(10_000L, Double.NEGATIVE_INFINITY))
    }

    @Test fun jitterLimitConstantIsThirtyPercent() = assertEquals(0.30, RetryDelay.MAX_JITTER_FRACTION, 0.0)

    // ---------- inline retry: never early, same rule for 429 and 503 ----------

    private fun inlineRetryWaits(code: Int, f: Double): Long {
        delays.clear(); now = 1_000L; fraction = f
        var calls = 0
        val http = FakeHttp { calls++; if (calls == 1) HttpResponse(code, "", 2) else ok(lrclibRecord()) }
        assertTrue(fetch(provider(http)) is ProviderOutcome.Found)
        assertEquals(2, http.urls.size)
        return delays.single()
    }

    @Test fun retryAfterOn429IsWaitedInFullPlusJitter() {
        assertEquals(2_000L, inlineRetryWaits(429, 0.0))
        assertEquals(2_300L, inlineRetryWaits(429, 0.5))
        assertEquals(2_600L, inlineRetryWaits(429, 1.0))
    }

    @Test fun retryAfterOn503IsWaitedExactlyLikeOn429() {
        for (f in listOf(0.0, 0.25, 0.5, 1.0)) {
            assertEquals("fraction=$f", inlineRetryWaits(429, f), inlineRetryWaits(503, f))
        }
    }

    @Test fun inlineRetryNeverHappensBeforeRetryAfterAndNeverMoreThanThirtyPercentLater() {
        for (code in listOf(429, 503)) {
            var f = 0.0
            while (f <= 1.0) {
                val waited = inlineRetryWaits(code, f)
                assertTrue("code=$code f=$f waited=$waited", waited >= 2_000L)
                assertTrue("code=$code f=$f waited=$waited", waited <= 2_600L)
                f += 0.1
            }
        }
    }

    @Test fun theSecondRequestIsSentAfterTheFullJitteredWaitOnTheClock() {
        fraction = 1.0
        val sentAt = mutableListOf<Long>()
        val http = FakeHttp { sentAt.add(now); if (sentAt.size == 1) HttpResponse(429, "", 3) else ok(lrclibRecord()) }
        fetch(provider(http))
        assertEquals(2, sentAt.size)
        assertEquals(3_000L + 900L, sentAt[1] - sentAt[0])
    }

    @Test fun jitterDoesNotChangeWhichRetryAfterValuesAreWaitedInline() {
        // 8 s is the inline limit: still inline with maximum jitter; 9 s is not inline even with zero jitter.
        fraction = 1.0
        val eight = FakeHttp { HttpResponse(429, "", 8) }
        fetch(provider(eight))
        assertEquals(2, eight.urls.size)
        assertEquals(listOf(10_400L), delays)

        delays.clear(); now = 1_000L; fraction = 0.0
        val nine = FakeHttp { HttpResponse(429, "", 9) }
        fetch(provider(nine))
        assertEquals(1, nine.urls.size)
        assertTrue(delays.isEmpty())
    }

    @Test fun theRetryWaitIsNotFollowedByASecondThrottleWait() {
        fraction = 0.5
        var calls = 0
        val http = FakeHttp { calls++; if (calls == 1) HttpResponse(429, "", 2) else ok(lrclibRecord()) }
        fetch(provider(http, minIntervalMs = 500))
        assertEquals(listOf(2_300L), delays) // one wait only, no extra 500 ms spacing wait
    }

    @Test fun jitterIsDrawnOncePerServerWaitNotTwice() {
        var calls = 0
        val http = FakeHttp { calls++; if (calls == 1) HttpResponse(429, "", 2) else ok(lrclibRecord()) }
        fetch(provider(http))
        assertEquals(1, jitterCalls)
        assertEquals(1, delays.size)
    }

    @Test fun anInjectedSourceReturningNonsenseStillStaysInBounds() {
        for (bad in listOf(-5.0, 99.0, Double.NaN)) {
            delays.clear(); now = 1_000L; fraction = bad
            var calls = 0
            val http = FakeHttp { calls++; if (calls == 1) HttpResponse(429, "", 2) else ok(lrclibRecord()) }
            fetch(provider(http))
            val waited = delays.single()
            assertTrue("bad=$bad waited=$waited", waited in 2_000L..2_600L)
        }
    }

    // ---------- long Retry-After: block, no spam ----------

    @Test fun longRetryAfterReportsTheJitteredTotalAndSendsNothingMore() {
        fraction = 1.0
        val http = FakeHttp { HttpResponse(429, "", 60) }
        val p = provider(http)
        val first = failure(fetch(p))
        assertEquals(FailureKind.RATE_LIMITED, first.kind)
        assertEquals(78_000L, first.retryAfterMs)
        assertTrue(delays.isEmpty())
        repeat(100) { fetch(p) }
        assertEquals(1, http.urls.size)
        assertTrue(delays.isEmpty())
    }

    @Test fun providerStaysBlockedUntilRetryAfterPlusJitterHasPassed() {
        for (code in listOf(429, 503)) {
            now = 1_000L; fraction = 1.0
            val http = FakeHttp { HttpResponse(code, "", 60) }
            val p = provider(http)
            fetch(p)
            assertEquals(1, http.urls.size)

            now += 60_000 // the server's required time has passed, the jitter has not
            fetch(p)
            assertEquals("code=$code at +60 s", 1, http.urls.size)

            now += 17_999 // 1 ms before required + jitter (78 s)
            fetch(p)
            assertEquals("code=$code at +77.999 s", 1, http.urls.size)

            now += 1
            fetch(p)
            assertEquals("code=$code at +78 s", 2, http.urls.size)
        }
    }

    @Test fun blockedFailureKeepsTheOriginalKindAndShrinksTheRemainingTime() {
        fraction = 0.0
        val http = FakeHttp { HttpResponse(503, "", 120) }
        val p = provider(http)
        fetch(p)
        now += 20_000
        val blocked = failure(fetch(p))
        assertEquals(FailureKind.SERVER, blocked.kind)
        assertEquals(100_000L, blocked.retryAfterMs)
        assertEquals(1, http.urls.size)
    }

    @Test fun veryLongRetryAfterIsHonoredInFullUpToTheThirtyDaySanityBound() {
        fraction = 0.0
        val day = FakeHttp { HttpResponse(429, "", 86_400) }
        assertEquals(86_400_000L, failure(fetch(provider(day))).retryAfterMs)

        val absurd = FakeHttp { HttpResponse(429, "", Long.MAX_VALUE) }
        assertEquals(LrclibProvider.MAX_RETRY_AFTER_SEC * 1000, failure(fetch(provider(absurd))).retryAfterMs)
    }

    @Test fun retryAfterBelowOneSecondIsRaisedToOneSecond() {
        for (code in listOf(429, 503)) {
            delays.clear(); now = 1_000L; fraction = 0.0
            val http = FakeHttp { HttpResponse(code, "", 0) }
            fetch(provider(http))
            assertEquals("code=$code", listOf(1_000L), delays)
        }
    }

    @Test fun missingRetryAfterOn429FallsBackToThirtySecondsPlusJitter() {
        fraction = 0.5
        val http = FakeHttp { HttpResponse(429, "", null) }
        assertEquals(34_500L, failure(fetch(provider(http))).retryAfterMs)
        assertEquals(1, http.urls.size)
    }

    @Test fun missingRetryAfterOn503KeepsTheShortFixedBackoffWithoutJitter() {
        fraction = 1.0
        val http = FakeHttp { HttpResponse(503, "", null) }
        fetch(provider(http))
        assertEquals(listOf(LrclibProvider.TRANSIENT_BACKOFF_MS), delays)
        assertEquals(0, jitterCalls)
        assertEquals(2, http.urls.size)
    }

    // ---------- repeated 429 / 503 stay bounded ----------

    private fun repeatedShortRetryAfterIsBounded(code: Int, kind: FailureKind) {
        fraction = 1.0
        val http = FakeHttp { HttpResponse(code, "", 1) }
        val p = provider(http)
        repeat(5) { round ->
            val before = http.urls.size
            val out = failure(fetch(p))
            assertEquals("round $round", kind, out.kind)
            assertEquals("round $round: one request plus one retry", before + 2, http.urls.size)
            repeat(20) { fetch(p) } // still blocked: must not send anything
            assertEquals("round $round: blocked", before + 2, http.urls.size)
            now += out.retryAfterMs!!
        }
        assertEquals(10, http.urls.size)
        assertEquals(5, delays.size) // exactly one inline wait per round
    }

    @Test fun repeated429WithShortRetryAfterStaysBounded() =
        repeatedShortRetryAfterIsBounded(429, FailureKind.RATE_LIMITED)

    @Test fun repeated503WithShortRetryAfterStaysBounded() =
        repeatedShortRetryAfterIsBounded(503, FailureKind.SERVER)

    @Test fun repeated429And503WithLongRetryAfterSendOneRequestPerBlockWindow() {
        for (code in listOf(429, 503)) {
            now = 1_000L; fraction = 0.3
            val http = FakeHttp { HttpResponse(code, "", 30) }
            val p = provider(http)
            repeat(4) { window ->
                repeat(50) { fetch(p) }
                assertEquals("code=$code window $window", window + 1, http.urls.size)
                now += 32_700 // 30 s required + 0.3 * 30% jitter (2.7 s)
            }
        }
    }

    @Test fun manyQueriesDoNotMultiplyRequestsWhenTheServerKeepsThrottling() {
        for (code in listOf(429, 503)) {
            val http = FakeHttp { HttpResponse(code, "", 1) }
            fetch(
                provider(http),
                listOf(
                    TrackQuery("Song", "Artist", "Album", 200),
                    TrackQuery("Song Alt", "Artist", "Album", 200),
                    TrackQuery("Song Other", "Artist", null, null),
                ),
            )
            assertEquals("code=$code", 2, http.urls.size)
        }
    }

    @Test fun aThrottledResponseNeverTurnsIntoNotFound() {
        for (code in listOf(429, 503)) {
            val http = FakeHttp { HttpResponse(code, "", 5) }
            val out = fetch(provider(http))
            assertTrue("code=$code", out is ProviderOutcome.Failure)
        }
    }

    @Test fun serverThrottleAfterExact404DoesNotFallThroughAndHammerSearch() {
        fraction = 0.0
        val http = FakeHttp { url -> if (url.contains("/get?")) notFoundResponse() else HttpResponse(429, "", 60) }
        val p = provider(http)
        assertEquals(FailureKind.RATE_LIMITED, failure(fetch(p)).kind)
        assertEquals(2, http.urls.size) // exact 404, then one search that was throttled
        repeat(10) { fetch(p) }
        assertEquals(2, http.urls.size)
    }
}
