package com.lyricsoverlay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackIdentityTest {

    @Test fun artistArrivingLaterIsSameTrack() {
        val prev = testTrack(artist = "", album = null, durationMs = null)
        val next = testTrack(artist = "Daft Punk", album = null, durationMs = null)
        assertTrue(TrackIdentity.isSameTrack(prev, next))
        val merged = TrackIdentity.merge(prev, next)
        assertEquals("Daft Punk", merged.artist)
        assertEquals(prev.trackId, merged.trackId)
    }

    @Test fun albumArrivingLaterIsSameTrack() {
        val prev = testTrack(album = null)
        val next = testTrack(album = "Discovery")
        assertTrue(TrackIdentity.isSameTrack(prev, next))
        assertEquals("Discovery", TrackIdentity.merge(prev, next).album)
    }

    @Test fun durationArrivingLaterIsSameTrack() {
        val prev = testTrack(durationMs = null)
        val next = testTrack(durationMs = 200_000)
        assertTrue(TrackIdentity.isSameTrack(prev, next))
        assertEquals(200_000L, TrackIdentity.merge(prev, next).durationMs)
    }

    @Test fun mergeKeepsKnownValuesIfLaterReportDropsThem() {
        val prev = testTrack(artist = "Artist", album = "Album", durationMs = 200_000)
        val next = testTrack(artist = "", album = null, durationMs = null)
        assertTrue(TrackIdentity.isSameTrack(prev, next))
        val merged = TrackIdentity.merge(prev, next)
        assertEquals("Artist", merged.artist)
        assertEquals("Album", merged.album)
        assertEquals(200_000L, merged.durationMs)
    }

    @Test fun mergeTakesPlaybackFieldsFromNewReport() {
        val prev = testTrack(pos = 1_000, at = 0)
        val next = testTrack(pos = 9_000, at = 8_000, playing = false)
        val merged = TrackIdentity.merge(prev, next)
        assertEquals(9_000L, merged.basePositionMs)
        assertFalse(merged.isPlaying)
    }

    @Test fun realTrackChangeDifferentTitle() {
        assertFalse(TrackIdentity.isSameTrack(testTrack(title = "One"), testTrack(title = "Two")))
    }

    @Test fun sameTitleDifferentArtistIsNewTrack() {
        assertFalse(TrackIdentity.isSameTrack(testTrack(artist = "A"), testTrack(artist = "B")))
    }

    @Test fun sameTitleArtistButDifferentDurationIsNewTrack() {
        assertFalse(TrackIdentity.isSameTrack(testTrack(durationMs = 200_000), testTrack(durationMs = 250_000)))
    }

    @Test fun smallDurationDifferenceIsSameTrack() {
        assertTrue(TrackIdentity.isSameTrack(testTrack(durationMs = 200_000), testTrack(durationMs = 200_900)))
    }

    @Test fun equalMediaIdIsSameTrackEvenIfTextChanges() {
        val prev = testTrack(mediaId = "id-1", title = "Song")
        val next = testTrack(mediaId = "id-1", title = "Song (Remastered)", artist = "")
        assertTrue(TrackIdentity.isSameTrack(prev, next))
    }

    @Test fun differentMediaIdIsNewTrackEvenIfTextEqual() {
        assertFalse(TrackIdentity.isSameTrack(testTrack(mediaId = "id-1"), testTrack(mediaId = "id-2")))
    }

    @Test fun mediaIdArrivingLaterIsSameTrack() {
        val prev = testTrack(mediaId = null)
        val next = testTrack(mediaId = "id-1")
        assertTrue(TrackIdentity.isSameTrack(prev, next))
        assertEquals("id-1", TrackIdentity.merge(prev, next).mediaId)
    }

    @Test fun differentAppIsNewTrack() {
        val a = testTrack(pkg = "com.spotify.music")
        val b = testTrack(pkg = "com.google.android.apps.youtube.music")
        assertFalse(TrackIdentity.isSameTrack(a, b))
    }

    @Test fun caseAndWhitespaceAreIgnored() {
        assertTrue(TrackIdentity.isSameTrack(testTrack(title = "Hello  World", artist = "ADELE"), testTrack(title = " hello world ", artist = "Adele")))
    }

    @Test fun pauseAndResumeAreSameTrack() {
        assertTrue(TrackIdentity.isSameTrack(testTrack(playing = true), testTrack(playing = false)))
    }

    @Test fun mediaIdNullStaysNullWhenNeverProvided() {
        assertNull(TrackIdentity.merge(testTrack(), testTrack()).mediaId)
    }
}
