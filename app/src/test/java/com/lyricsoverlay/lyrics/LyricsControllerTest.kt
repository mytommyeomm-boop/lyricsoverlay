package com.lyricsoverlay.lyrics

import com.lyricsoverlay.media.TrackState
import com.lyricsoverlay.media.testTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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

class LyricsControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() = scope.cancel()

    private val tracks = MutableStateFlow<TrackState?>(null)
    private val online = MutableStateFlow(true)

    private fun controller(provider: LyricsProvider): LyricsController {
        val cache = FileLyricsCache(Files.createTempDirectory("ctl").toFile())
        return LyricsController(scope, LyricsRepository(listOf(provider), cache), tracks, online, settleMs = 0)
    }

    private fun <T> await(block: suspend () -> T): T = runBlocking { withTimeout(5_000) { block() } }

    @Test fun idleWithoutTrack() {
        val c = controller(FakeProvider { ProviderOutcome.NotFound })
        assertEquals(LyricsState.Idle, c.state.value)
    }

    @Test fun newTrackLoadsLyricsForThatTrack() {
        val c = controller(FakeProvider { ProviderOutcome.Found(fakeData()) })
        tracks.value = testTrack(trackId = 7)
        val s = await { c.state.first { it is LyricsState.Ready } } as LyricsState.Ready
        assertEquals(7L, s.trackId)
    }

    @Test fun notFoundStateIsReported() {
        val c = controller(FakeProvider { ProviderOutcome.NotFound })
        tracks.value = testTrack(trackId = 1)
        val s = await { c.state.first { it is LyricsState.NotFound } } as LyricsState.NotFound
        assertEquals(1L, s.trackId)
    }

    @Test fun lyricsOfAnEarlierSongNeverAppearAfterSwitching() {
        val slowThenFast = FakeProvider { qs ->
            if (qs.first().title == "Slow") {
                delay(400)
                ProviderOutcome.Found(fakeData("Slow"))
            } else {
                ProviderOutcome.Found(fakeData("Fast"))
            }
        }
        val c = controller(slowThenFast)
        val seen = CopyOnWriteArrayList<LyricsState>()
        scope.launch { c.state.collect { seen.add(it) } }

        tracks.value = testTrack(trackId = 1, title = "Slow")
        await { c.state.first { it is LyricsState.Loading && it.trackId == 1L } }
        tracks.value = testTrack(trackId = 2, title = "Fast")
        val s = await { c.state.first { it is LyricsState.Ready } } as LyricsState.Ready
        assertEquals(2L, s.trackId)

        Thread.sleep(700) // give the slow lookup time to (wrongly) finish
        assertEquals(2L, (c.state.value as LyricsState.Ready).trackId)
        assertTrue(seen.none { it is LyricsState.Ready && it.trackId == 1L })
    }

    @Test fun failureThenManualRetrySucceeds() {
        var attempts = 0
        val c = controller(
            FakeProvider {
                attempts++
                if (attempts == 1) ProviderOutcome.Failure(FailureKind.NETWORK, "offline") else ProviderOutcome.Found(fakeData())
            }
        )
        tracks.value = testTrack(trackId = 1)
        val failed = await { c.state.first { it is LyricsState.Failed } } as LyricsState.Failed
        assertEquals(FailureKind.NETWORK, failed.kind)
        c.retry()
        await { c.state.first { it is LyricsState.Ready } }
        assertEquals(2, attempts)
    }

    @Test fun networkFailureRetriesByItselfWhenConnectionReturns() {
        online.value = false
        var attempts = 0
        val c = controller(
            FakeProvider {
                attempts++
                if (attempts == 1) ProviderOutcome.Failure(FailureKind.NETWORK, "offline") else ProviderOutcome.Found(fakeData())
            }
        )
        tracks.value = testTrack(trackId = 1)
        await { c.state.first { it is LyricsState.Failed } }
        online.value = true
        await { c.state.first { it is LyricsState.Ready } }
    }

    @Test fun otherFailuresAreNotRetriedAutomaticallyWhenOnlineReturns() {
        online.value = false
        val p = FakeProvider { ProviderOutcome.Failure(FailureKind.SERVER, "down") }
        val c = controller(p)
        tracks.value = testTrack(trackId = 1)
        await { c.state.first { it is LyricsState.Failed } }
        online.value = true
        Thread.sleep(300)
        assertEquals(1, p.calls)
    }

    @Test fun lateArtistRestartsLookupButFinishedResultIsKeptForSameSong() {
        val p = FakeProvider { ProviderOutcome.Found(fakeData()) }
        val c = controller(p)
        tracks.value = testTrack(trackId = 1, artist = "Artist", album = null)
        await { c.state.first { it is LyricsState.Ready } }
        // album arrives later: same song, same title/artist -> no new lookup, no flicker
        tracks.value = testTrack(trackId = 1, artist = "Artist", album = "Album")
        Thread.sleep(300)
        assertTrue(c.state.value is LyricsState.Ready)
        assertEquals(1, p.calls)
    }

    @Test fun missingArtistReportsNoArtistInsteadOfGuessing() {
        val p = FakeProvider { ProviderOutcome.Found(fakeData()) }
        val c = controller(p)
        tracks.value = testTrack(trackId = 1, artist = "")
        val failed = await { c.state.first { it is LyricsState.Failed } } as LyricsState.Failed
        assertEquals(FailureKind.NO_ARTIST, failed.kind)
        assertEquals(0, p.calls)
    }

    @Test fun trackEndingReturnsToIdle() {
        val c = controller(FakeProvider { ProviderOutcome.Found(fakeData()) })
        tracks.value = testTrack(trackId = 1)
        await { c.state.first { it is LyricsState.Ready } }
        tracks.value = null
        await { c.state.first { it == LyricsState.Idle } }
    }
}
