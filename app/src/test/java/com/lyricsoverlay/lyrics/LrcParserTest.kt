package com.lyricsoverlay.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {
    @Test fun parsesBasicLines() {
        val lines = LrcParser.parse("[00:12.34]Hello\n[01:02.5]World")
        assertEquals(listOf(LyricsLine(12_340, "Hello"), LyricsLine(62_500, "World")), lines)
    }

    @Test fun supportsThreeDigitAndMissingFraction() {
        val lines = LrcParser.parse("[00:01.123]A\n[00:02]B")
        assertEquals(1_123L, lines[0].timeMs)
        assertEquals(2_000L, lines[1].timeMs)
    }

    @Test fun multipleTimestampsOnOneLine() {
        val lines = LrcParser.parse("[00:10.00][00:30.00]Chorus")
        assertEquals(listOf(LyricsLine(10_000, "Chorus"), LyricsLine(30_000, "Chorus")), lines)
    }

    @Test fun outputIsSortedByTime() {
        val lines = LrcParser.parse("[00:30.00]B\n[00:10.00]A")
        assertEquals(listOf("A", "B"), lines.map { it.text })
    }

    @Test fun metadataAndOffsetTagsAreIgnored() {
        val lines = LrcParser.parse("[ti:Title]\n[ar:Artist]\n[offset:+500]\n[00:01.00]Line")
        assertEquals(listOf(LyricsLine(1_000, "Line")), lines)
    }

    @Test fun wordLevelTagsAreStripped() {
        val lines = LrcParser.parse("[00:01.00]<00:01.00>Hel<00:01.50>lo")
        assertEquals("Hello", lines.single().text)
    }

    @Test fun bomAndWindowsLineEndings() {
        val lines = LrcParser.parse("\uFEFF[00:01.00]A\r\n[00:02.00]B\r\n")
        assertEquals(listOf("A", "B"), lines.map { it.text })
    }

    @Test fun emptyTextLineIsKeptAsGap() {
        val lines = LrcParser.parse("[00:01.00]A\n[00:05.00]\n[00:09.00]B")
        assertEquals(3, lines.size)
        assertEquals("", lines[1].text)
    }

    @Test fun invalidSecondsAreSkipped() {
        assertTrue(LrcParser.parse("[00:75.00]Bad").isEmpty())
    }

    @Test fun plainTextWithoutTimestampsYieldsNothing() {
        val lines = LrcParser.parse("Just some\nplain lyrics")
        assertTrue(lines.isEmpty())
        assertFalse(LrcParser.isUsable(lines))
    }

    @Test fun onlyBlankLinesAreNotUsable() {
        assertFalse(LrcParser.isUsable(LrcParser.parse("[00:01.00]\n[00:02.00]  ")))
    }
}
