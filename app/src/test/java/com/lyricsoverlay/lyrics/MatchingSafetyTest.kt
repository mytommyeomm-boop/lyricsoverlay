package com.lyricsoverlay.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchingSafetyTest {
    private val spotify = "com.spotify.music"

    private fun cand(
        title: String,
        artist: String = "Artist",
        dur: Double? = 200.0,
        instrumental: Boolean = false,
        plain: String? = "text",
        synced: String? = "[00:01.00]Hi",
    ) = LyricsCandidate(title, artist, "Album", dur, instrumental, plain, synced)

    private fun match(playing: String, c: LyricsCandidate, durMs: Long? = 200_000, artist: String = "Artist") =
        LyricsMatcher.best(QueryBuilder.build(spotify, playing, artist, "Album", durMs), listOf(c))

    // ---------- version markers ----------

    @Test fun tagsAreTakenOnlyFromBracketsAndDashSuffixes() {
        assertEquals(emptySet<String>(), TitleCleaner.versionTags("Live Forever"))
        assertEquals(setOf("live"), TitleCleaner.versionTags("Song (Live)"))
        assertEquals(setOf("edit"), TitleCleaner.versionTags("Song - Radio Edit"))
        assertEquals(setOf("acoustic"), TitleCleaner.versionTags("Song (Acoustic Version)"))
        assertEquals(emptySet<String>(), TitleCleaner.versionTags("Song (Remastered 2011)"))
        assertEquals(emptySet<String>(), TitleCleaner.versionTags("Song (feat. Guest)"))
    }

    @Test fun everyQueryVariantCarriesTheOriginalTitlesTags() {
        val queries = QueryBuilder.build(spotify, "Song (Live)", "Artist", "Album", 200_000)
        assertTrue(queries.isNotEmpty())
        assertTrue(queries.all { it.tags == setOf("live") })
    }

    @Test fun acousticVersionIsNotAcceptedForTheStudioRecording() {
        assertNull(match("Song", cand("Song (Acoustic Version)", dur = 200.0)))   // even with equal length
        assertNull(match("Song", cand("Song (Acoustic Version)"), durMs = null))
        assertNull(match("Song", cand("Song (Acoustic Version)", dur = 203.0)))
    }

    @Test fun liveVersionIsNotAcceptedForTheStudioRecordingAndViceVersa() {
        assertNull(match("Song", cand("Song - Live at Wembley", dur = 200.0)))
        assertNull(match("Song - Live", cand("Song", dur = 200.0)))
    }

    @Test fun liveRecordingMatchesALiveRecord() {
        assertNotNull(match("Song - Live at Wembley", cand("Song (Live)", dur = 200.0)))
    }

    @Test fun instrumentalVersionIsNeverShownForAVocalTrack() {
        val inst = cand("Song (Instrumental)", dur = 200.4, instrumental = true, plain = null, synced = null)
        assertNull(match("Song", inst))
    }

    @Test fun remixIsNotTheOriginal() {
        assertNull(match("Song", cand("Song (Remix)", dur = 200.0)))
    }

    @Test fun radioEditNeedsAlmostIdenticalLength() {
        assertNull(match("Song - Radio Edit", cand("Song", dur = 203.5)))
        assertNotNull(match("Song - Radio Edit", cand("Song", dur = 200.5)))
        assertNull(match("Song - Radio Edit", cand("Song"), durMs = null))
    }

    @Test fun remasteredStillMatchesTheOriginalRecord() {
        assertNotNull(match("Song - Remastered 2011", cand("Song")))
        assertNotNull(match("Song (2011 Remaster)", cand("Song (Remastered)")))
    }

    // ---------- title / artist ----------

    @Test fun differentSongBySameArtistIsRejected() {
        assertNull(match("Song", cand("Another Song")))
        assertNull(match("Hello", cand("Hello World")))
    }

    @Test fun sameTitleByAnotherArtistIsRejected() {
        assertNull(match("Song", cand("Song", artist = "Somebody Else")))
    }

    @Test fun featuringArtistsOnEitherSideStillMatch() {
        assertNotNull(match("Song (feat. Guest)", cand("Song"), artist = "Artist, Guest"))
        assertNotNull(match("Song", cand("Song (feat. Guest)", artist = "Artist feat. Guest")))
    }

    @Test fun guestAloneIsNotAnArtistMatchForAnotherPerformer() {
        assertNull(match("Song (feat. Guest)", cand("Song", artist = "Guest Star"), artist = "Artist"))
    }

    // ---------- Thai / English ----------

    @Test fun thaiTitleWithEnglishTranslationInBracketsMatchesThaiRecord() {
        assertEquals("รักนะ", TitleCleaner.heavyTitle("รักนะ (Love You)"))
        assertNotNull(match("รักนะ (Love You)", cand("รักนะ", artist = "ศิลปิน"), artist = "ศิลปิน"))
    }

    @Test fun sameScriptBracketIsNotTreatedAsTranslation() {
        assertEquals("Song (Part 2)", TitleCleaner.heavyTitle("Song (Part 2)"))
    }

    @Test fun thaiTitleDoesNotMatchADifferentThaiTitle() {
        assertNull(match("ไม่เป็นไร", cand("ฉันรักเธอ", artist = "ศิลปิน"), artist = "ศิลปิน"))
    }

    @Test fun thaiAndEnglishSpellingsOfTheSameSongAreNotGuessedToBeEqual() {
        assertNull(match("ไม่เป็นไร", cand("Mai Pen Rai", artist = "ศิลปิน"), artist = "ศิลปิน"))
    }

    // ---------- duration ----------

    @Test fun durationToleranceIsFiveSeconds() {
        assertNotNull(match("Song", cand("Song", dur = 204.9)))
        assertNull(match("Song", cand("Song", dur = 205.1)))
        assertNull(match("Song", cand("Song", dur = 194.0)))
    }

    @Test fun unusableDurationsBecomeUnknown() {
        assertEquals(null, QueryBuilder.build(spotify, "Song", "Artist", "Album", 0).first().durationSec)
        assertEquals(null, QueryBuilder.build(spotify, "Song", "Artist", "Album", -1_000).first().durationSec)
        assertEquals(null, QueryBuilder.build(spotify, "Song", "Artist", "Album", 400).first().durationSec) // rounds to 0
    }
}
