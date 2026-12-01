package com.lyricsoverlay.lyrics

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class LrclibProviderTest {
    private val query = TrackQuery("Song", "Artist", "Album", 200)

    private fun provider(http: HttpClient, maxRequests: Int = 4, clock: () -> Long = { 0L }) =
        LrclibProvider(http, minIntervalMs = 0, maxRequests = maxRequests, clock = clock, delayFn = { }, jitter = { 0.0 })

    private fun fetch(p: LrclibProvider, qs: List<TrackQuery> = listOf(query)) =
        runBlocking { p.fetch(qs) }

    @Test fun exactGetReturnsSyncedLyricsAndSendsUserAgent() {
        val http = FakeHttp { ok(lrclibRecord()) }
        val out = fetch(provider(http))
        assertTrue(out is ProviderOutcome.Found)
        val data = (out as ProviderOutcome.Found).data
        assertTrue(data.hasSynced)
        assertEquals(2, data.syncedLines.size)
        assertEquals("LRCLIB", data.provider)
        assertEquals(1, http.urls.size)
        assertTrue(http.urls[0].contains("/get?track_name=Song&artist_name=Artist&album_name=Album&duration=200"))
        assertTrue(http.lastHeaders["User-Agent"]!!.startsWith("LyricsOverlay/"))
    }

    @Test fun get404FallsBackToSearchAndPicksOnlyTheRightRecord() {
        val wrong = lrclibRecord(artist = "Somebody Else")
        val right = lrclibRecord(title = "Song (Remastered)", artist = "Artist", duration = 201.0)
        val http = FakeHttp { url ->
            if (url.contains("/get?")) notFoundResponse() else ok("[$wrong,$right]")
        }
        val out = fetch(provider(http))
        assertTrue(out is ProviderOutcome.Found)
        assertEquals("Artist", (out as ProviderOutcome.Found).data.matchedArtist)
        assertEquals(2, http.urls.size)
    }

    @Test fun searchWithOnlyWrongSongsIsNotFound() {
        val http = FakeHttp { url ->
            if (url.contains("/get?")) notFoundResponse() else ok("[${lrclibRecord(title = "Different")}]")
        }
        assertEquals(ProviderOutcome.NotFound, fetch(provider(http)))
    }

    @Test fun emptySearchResultIsNotFound() {
        val http = FakeHttp { url -> if (url.contains("/get?")) notFoundResponse() else ok("[]") }
        assertEquals(ProviderOutcome.NotFound, fetch(provider(http)))
    }

    @Test fun plainOnlyRecordIsReportedAsNotSynced() {
        val http = FakeHttp { ok(lrclibRecord(synced = null)) }
        val data = (fetch(provider(http)) as ProviderOutcome.Found).data
        assertFalse(data.hasSynced)
        assertNotNull(data.plain)
    }

    @Test fun syncedTextWithoutTimestampsFallsBackToPlain() {
        val http = FakeHttp { ok(lrclibRecord(synced = "just words")) }
        val data = (fetch(provider(http)) as ProviderOutcome.Found).data
        assertFalse(data.hasSynced)
        assertEquals(null, data.syncedRaw)
        assertNotNull(data.plain)
    }

    @Test fun instrumentalRecordIsFoundAsInstrumental() {
        val http = FakeHttp { ok(lrclibRecord(synced = null, plain = null, instrumental = true)) }
        val data = (fetch(provider(http)) as ProviderOutcome.Found).data
        assertTrue(data.instrumental)
    }

    @Test fun connectionProblemIsNetworkFailureNotNotFound() {
        val http = FakeHttp { throw IOException("Unable to resolve host") }
        val out = fetch(provider(http))
        assertTrue(out is ProviderOutcome.Failure)
        assertEquals(FailureKind.NETWORK, (out as ProviderOutcome.Failure).kind)
    }

    @Test fun serverErrorIsFailure() {
        val out = fetch(provider(FakeHttp { HttpResponse(503, "oops", null) }))
        assertEquals(FailureKind.SERVER, (out as ProviderOutcome.Failure).kind)
    }

    @Test fun unexpectedStatusIsBadResponse() {
        val out = fetch(provider(FakeHttp { HttpResponse(403, "", null) }))
        assertEquals(FailureKind.BAD_RESPONSE, (out as ProviderOutcome.Failure).kind)
    }

    @Test fun garbageBodyIsBadResponse() {
        val out = fetch(provider(FakeHttp { ok("<html>not json</html>") }))
        assertEquals(FailureKind.BAD_RESPONSE, (out as ProviderOutcome.Failure).kind)
    }

    @Test fun wrongJsonShapeIsBadResponse() {
        val http = FakeHttp { url -> if (url.contains("/get?")) notFoundResponse() else ok("""{"unexpected":"object"}""") }
        val out = fetch(provider(http))
        assertEquals(FailureKind.BAD_RESPONSE, (out as ProviderOutcome.Failure).kind)
    }

    @Test fun rateLimitPausesTheProviderUntilRetryAfterPasses() {
        var now = 1_000L
        val http = FakeHttp { HttpResponse(429, "", 10) }
        val p = provider(http, clock = { now })

        val first = fetch(p)
        assertEquals(FailureKind.RATE_LIMITED, (first as ProviderOutcome.Failure).kind)
        assertEquals(1, http.urls.size)

        val second = fetch(p) // still inside the 10 s window: must not touch the network
        assertEquals(FailureKind.RATE_LIMITED, (second as ProviderOutcome.Failure).kind)
        assertEquals(1, http.urls.size)

        now += 11_000
        fetch(p)
        assertEquals(2, http.urls.size)
    }

    @Test fun requestsPerSongAreCapped() {
        val http = FakeHttp { url -> if (url.contains("/get?")) notFoundResponse() else ok("[]") }
        val qs = listOf(
            query, TrackQuery("Song B", "Artist", null, 200), TrackQuery("Song C", "Artist", null, 200),
        )
        fetch(provider(http, maxRequests = 2), qs)
        assertEquals(2, http.urls.size)
    }

    @Test fun trackWithoutAlbumSkipsExactLookup() {
        val http = FakeHttp { ok("[${lrclibRecord()}]") }
        fetch(provider(http), listOf(TrackQuery("Song", "Artist", null, 200)))
        assertTrue(http.urls.single().contains("/search?"))
    }

    @Test fun specialCharactersAreUrlEncoded() {
        val http = FakeHttp { notFoundResponse() }
        fetch(provider(http), listOf(TrackQuery("Rock & Roll?", "AC/DC", "Alb", 200)))
        assertTrue(http.urls[0].contains("track_name=Rock+%26+Roll%3F"))
        assertTrue(http.urls[0].contains("artist_name=AC%2FDC"))
    }
}
