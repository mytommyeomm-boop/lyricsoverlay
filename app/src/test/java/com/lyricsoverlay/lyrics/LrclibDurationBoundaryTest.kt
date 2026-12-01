package com.lyricsoverlay.lyrics

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 2.2. LRCLIB docs (GET /api/get): `duration` must be between 1 and 3600; anything else is HTTP 400
 * ValidationError. The exact endpoint must therefore never receive a duration outside 1..3600.
 */
class LrclibDurationBoundaryTest {
    private val delays = mutableListOf<Long>()

    private fun provider(http: HttpClient) = LrclibProvider(
        http, userAgent = "LyricsOverlay/1.0 (https://example.org/project)", minIntervalMs = 0, maxRequests = 4,
        clock = { 0L }, delayFn = { delays.add(it) }, jitter = { 0.0 },
    )

    private fun fetch(p: LrclibProvider, q: TrackQuery) = runBlocking { p.fetch(listOf(q)) }

    private fun query(duration: Int?, title: String = "Song", artist: String = "Artist", album: String? = "Album") =
        TrackQuery(title, artist, album, duration)

    /** Exact endpoint answers 404, search answers an empty list: every request that was made is recorded. */
    private fun urlsFor(duration: Int?): List<String> {
        val http = FakeHttp { url -> if (url.contains("/get?")) notFoundResponse() else ok("[]") }
        fetch(provider(http), query(duration))
        return http.urls
    }

    private fun assertExact(duration: Int?) {
        val urls = urlsFor(duration)
        assertTrue("duration=$duration should use /get first: $urls", urls.first().contains("/get?"))
        assertTrue(urls.first().contains("duration=$duration"))
    }

    private fun assertSearchOnly(duration: Int?) {
        val urls = urlsFor(duration)
        assertEquals("duration=$duration: $urls", 1, urls.size)
        assertTrue("duration=$duration should use /search: $urls", urls.single().contains("/search?"))
        assertFalse(urls.single().contains("duration="))
    }

    @Test fun limitConstantsMatchTheDocumentedRange() {
        assertEquals(1, LrclibProvider.MIN_EXACT_DURATION_SEC)
        assertEquals(3600, LrclibProvider.MAX_EXACT_DURATION_SEC)
    }

    @Test fun oneSecondUsesTheExactEndpoint() = assertExact(1)

    @Test fun threeThousandFiveHundredNinetyNineSecondsUsesTheExactEndpoint() = assertExact(3599)

    @Test fun threeThousandSixHundredSecondsUsesTheExactEndpoint() = assertExact(3600)

    @Test fun threeThousandSixHundredOneSecondsUsesSearch() = assertSearchOnly(3601)

    @Test fun tenThousandEightHundredSecondsUsesSearch() = assertSearchOnly(10_800)

    @Test fun unknownDurationUsesSearch() = assertSearchOnly(null)

    @Test fun zeroAndNegativeDurationsUseSearch() {
        assertSearchOnly(0)
        assertSearchOnly(-1)
        assertSearchOnly(Int.MIN_VALUE)
    }

    @Test fun veryLargeDurationsUseSearch() {
        assertSearchOnly(86_400)
        assertSearchOnly(Int.MAX_VALUE)
    }

    @Test fun noGetRequestEverCarriesADurationOutsideOneToThirtySixHundred() {
        val sweep = (-5..5) + (3595..3605) + listOf(7_200, 10_799, 10_800, 10_801, 100_000, Int.MAX_VALUE)
        for (duration in sweep) {
            for (url in urlsFor(duration)) {
                if (!url.contains("/get?")) continue
                val sent = Regex("[?&]duration=(-?\\d+)").find(url)?.groupValues?.get(1)?.toLong()
                assertTrue("duration=$duration sent $url", sent != null && sent in 1L..3600L)
            }
        }
    }

    @Test fun exactEndpointFindsLyricsAtTheUpperLimitAndSearchFindsThemAboveIt() {
        val atLimit = FakeHttp { ok(lrclibRecord(duration = 3600.0)) }
        val a = fetch(provider(atLimit), query(3600))
        assertTrue(a is ProviderOutcome.Found)
        assertEquals(1, atLimit.urls.size)
        assertTrue(atLimit.urls.single().contains("/get?"))

        val above = FakeHttp { url ->
            if (url.contains("/search?")) ok("[${lrclibRecord(duration = 3700.0)}]") else notFoundResponse()
        }
        val b = fetch(provider(above), query(3701))
        assertTrue(b is ProviderOutcome.Found)
        assertEquals(1, above.urls.size)
        assertTrue(above.urls.single().contains("/search?"))
    }

