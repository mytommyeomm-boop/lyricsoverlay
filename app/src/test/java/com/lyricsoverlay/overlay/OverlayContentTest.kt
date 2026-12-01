package com.lyricsoverlay.overlay

import android.media.session.PlaybackState
import com.lyricsoverlay.lyrics.FailureKind
import com.lyricsoverlay.lyrics.LyricsState
import com.lyricsoverlay.media.testTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayContentTest {
    private val note = OverlayContentBuilder.NOTE
    private fun at(posMs: Long, id: Long = 1, playing: Boolean = false) =
        testTrack(trackId = id, pos = posMs, at = 0, playing = playing)

    private fun build(track: com.lyricsoverlay.media.TrackState?, state: LyricsState, now: Long = 0) =
        OverlayContentBuilder.build(track, state, now)

    // ---------- states without lyrics ----------

    @Test fun noTrackShowsTheIdleMessage() {
        val c = build(null, LyricsState.Idle)
        assertEquals(OverlayContent.IDLE, c)
        assertFalse(c.isLyrics)
    }

    @Test fun loadingShowsSearching() {
        val c = build(at(0), LyricsState.Loading(1))
        assertEquals("Song", c.title)
        assertEquals("Artist", c.artist)
        assertTrue(c.current.startsWith("Searching"))
        assertFalse(c.isLyrics)
        assertNull(c.previous)
        assertNull(c.next)
    }

    @Test fun idleLyricsStateWithATrackShowsSearching() =
        assertTrue(build(at(0), LyricsState.Idle).current.startsWith("Searching"))

    @Test fun notFoundShowsAMessage() {
        val c = build(at(0), LyricsState.NotFound(1))
        assertEquals("Lyrics not found", c.current)
        assertFalse(c.isLyrics)
    }

    @Test fun failureShowsTheEngineMessage() {
        val c = build(at(0), LyricsState.Failed(1, FailureKind.NETWORK, "No internet connection"))
        assertEquals("No internet connection", c.current)
        assertFalse(c.isLyrics)
    }

    @Test fun lyricsOfAnotherSongAreNeverShown() {
        val c = build(at(1_500, id = 2), ready(1, threeLines))
        assertTrue(c.current.startsWith("Searching"))
        assertFalse(c.isLyrics)
        assertTrue(listOf(c.previous, c.current, c.next).none { it == "one" || it == "two" || it == "three" })
    }

    @Test fun notFoundOfAnotherSongIsNotShownEither() =
        assertTrue(build(at(0, id = 5), LyricsState.NotFound(4)).current.startsWith("Searching"))

    @Test fun unsyncedLyricsAreNotPresentedAsSynced() {
        val c = build(at(0), ready(1, lyricsData(plain = "la la la")))
        assertFalse(c.isLyrics)
        assertTrue(c.current.contains("no timestamps"))
        assertFalse(c.current.contains("la la la"))
    }

    @Test fun instrumentalIsReported() {
        val c = build(at(0), ready(1, lyricsData(instrumental = true)))
        assertEquals("Instrumental", c.current)
    }

    @Test fun aMatchWithoutAnyLyricsIsReported() =
        assertEquals("No lyrics in this match", build(at(0), ready(1, lyricsData())).current)

    @Test fun missingPlaybackPositionShowsAnExplanationInsteadOfGuessing() {
        val track = testTrack(pos = null)
        val c = build(track, ready(1, threeLines))
        assertFalse(c.isLyrics)
        assertTrue(c.current.contains("does not report the playback position"))
    }

    // ---------- synced lyrics ----------

    @Test fun beforeTheFirstLineNothingIsHighlighted() {
        val c = build(at(500), ready(1, threeLines))
        assertTrue(c.isLyrics)
        assertNull(c.previous)
        assertEquals(note, c.current)
        assertEquals("one", c.next)
    }

    @Test fun middleLineShowsPreviousCurrentAndNext() {
        val c = build(at(2_500), ready(1, threeLines))
        assertEquals("one", c.previous)
        assertEquals("two", c.current)
        assertEquals("three", c.next)
        assertTrue(c.isLyrics)
    }

    @Test fun firstLineHasNoPrevious() {
        val c = build(at(1_000), ready(1, threeLines))
        assertNull(c.previous)
        assertEquals("one", c.current)
        assertEquals("two", c.next)
    }

    @Test fun lastLineHasNoNext() {
        val c = build(at(9_000), ready(1, threeLines))
        assertEquals("two", c.previous)
        assertEquals("three", c.current)
        assertNull(c.next)
    }

    @Test fun lineChangesExactlyAtItsTimestamp() {
        assertEquals("one", build(at(1_999), ready(1, threeLines)).current)
        assertEquals("two", build(at(2_000), ready(1, threeLines)).current)
    }

    @Test fun blankLinesShowAMusicNote() {
        val d = lyricsData(listOf(1_000L to "", 2_000L to "after gap"))
        assertEquals(note, build(at(1_500), ready(1, d)).current)
        assertEquals(note, build(at(2_500), ready(1, d)).previous)
    }

    @Test fun playingTrackAdvancesWithTheClock() {
        val track = testTrack(pos = 1_000, at = 0, playing = true)
        assertEquals("one", build(track, ready(1, threeLines), now = 500).current)
        assertEquals("two", build(track, ready(1, threeLines), now = 1_500).current)
    }

    @Test fun pausedTrackStaysOnItsLineWhateverTheClockSays() {
        val track = testTrack(pos = 1_500, at = 0, playing = false)
        assertEquals("one", build(track, ready(1, threeLines), now = 60_000).current)
    }

    @Test fun seekingBackwardAndForwardMovesTheHighlight() {
        assertEquals("three", build(at(3_100), ready(1, threeLines)).current)
        assertEquals("one", build(at(1_100), ready(1, threeLines)).current)
        assertEquals("three", build(at(9_999), ready(1, threeLines)).current)
    }

    @Test fun everyShownLyricLineComesFromTheLoadedLyrics() {
        val source = setOf("one", "two", "three", note)
        for (pos in 0L..4_000L step 250L) {
            val c = build(at(pos), ready(1, threeLines))
            listOfNotNull(c.previous, c.current, c.next).forEach { assertTrue("pos=$pos: $it", it in source) }
        }
    }

    @Test fun contentIsAValueSoEqualInputsProduceEqualOutput() =
        assertEquals(build(at(2_500), ready(1, threeLines)), build(at(2_700), ready(1, threeLines)))

    // ---------- next wake-up ----------

    private fun wake(track: com.lyricsoverlay.media.TrackState?, state: LyricsState, now: Long = 0) =
        OverlayContentBuilder.nextWakeDelayMs(track, state, now)

    @Test fun wakesOneMillisecondAfterTheNextLineStarts() =
        assertEquals(1_001L, wake(testTrack(pos = 1_000, at = 0, playing = true), ready(1, threeLines)))

    @Test fun wakeAccountsForTheTimeAlreadyElapsed() =
        assertEquals(501L, wake(testTrack(pos = 1_000, at = 0, playing = true), ready(1, threeLines), now = 500))

    @Test fun beforeTheFirstLineItWaitsForTheFirstLine() =
        assertEquals(501L, wake(testTrack(pos = 500, at = 0, playing = true), ready(1, threeLines)))

    @Test fun pausedTrackNeverWakes() = assertNull(wake(at(1_500), ready(1, threeLines)))

    @Test fun lastLineNeverWakes() =
        assertNull(wake(testTrack(pos = 3_500, at = 0, playing = true), ready(1, threeLines)))

    @Test fun staleOrMissingLyricsNeverWake() {
        val playing = testTrack(pos = 1_000, at = 0, playing = true)
        assertNull(wake(playing, ready(2, threeLines)))
        assertNull(wake(playing, LyricsState.Loading(1)))
        assertNull(wake(playing, LyricsState.NotFound(1)))
        assertNull(wake(null, ready(1, threeLines)))
    }

    @Test fun unsyncedAndPositionlessTracksNeverWake() {
        assertNull(wake(testTrack(pos = 1_000, at = 0, playing = true), ready(1, lyricsData(plain = "x"))))
        assertNull(wake(testTrack(pos = null, playing = true), ready(1, threeLines)))
    }

    @Test fun fasterPlaybackWakesSooner() {
        val fast = testTrack(pos = 1_000, at = 0, playing = true).copy(speed = 2f)
        assertEquals(501L, wake(fast, ready(1, threeLines)))
    }

    @Test fun wakeIsNeverShorterThanTheMinimum() {
        val d = lyricsData(listOf(1_000L to "a", 1_010L to "b"))
        assertEquals(OverlayContentBuilder.MIN_WAKE_MS, wake(testTrack(pos = 1_005, at = 0, playing = true), ready(1, d)))
    }

    @Test fun aLineBeyondTheTrackDurationNeverWakes() {
        val d = lyricsData(listOf(1_000L to "a", 500_000L to "b"))
        val track = testTrack(pos = 1_000, at = 0, playing = true, durationMs = 200_000)
        assertNull(wake(track, ready(1, d)))
    }

    @Test fun bufferingTrackNeverWakes() {
        val t = testTrack(pos = 1_000, at = 0, state = PlaybackState.STATE_BUFFERING)
        assertNotNull(t)
        assertNull(wake(t, ready(1, threeLines)))
    }
}
