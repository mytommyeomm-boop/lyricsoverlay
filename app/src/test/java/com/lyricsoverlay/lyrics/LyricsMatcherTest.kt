package com.lyricsoverlay.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsMatcherTest {
    private val q = TrackQuery("Song", "Artist", "Album", 200)

    private fun cand(
        title: String = "Song",
        artist: String = "Artist",
        dur: Double? = 200.0,
        synced: String? = "[00:01.00]Hi",
        plain: String? = "Hi",
        instrumental: Boolean = false,
    ) = LyricsCandidate(title, artist, "Album", dur, instrumental, plain, synced)

    @Test fun exactMatchIsAccepted() = assertNotNull(LyricsMatcher.score(q, cand()))

    @Test fun differentTitleIsRejected() = assertNull(LyricsMatcher.score(q, cand(title = "Other Song")))

    @Test fun differentArtistIsRejected() = assertNull(LyricsMatcher.score(q, cand(artist = "Somebody Else")))

    @Test fun prefixTitleIsRejected() =
        assertNull(LyricsMatcher.score(TrackQuery("Love Me", "Artist", null, 200), cand(title = "Love Me Do")))

    @Test fun durationBeyondFiveSecondsIsRejected() {
        assertNull(LyricsMatcher.score(q, cand(dur = 206.0)))
        assertNotNull(LyricsMatcher.score(q, cand(dur = 204.0)))
    }

    @Test fun unknownDurationIsNotRejected() {
        assertNotNull(LyricsMatcher.score(q, cand(dur = null)))
        assertNotNull(LyricsMatcher.score(TrackQuery("Song", "Artist", null, null), cand()))
    }

    @Test fun remasterAndFeaturingNoiseIsIgnoredOnBothSides() {
        assertNotNull(LyricsMatcher.score(q, cand(title = "Song (Remastered 2011)")))
        assertNotNull(LyricsMatcher.score(TrackQuery("Song (feat. X)", "Artist", null, 200), cand()))
    }

    @Test fun multiArtistQueryMatchesPrimaryArtistRecord() {
        assertNotNull(LyricsMatcher.score(TrackQuery("Song", "Artist, Guest", null, 200), cand()))
    }

    @Test fun accentsAndCaseAreIgnored() {
        assertNotNull(LyricsMatcher.score(TrackQuery("SONG", "BEYONCÉ", null, 200), cand(artist = "Beyonce")))
    }

    @Test fun candidateWithoutAnyContentIsSkipped() {
        val empty = cand(synced = null, plain = null)
        assertNull(LyricsMatcher.best(listOf(q), listOf(empty)))
    }

    @Test fun badTimestampsWithoutPlainTextAreSkipped() {
        assertNull(LyricsMatcher.best(listOf(q), listOf(cand(synced = "no timestamps here", plain = null))))
    }

    @Test fun bestPrefersCloserDurationAndSyncedLyrics() {
        val far = cand(dur = 204.5, synced = null)
        val near = cand(dur = 200.2, synced = "[00:01.00]Hi")
        assertEquals(near, LyricsMatcher.best(listOf(q), listOf(far, near))?.candidate)
    }

    @Test fun anyOfSeveralQueriesCanMatch() {
        val queries = listOf(TrackQuery("Wrong Title", "Artist", null, 200), q)
        assertNotNull(LyricsMatcher.best(queries, listOf(cand())))
    }

    @Test fun thaiTitlesMatchByThemselves() {
        val th = TrackQuery("ไม่เป็นไร", "ศิลปิน", null, 200)
        assertNotNull(LyricsMatcher.score(th, cand(title = "ไม่เป็นไร", artist = "ศิลปิน")))
        assertTrue(LyricsMatcher.titleSimilarity("ไม่เป็นไร", "ฉันรักเธอ") < LyricsMatcher.TITLE_MIN)
    }
}