    @Test fun titleAndArtistAreStillSentOnTheSearchPathForLongTracks() {
        val http = FakeHttp { ok("[]") }
        fetch(provider(http), query(5_000, title = "Long Song", artist = "Some Band"))
        val url = http.urls.single()
        assertTrue(url.contains("track_name=Long+Song"))
        assertTrue(url.contains("artist_name=Some+Band"))
    }

    @Test fun blankTitleOrArtistNeverReachesTheExactEndpoint() {
        for (q in listOf(query(200, title = "  "), query(200, artist = ""))) {
            val http = FakeHttp { ok("[]") }
            fetch(provider(http), q)
            assertTrue(http.urls.none { it.contains("/get?") })
        }
    }

    // ---------- HTTP 400 is never "lyrics not found" ----------

    @Test fun http400OnTheExactEndpointIsAFailureNotNotFoundAndNotRetried() {
        val body = """{"message":"duration: must be between 1 and 3600","name":"ValidationError","statusCode":400}"""
        val http = FakeHttp { HttpResponse(400, body, null) }
        val out = fetch(provider(http), query(200))
        assertTrue(out is ProviderOutcome.Failure)
        assertEquals(FailureKind.BAD_RESPONSE, (out as ProviderOutcome.Failure).kind)
        assertTrue(out.message.contains("400"))
        assertEquals(1, http.urls.size)
        assertTrue(delays.isEmpty())
    }

    @Test fun http400OnSearchIsAFailureNotNotFound() {
        val http = FakeHttp { HttpResponse(400, "Failed to deserialize query string: missing field `artist_name`", null) }
        val out = fetch(provider(http), query(null))
        assertEquals(FailureKind.BAD_RESPONSE, (out as ProviderOutcome.Failure).kind)
        assertEquals(1, http.urls.size)
    }

    @Test fun http400DoesNotBlockTheProviderForLaterSongs() {
        var bad = true
        val http = FakeHttp { if (bad) HttpResponse(400, "", null) else ok(lrclibRecord()) }
        val p = provider(http)
        assertTrue(fetch(p, query(200)) is ProviderOutcome.Failure)
        bad = false
        assertTrue(fetch(p, query(200)) is ProviderOutcome.Found)
        assertEquals(2, http.urls.size)
    }

    @Test fun other4xxStatusesAreFailuresToo() {
        for (code in listOf(401, 403, 405, 422)) {
            val http = FakeHttp { HttpResponse(code, "", null) }
            val out = fetch(provider(http), query(200))
            assertEquals("HTTP $code", FailureKind.BAD_RESPONSE, (out as ProviderOutcome.Failure).kind)
            assertEquals(1, http.urls.size)
        }
    }

    @Test fun only404MeansNotFound() {
        val http = FakeHttp { notFoundResponse() }
        assertTrue(fetch(provider(http), query(200)) is ProviderOutcome.NotFound)
    }

    // ---------- documented response shape ----------

    @Test fun nonJsonBodyOnA200IsABadResponse() {
        val http = FakeHttp { ok("<html>edge error</html>") }
        val out = fetch(provider(http), query(200))
        assertEquals(FailureKind.BAD_RESPONSE, (out as ProviderOutcome.Failure).kind)
    }

    @Test fun fullDocumentedRecordWithExtraFieldsIsParsed() {
        val body = """{"id":3396226,"name":"Song","trackName":"Song","artistName":"Artist","albumName":"Album",""" +
            """"duration":200,"instrumental":false,"hasWordSync":false,"plainLyrics":"Hello\nWorld",""" +
            """"syncedLyrics":"[00:01.00] Hello\n[00:05.00] World","lyricsfile":"version: '1.0'\nmetadata:\n  title: Song"}"""
        val http = FakeHttp { ok(body) }
        val out = fetch(provider(http), query(200))
        assertTrue(out is ProviderOutcome.Found)
        assertEquals(2, (out as ProviderOutcome.Found).data.syncedLines.size)
    }

    @Test fun instrumentalRecordWithNullLyricsIsNotACrash() {
        val body = """{"id":1,"name":"Song","trackName":"Song","artistName":"Artist","albumName":"Album",""" +
            """"duration":200,"instrumental":true,"hasWordSync":false,"plainLyrics":null,"syncedLyrics":null,"lyricsfile":""}"""
        val http = FakeHttp { ok(body) }
        val out = fetch(provider(http), query(200))
        assertFalse(out is ProviderOutcome.Failure)
    }
}
