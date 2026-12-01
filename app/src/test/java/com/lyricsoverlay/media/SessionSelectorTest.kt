package com.lyricsoverlay.media

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionSelectorTest {
    private val playing = PlaybackState.STATE_PLAYING
    private val paused = PlaybackState.STATE_PAUSED
    private val buffering = PlaybackState.STATE_BUFFERING

    private fun s(id: String, state: Int?, usable: Boolean = true, pkg: String = id) =
        SessionInfo(id, pkg, usable, state)

    @Test fun twoAppsPlayingKeepsCurrent() {
        val list = listOf(s("yt", playing), s("spotify", playing))
        assertEquals("spotify", SessionSelector.select(list, "spotify"))
        assertEquals("yt", SessionSelector.select(list, "yt"))
    }

    @Test fun twoAppsPlayingWithoutCurrentUsesSystemOrder() {
        assertEquals("yt", SessionSelector.select(listOf(s("yt", playing), s("spotify", playing)), null))
    }

    @Test fun switchesWhenCurrentPausedAndOtherPlays() {
        val list = listOf(s("spotify", paused), s("yt", playing))
        assertEquals("yt", SessionSelector.select(list, "spotify"))
    }

    @Test fun noFlappingSequence() {
        var cur: String? = null
        cur = SessionSelector.select(listOf(s("spotify", playing), s("yt", paused)), cur)
        assertEquals("spotify", cur)
        cur = SessionSelector.select(listOf(s("spotify", playing), s("yt", playing)), cur)
        assertEquals("spotify", cur)
        cur = SessionSelector.select(listOf(s("spotify", paused), s("yt", playing)), cur)
        assertEquals("yt", cur)
        cur = SessionSelector.select(listOf(s("spotify", playing), s("yt", playing)), cur)
        assertEquals("yt", cur)
    }

    @Test fun bothPausedKeepsCurrent() {
        val list = listOf(s("spotify", paused), s("yt", paused))
        assertEquals("yt", SessionSelector.select(list, "yt"))
    }

    @Test fun bothPausedNoCurrentPicksFirst() {
        assertEquals("spotify", SessionSelector.select(listOf(s("spotify", paused), s("yt", paused)), null))
    }

    @Test fun sessionWithoutTitleIsIgnored() {
        val list = listOf(s("a", paused, usable = false), s("b", paused))
        assertEquals("b", SessionSelector.select(list, null))
    }

    @Test fun onlySessionWithoutTitleSelectsNothing() {
        assertNull(SessionSelector.select(listOf(s("a", paused, usable = false)), null))
    }

    @Test fun playingSessionWithoutTitleMakesUsWaitInsteadOfShowingPausedSong() {
        val list = listOf(s("spotify", playing, usable = false), s("yt", paused))
        assertNull(SessionSelector.select(list, "yt"))
    }

    @Test fun usablePlayingBeatsPlayingWithoutTitle() {
        val list = listOf(s("spotify", playing, usable = false), s("yt", playing))
        assertEquals("yt", SessionSelector.select(list, null))
    }

    @Test fun destroyedCurrentSessionFallsBack() {
        assertEquals("b", SessionSelector.select(listOf(s("b", paused)), "a"))
    }

    @Test fun noSessionsSelectsNothing() {
        assertNull(SessionSelector.select(emptyList<SessionInfo<String>>(), "a"))
    }

    @Test fun twoSessionsOfSameAppAreDistinguishedById() {
        val list = listOf(s("s1", paused, pkg = "spotify"), s("s2", playing, pkg = "spotify"))
        assertEquals("s2", SessionSelector.select(list, "s1"))
        val both = listOf(s("s1", playing, pkg = "spotify"), s("s2", playing, pkg = "spotify"))
        assertEquals("s2", SessionSelector.select(both, "s2"))
    }

    @Test fun bufferingCurrentIsKeptUnlessOtherIsPlaying() {
        assertEquals("spotify", SessionSelector.select(listOf(s("spotify", buffering), s("yt", paused)), "spotify"))
        assertEquals("yt", SessionSelector.select(listOf(s("spotify", buffering), s("yt", playing)), "spotify"))
    }

    @Test fun nullStateIsTreatedAsNotPlaying() {
        assertEquals("a", SessionSelector.select(listOf(s("a", null), s("b", paused)), "a"))
    }
}
