package com.lyricsoverlay.overlay

import com.lyricsoverlay.media.testTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 3.1: FULL mode shows two lines on each side; the extra lines also come only from the loaded lyrics. */
class OverlayContentFullModeTest {
    private val five = lyricsData(listOf(1_000L to "a", 2_000L to "b", 3_000L to "c", 4_000L to "d", 5_000L to "e"))
    private fun at(pos: Long) = OverlayContentBuilder.build(testTrack(pos = pos, at = 0, playing = false), ready(1, five), 0)

    @Test fun middleLineHasTwoLinesOnEachSide() {
        val c = at(3_500)
        assertEquals("a", c.previous2)
        assertEquals("b", c.previous)
        assertEquals("c", c.current)
        assertEquals("d", c.next)
        assertEquals("e", c.next2)
    }

    @Test fun firstLineHasNothingBefore() {
        val c = at(1_200)
        assertNull(c.previous)
        assertNull(c.previous2)
        assertEquals("b", c.next)
        assertEquals("c", c.next2)
    }

    @Test fun secondLineHasOneBefore() {
        val c = at(2_200)
        assertEquals("a", c.previous)
        assertNull(c.previous2)
    }

    @Test fun lastLineHasNothingAfter() {
        val c = at(9_000)
        assertNull(c.next)
        assertNull(c.next2)
        assertEquals("d", c.previous)
        assertEquals("c", c.previous2)
    }

    @Test fun beforeTheFirstLineThePreviewShowsTheFirstTwoRealLines() {
        val c = at(100)
        assertNull(c.previous)
        assertNull(c.previous2)
        assertEquals("a", c.next)
        assertEquals("b", c.next2)
    }

    @Test fun statusMessagesCarryNoLyricLines() {
        val c = OverlayContentBuilder.build(testTrack(), com.lyricsoverlay.lyrics.LyricsState.Loading(1), 0)
        assertNull(c.previous2)
        assertNull(c.next2)
    }

    @Test fun extraLinesAreAlwaysRealLyricsOrTheNote() {
        val source = setOf("a", "b", "c", "d", "e", OverlayContentBuilder.NOTE)
        for (pos in 0L..6_000L step 300L) {
            val c = at(pos)
            listOfNotNull(c.previous2, c.previous, c.current, c.next, c.next2).forEach {
                assertTrue("pos=$pos: $it", it in source)
            }
        }
    }

    @Test fun contentStillChangesOnlyWhenTheLineChanges() =
        assertEquals(at(3_100), at(3_900))
}
