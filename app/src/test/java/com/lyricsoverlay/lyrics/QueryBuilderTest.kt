package com.lyricsoverlay.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QueryBuilderTest {
    private val spotify = "com.spotify.music"
    private val youtube = "com.google.android.youtube"

    @Test fun roundsDurationToSeconds() {
        val q = QueryBuilder.build(spotify, "Song", "Artist", "Album", 200_400).first()
        assertEquals(200, q.durationSec)
        assertEquals(201, QueryBuilder.build(spotify, "Song", "Artist", null, 200_500).first().durationSec)
    }

    @Test fun unknownDurationStaysNull() {
        assertEquals(null, QueryBuilder.build(spotify, "Song", "Artist", null, null).first().durationSec)
    }

    @Test fun blankArtistGivesNoQueries() {
        assertTrue(QueryBuilder.build(spotify, "Song", "", null, 1000).isEmpty())
        assertTrue(QueryBuilder.build(spotify, "Song", "   ", null, 1000).isEmpty())
    }

    @Test fun featuringAndRemasterVariantsAreDeduplicated() {
        val qs = QueryBuilder.build(spotify, "Song (feat. X) - Remastered 2011", "Artist", "Album", 200_000)
        assertEquals("Song - Remastered 2011", qs[0].title) // light: feat removed, remaster kept
        assertEquals("Song", qs[1].title)                   // heavy
        assertEquals(qs.size, qs.map { it.title + "|" + it.artist }.toSet().size)
    }

    @Test fun primaryArtistVariantIsAdded() {
        val qs = QueryBuilder.build(spotify, "Song", "A, B", null, 200_000)
        assertEquals(listOf("A, B", "A"), qs.map { it.artist })
    }

    @Test fun spotifyTitleIsNeverSplitOnDash() {
        val qs = QueryBuilder.build(spotify, "Artist - Song", "Someone", null, 1000)
        assertTrue(qs.all { it.artist == "Someone" })
    }

    @Test fun youtubeTitleIsSplitIntoArtistAndTitleFirst() {
        val qs = QueryBuilder.build(youtube, "Adele - Hello (Official Video)", "AdeleVEVO", null, 300_000)
        assertEquals("Hello", qs[0].title)
        assertEquals("Adele", qs[0].artist)
        assertTrue(qs.any { it.artist == "Adele" && it.title == "Hello" })
    }
}
