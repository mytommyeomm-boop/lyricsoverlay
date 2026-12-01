package com.lyricsoverlay.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileLyricsCacheTest {
    private val q = TrackQuery("Song", "Artist", "Album", 200)

    private fun tmp(): File = Files.createTempDirectory("lyrics-cache").toFile()

    private fun synced(dur: Double? = 200.0) = LyricsData.create(
        "LRCLIB", "Song", "Artist", dur, false, "[00:01.00]Hello\n[00:05.00]World", "Hello\nWorld",
    )

    @Test fun foundEntrySurvivesAcrossInstances() {
        val dir = tmp()
        FileLyricsCache(dir).putFound(q, synced())
        val hit = FileLyricsCache(dir).get(q) as CacheEntry.Found // new instance: read from disk
        assertEquals(2, hit.data.syncedLines.size)
        assertEquals("Hello\nWorld", hit.data.plain)
    }

    @Test fun differentSpellingOfSameSongHitsSameEntry() {
        val cache = FileLyricsCache(tmp())
        cache.putFound(q, synced())
        assertNotNull(cache.get(TrackQuery("SONG (Remastered 2011)", "artist", null, 201)))
    }

    @Test fun notFoundExpiresAfterSixHours() {
        var now = 0L
        val cache = FileLyricsCache(tmp(), clock = { now })
        cache.putNotFound(q)
        assertEquals(CacheEntry.NotFound, cache.get(q))
        now = FileLyricsCache.TTL_NOT_FOUND + 1
        assertNull(cache.get(q))
    }

    @Test fun plainOnlyExpiresBeforeSynced() {
        var now = 0L
        val cache = FileLyricsCache(tmp(), clock = { now })
        val plainOnly = LyricsData.create("LRCLIB", "Song", "Artist", 200.0, false, null, "text")
        cache.putFound(q, plainOnly)
        now = FileLyricsCache.TTL_PLAIN + 1
        assertNull(cache.get(q))
        cache.putFound(q, synced())
        now += FileLyricsCache.TTL_PLAIN + 1
        assertTrue(cache.get(q) is CacheEntry.Found)
    }

    @Test fun differentVersionByDurationIsAMiss() {
        val cache = FileLyricsCache(tmp())
        cache.putFound(q, synced(dur = 200.0))
        assertNull(cache.get(TrackQuery("Song", "Artist", "Album", 230)))
    }

    @Test fun corruptFileIsIgnoredAndRemoved() {
        val dir = tmp()
        FileLyricsCache(dir).putFound(q, synced())
        val file = dir.listFiles { f -> f.extension == "json" }!!.single()
        file.writeText("{not json")
        assertNull(FileLyricsCache(dir).get(q))
        assertTrue(!file.exists())
    }

    @Test fun oldestFilesArePrunedBeyondLimit() {
        val dir = tmp()
        val cache = FileLyricsCache(dir, maxFiles = 3)
        for (i in 1..6) {
            cache.putFound(TrackQuery("Song $i", "Artist", null, null), synced())
            Thread.sleep(5)
        }
        assertTrue(dir.listFiles { f -> f.extension == "json" }!!.size <= 3)
    }

    @Test fun unwritableDirectoryDoesNotBreakTheMemoryLayer() {
        val blocker = File.createTempFile("not-a-dir", ".tmp")
        val cache = FileLyricsCache(File(blocker, "sub")) // cannot be created
        cache.putFound(q, synced())
        assertTrue(cache.get(q) is CacheEntry.Found)
    }
}
