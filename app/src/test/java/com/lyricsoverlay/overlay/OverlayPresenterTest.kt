package com.lyricsoverlay.overlay

import com.lyricsoverlay.lyrics.FailureKind
import com.lyricsoverlay.lyrics.LyricsState
import com.lyricsoverlay.media.TrackState
import com.lyricsoverlay.media.testTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Time is virtual: the delay function records the requested wait and advances the clock, so the whole run is instant
 * and deterministic. The flows are the same kind (StateFlow) the app feeds from MediaTracker and LyricsEngine.
 */
class OverlayPresenterTest {
    private var now = 0L
    private val delays = mutableListOf<Long>()
    private val shown = mutableListOf<OverlayContent>()
    private val tracks = MutableStateFlow<TrackState?>(null)
    private val lyrics = MutableStateFlow<LyricsState>(LyricsState.Idle)

    private fun run(block: suspend () -> Unit) = runBlocking {
        val presenter = OverlayPresenter(
            tracks = tracks,
            lyrics = lyrics,
            clock = { now },
            delayFn = { ms -> delays.add(ms); now += ms },
            sink = { shown.add(it) },
        )
        val job = launch(Dispatchers.Unconfined) { presenter.run() }
        yield()
        block()
        job.cancel()
    }

    private suspend fun set(track: TrackState?, state: LyricsState? = null) {
        tracks.value = track
        if (state != null) lyrics.value = state
        yield()
    }

    @Test fun startsWithTheIdleMessage() = run {
        assertEquals(listOf(OverlayContent.IDLE), shown)
        assertTrue(delays.isEmpty())
    }

    @Test fun aPlayingSongIsFollowedLineByLineWithOneWakePerLine() = run {
        set(testTrack(pos = 0, at = 0, playing = true), ready(1, threeLines))
        val lyricLines = shown.filter { it.isLyrics }.map { it.current }
        assertEquals(listOf(OverlayContentBuilder.NOTE, "one", "two", "three"), lyricLines)
        assertEquals(3, delays.size) // three line changes, three sleeps: no polling
    }

    @Test fun waitsAreExactlyTheTimeToTheNextLine() = run {
        set(testTrack(pos = 0, at = 0, playing = true), ready(1, threeLines))
        assertEquals(listOf(1_001L, 1_000L, 1_000L), delays)
    }

    @Test fun aPausedSongDoesNotWakeUpAtAll() = run {
        set(testTrack(pos = 1_500, at = 0, playing = false), ready(1, threeLines))
        assertTrue(delays.isEmpty())
        assertEquals("one", shown.last().current)
    }

    @Test fun resumingStartsFollowingAgain() = run {
        val paused = testTrack(pos = 1_500, at = 0, playing = false)
        set(paused, ready(1, threeLines))
        assertTrue(delays.isEmpty())
        now = 10
        set(paused.copy(isPlaying = true, playbackState = android.media.session.PlaybackState.STATE_PLAYING, baseElapsedRealtime = now))
        assertEquals(listOf("one", "two", "three"), shown.filter { it.isLyrics }.map { it.current })
        assertTrue(delays.isNotEmpty())
    }

    @Test fun pausingStopsTheSleepLoopAndKeepsTheLine() = run {
        val playing = testTrack(pos = 1_500, at = 0, playing = false).copy(
            isPlaying = true, playbackState = android.media.session.PlaybackState.STATE_PLAYING,
        )
        set(playing, ready(1, lyricsData(listOf(1_000L to "one", 100_000L to "far"))))
        delays.clear()
        set(playing.copy(isPlaying = false, playbackState = android.media.session.PlaybackState.STATE_PAUSED, basePositionMs = 2_000, baseElapsedRealtime = now))
        assertTrue(delays.isEmpty())
        assertEquals("one", shown.last().current)
    }

    @Test fun seekingForwardUpdatesImmediately() = run {
        val t = testTrack(pos = 1_100, at = 0, playing = false)
        set(t, ready(1, threeLines))
        assertEquals("one", shown.last().current)
        set(t.copy(basePositionMs = 3_100))
        assertEquals("two", shown.last().previous)
        assertEquals("three", shown.last().current)
    }

    @Test fun seekingBackwardUpdatesImmediately() = run {
        val t = testTrack(pos = 3_100, at = 0, playing = false)
        set(t, ready(1, threeLines))
        assertEquals("three", shown.last().current)
        set(t.copy(basePositionMs = 1_100))
        assertEquals("one", shown.last().current)
        assertEquals("two", shown.last().next)
    }

    @Test fun aNewSongNeverShowsTheOldLyrics() = run {
        set(testTrack(trackId = 1, pos = 2_500, playing = false), ready(1, threeLines))
        assertEquals("two", shown.last().current)
        set(testTrack(trackId = 2, title = "Other", pos = 2_500, playing = false)) // lyrics state still belongs to song 1
        val c = shown.last()
        assertEquals("Other", c.title)
        assertTrue(c.current.startsWith("Searching"))
        assertTrue(listOfNotNull(c.previous, c.current, c.next).none { it in listOf("one", "two", "three") })
    }

    @Test fun lyricsOfTheNewSongAppearWhenTheyAreReady() = run {
        set(testTrack(trackId = 1, pos = 2_500, playing = false), ready(1, threeLines))
        set(testTrack(trackId = 2, title = "Other", pos = 500, playing = false), LyricsState.Loading(2))
        val other = lyricsData(listOf(100L to "new one", 900L to "new two"))
        lyrics.value = ready(2, other)
        yield()
        assertEquals("new one", shown.last().current)
        assertEquals("Other", shown.last().title)
    }

    @Test fun losingTheSessionClearsTheWindowToIdle() = run {
        set(testTrack(pos = 2_500, playing = false), ready(1, threeLines))
        set(null)
        assertEquals(OverlayContent.IDLE, shown.last())
    }

    @Test fun failuresAreShownAsStatusNotAsLyrics() = run {
        set(testTrack(pos = 0, playing = false), LyricsState.Failed(1, FailureKind.NETWORK, "No connection"))
        assertEquals("No connection", shown.last().current)
        assertTrue(!shown.last().isLyrics)
    }

    @Test fun identicalContentIsNotPushedToTheWindowAgain() = run {
        val t = testTrack(pos = 1_500, at = 0, playing = false)
        set(t, ready(1, threeLines))
        val count = shown.size
        set(t.copy(basePositionMs = 1_600)) // same line, different position
        set(t.copy(basePositionMs = 1_700))
        assertEquals(count, shown.size)
    }

    @Test fun afterTheJobIsCancelledNothingMoreIsShown() {
        runBlocking {
            val presenter = OverlayPresenter(tracks, lyrics, { now }, { ms -> delays.add(ms); now += ms }, { shown.add(it) })
            val job = launch(Dispatchers.Unconfined) { presenter.run() }
            yield()
            job.cancel()
            val before = shown.size
            tracks.value = testTrack(pos = 1_500, playing = false)
            lyrics.value = ready(1, threeLines)
            yield()
            assertEquals(before, shown.size)
        }
    }
}
