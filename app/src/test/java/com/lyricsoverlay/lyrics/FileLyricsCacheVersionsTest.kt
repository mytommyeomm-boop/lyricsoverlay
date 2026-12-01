package com.lyricsoverlay.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileLyricsCacheVersionsTest {
    private fun q(dur: Int?) = TrackQuery("Song", "Artist", "Album", dur)

    private fun tmp(): File = Files.createTempDirectory("lyrics-versions").toFile()

    private fun synced(title: String, dur: Double) = LyricsData.create(
        "LRCLIB", title, "Artist", dur, false, "[00:01.00]Hello\n[00:05.00]World", "Hello\nWorld",
    )

    private fun plainOnly(dur: Double) = LyricsData.create("LRCLIB", "Song", "Artist", dur, false, null, "text")

    private fun found(c: FileLyricsCache, query: TrackQuery) = (c.get(query) as CacheEntry.Found).data

    private fun onlyFile(dir: File) = dir.listFiles { f -> f.extension == "json" }!!.single()

    @Test fun studioAndLiveVersionsCoexist() {
        val cache = FileLyricsCache(tmp())
        cache.putFound(q(200), synced("Song", 200.0))
        cache.putFound(q(260), synced("Song (Live)", 260.0))
        assertEquals("Song", found(cache, q(200)).matchedTitle)
        assertEquals("Song (Live)", found(cache, q(260)).matchedTitle)
    }

    @Test fun versionsSurviveARestart() {
        val dir = tmp()
        FileLyricsCache(dir).apply {
            putFound(q(200), synced("Song", 200.0))
            putFound(q(260), synced("Song (Live)", 260.0))
        }
        val fresh = FileLyricsCache(dir)
        assertEquals("Song", found(fresh, q(201)).matchedTitle)
        assertEquals("Song (Live)", found(fresh, q(259)).matchedTitle)
    }

    @Test fun notFoundForOneDurationNeverBlocksAnotherVersion() {
        val cache = FileLyricsCache(tmp())
        cache.putNotFound(q(200))
        cache.putFound(q(260), synced("Song (Live)", 260.0))
        assertEquals(CacheEntry.NotFound, cache.get(q(200)))
        assertEquals(260.0, found(cache, q(260)).matchedDurationSec!!, 0.0)
        assertNull(cache.get(q(400))) // unknown version: neither entry applies
    }

    @Test fun aFindReplacesAnEarlierNotFoundOfTheSameVersion() {
        val cache = FileLyricsCache(tmp())
        cache.putNotFound(q(200))
        cache.putFound(q(200), synced("Song", 200.0))
        assertTrue(cache.get(q(200)) is CacheEntry.Found)
    }

    @Test fun aLaterNotFoundDoesNotDeleteACachedFind() {
        val cache = FileLyricsCache(tmp())
        cache.putFound(q(200), synced("Song", 200.0))
        cache.putNotFound(q(200)) // e.g. a forced refresh that found nothing this time
        assertTrue(cache.get(q(200)) is CacheEntry.Found)
    }

    @Test fun refreshOfTheSameVersionReplacesTheOldEntry() {
        val dir = tmp()
        val cache = FileLyricsCache(dir)
        cache.putFound(q(200), plainOnly(200.0))
        cache.putFound(q(200), synced("Song", 200.0))
        assertTrue(found(cache, q(200)).hasSynced)
        assertEquals(1, Regex("\"kind\":\"found\"").findAll(onlyFile(dir).readText()).count())
    }

    @Test fun atMostFourVersionsAreKeptPerSong() {
        val dir = tmp()
        val cache = FileLyricsCache(dir)
        for (d in listOf(100, 130, 160, 190, 220, 250)) cache.putFound(q(d), synced("Song v$d", d.toDouble()))
        assertEquals(FileLyricsCache.MAX_VERSIONS, Regex("\"ts\"").findAll(onlyFile(dir).readText()).count())
        assertEquals("Song v250", found(cache, q(250)).matchedTitle) // newest kept
        assertNull(cache.get(q(100)))                                  // oldest dropped
    }

    @Test fun expiredVersionIsDroppedAndTheOthersStay() {
        var now = 0L
        val cache = FileLyricsCache(tmp(), clock = { now })
        cache.putNotFound(q(260))
        now = FileLyricsCache.TTL_NOT_FOUND - 1
        cache.putFound(q(200), synced("Song", 200.0))
        now = FileLyricsCache.TTL_NOT_FOUND + 1
        assertNull(cache.get(q(260)))
        assertNotNull(cache.get(q(200)))
    }

    @Test fun clockGoingBackwardsInvalidatesEntriesInsteadOfTrustingThem() {
        var now = 1_000_000L
        val cache = FileLyricsCache(tmp(), clock = { now })
        cache.putFound(q(200), synced("Song", 200.0))
        now = 10L
        assertNull(cache.get(q(200)))
    }

    @Test fun entriesInTheOldFormatAreIgnoredAndRemoved() {
        val dir = tmp()
        FileLyricsCache(dir).putFound(q(200), synced("Song", 200.0))
        val file = onlyFile(dir)
        file.writeText(file.readText().replace("\"v\":2", "\"v\":1"))
        assertNull(FileLyricsCache(dir).get(q(200)))
        assertFalse(file.exists())
    }

    @Test fun anotherSongIsNotAffected() {
        val cache = FileLyricsCache(tmp())
        cache.putFound(q(200), synced("Song", 200.0))
        assertNull(cache.get(TrackQuery("Other", "Artist", "Album", 200)))
    }
}
