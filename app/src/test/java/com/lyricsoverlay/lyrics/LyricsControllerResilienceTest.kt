package com.lyricsoverlay.lyrics

import com.lyricsoverlay.media.TrackState
import com.lyricsoverlay.media.testTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

class LyricsControllerResilienceTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tracks = MutableStateFlow<TrackState?>(null)
    private val online = MutableStateFlow(true)

    @After fun tearDown() = scope.cancel()

    private fun repo(provider: LyricsProvider) =
        LyricsRepository(listOf(provider), FileLyricsCache(Files.createTempDirectory("res").toFile()))

    private fun controller(provider: LyricsProvider, settleMs: Long = 0L) =
        LyricsController(scope, repo(provider), tracks, online, settleMs = settleMs)

    private fun <T> await(block: suspend () -> T): T = runBlocking { withTimeout(8_000) { block() } }

    // ---------- rapid switching / stale responses ----------

    @Test fun rapidSongSwitchingOnlyLooksUpTheLastSong() {
        val p = FakeProvider { ProviderOutcome.Found(fakeData()) }
        val c = controller(p, settleMs = 200)
        for (id in 1L..5L) {
            tracks.value = testTrack(trackId = id, title = "Song $id")
            Thread.sleep(25)
        }
        val s = await { c.state.first { it is LyricsState.Ready } } as LyricsState.Ready
        assertEquals(5L, s.trackId)
        assertEquals(1, p.calls)
    }

    @Test fun aHungLookupOfTheOldSongDoesNotDelayTheNewOne() {
        val p = FakeProvider { qs ->
            if (qs.first().title == "Hang") awaitCancellation() else ProviderOutcome.Found(fakeData(qs.first().title))
        }
        val c = controller(p)
        tracks.value = testTrack(trackId = 1, title = "Hang")
        await { c.state.first { it is LyricsState.Loading && it.trackId == 1L } }
        Thread.sleep(150) // the hung lookup is now running
        val start = System.nanoTime()
        tracks.value = testTrack(trackId = 2, title = "Next")
        val s = await { c.state.first { it is LyricsState.Ready } } as LyricsState.Ready
        assertEquals(2L, s.trackId)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 3_000)
    }

    @Test fun aResponseThatArrivesAfterSwitchingIsNeverPublished() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val p = FakeProvider { qs ->
            if (qs.first().title == "Old") {
                try {
                    awaitCancellation()
                } finally {
                    gate.complete(Unit) // cancelled: nothing may be published for "Old"
                }
            } else {
                ProviderOutcome.Found(fakeData("New"))
            }
        }
        val c = controller(p)
        val seen = CopyOnWriteArrayList<LyricsState>()
        scope.launch { c.state.collect { seen.add(it) } }
        tracks.value = testTrack(trackId = 1, title = "Old")
        await { c.state.first { it is LyricsState.Loading && it.trackId == 1L } }
        Thread.sleep(100)
        tracks.value = testTrack(trackId = 2, title = "New")
        await { c.state.first { it is LyricsState.Ready } }
        await { gate.await() }
        Thread.sleep(200)
        assertTrue(seen.none { it.trackIdOrNull == 1L && it !is LyricsState.Loading })
    }

    // ---------- Retry-After driven automatic retry ----------

    @Test fun retryAfterFailureIsShownThenRetriedAutomatically() {
        var calls = 0
        val p = FakeProvider {
            calls++
            if (calls == 1) ProviderOutcome.Failure(FailureKind.RATE_LIMITED, "slow down", retryAfterMs = 50)
            else ProviderOutcome.Found(fakeData())
        }
        val c = controller(p)
        val seen = CopyOnWriteArrayList<LyricsState>()
        scope.launch { c.state.collect { seen.add(it) } }
        tracks.value = testTrack(trackId = 1)
        await { c.state.first { it is LyricsState.Ready } }
        assertEquals(2, p.calls)
        assertTrue("the error was visible while waiting", seen.any { it is LyricsState.Failed })
    }

    @Test fun automaticRetriesAreBounded() {
        val p = FakeProvider { ProviderOutcome.Failure(FailureKind.SERVER, "down", retryAfterMs = 20) }
        val c = controller(p)
        tracks.value = testTrack(trackId = 1)
        Thread.sleep(2_000)
        assertEquals(3, p.calls) // first try + 2 automatic retries
        assertTrue(c.state.value is LyricsState.Failed)
    }

    @Test fun noAutomaticRetryWhenTheServerAsksForALongWait() {
        val p = FakeProvider { ProviderOutcome.Failure(FailureKind.RATE_LIMITED, "later", retryAfterMs = 300_000) }
        val c = controller(p)
        tracks.value = testTrack(trackId = 1)
        await { c.state.first { it is LyricsState.Failed } }
        Thread.sleep(500)
        assertEquals(1, p.calls)
    }

    @Test fun switchingSongsCancelsAPendingAutomaticRetry() {
        val p = FakeProvider { qs ->
            if (qs.first().title == "First") ProviderOutcome.Failure(FailureKind.SERVER, "down", retryAfterMs = 100)
            else ProviderOutcome.Found(fakeData(qs.first().title))
        }
        val c = controller(p)
        tracks.value = testTrack(trackId = 1, title = "First")
        await { c.state.first { it is LyricsState.Failed } }
        tracks.value = testTrack(trackId = 2, title = "Second")
        await { c.state.first { it is LyricsState.Ready } }
        Thread.sleep(600)
        assertEquals(2, p.calls) // the retry for "First" never happened
        assertEquals(2L, (c.state.value as LyricsState.Ready).trackId)
    }

    @Test fun manualRetryStillWorksAfterAutomaticRetriesAreUsedUp() {
        var allow = false
        val p = FakeProvider {
            if (allow) ProviderOutcome.Found(fakeData())
            else ProviderOutcome.Failure(FailureKind.SERVER, "down", retryAfterMs = 10)
        }
        val c = controller(p)
        tracks.value = testTrack(trackId = 1)
        Thread.sleep(1_500)
        assertTrue(c.state.value is LyricsState.Failed)
        allow = true
        c.retry()
        await { c.state.first { it is LyricsState.Ready } }
    }

    // ---------- repository passes Retry-After through ----------

    @Test fun repositoryKeepsRetryAfterOfAFailure() {
        val p = FakeProvider { ProviderOutcome.Failure(FailureKind.SERVER, "down", retryAfterMs = 5_000) }
        val r = runBlocking { repo(p).load(listOf(TrackQuery("Song", "Artist")), false) }
        assertEquals(5_000L, (r as LoadResult.Failure).retryAfterMs)
    }
}
