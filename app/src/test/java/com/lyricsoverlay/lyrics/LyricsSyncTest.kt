package com.lyricsoverlay.lyrics

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsSyncTest {
    private val lines = listOf(
        LyricsLine(1_000, "a"), LyricsLine(5_000, "b"), LyricsLine(9_000, "c"),
    )

    @Test fun beforeFirstLineIsMinusOne() = assertEquals(-1, LyricsSync.activeIndex(lines, 999))
    @Test fun exactTimestampIsActive() = assertEquals(1, LyricsSync.activeIndex(lines, 5_000))
    @Test fun betweenLinesKeepsPrevious() = assertEquals(1, LyricsSync.activeIndex(lines, 8_999))
    @Test fun afterLastLineStaysOnLast() = assertEquals(2, LyricsSync.activeIndex(lines, 600_000))
    @Test fun emptyListIsMinusOne() = assertEquals(-1, LyricsSync.activeIndex(emptyList(), 5_000))

    @Test fun seekBackAndForwardFollowsPosition() {
        assertEquals(2, LyricsSync.activeIndex(lines, 9_500))
        assertEquals(0, LyricsSync.activeIndex(lines, 1_500)) // backward seek
        assertEquals(2, LyricsSync.activeIndex(lines, 20_000)) // forward seek
    }

    @Test fun equalTimestampsPickLastOne() {
        val dup = listOf(LyricsLine(1_000, "a"), LyricsLine(1_000, "b"))
        assertEquals(1, LyricsSync.activeIndex(dup, 1_000))
    }
}
