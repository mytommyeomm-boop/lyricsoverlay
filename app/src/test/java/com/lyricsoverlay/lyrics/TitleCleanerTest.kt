package com.lyricsoverlay.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleCleanerTest {
    @Test fun lightRemovesFeaturingInBrackets() = assertEquals("Song", TitleCleaner.lightTitle("Song (feat. Guest)"))
    @Test fun lightRemovesFeaturingSuffix() = assertEquals("Song", TitleCleaner.lightTitle("Song feat. Guest"))
    @Test fun lightRemovesVideoTags() = assertEquals("Title", TitleCleaner.lightTitle("Title (Official Video)"))
    @Test fun lightRemovesWithCredit() = assertEquals("Song", TitleCleaner.lightTitle("Song (with Guest)"))
    @Test fun lightKeepsRemasterInfo() =
        assertEquals("Song (Remastered 2011)", TitleCleaner.lightTitle("Song (Remastered 2011)"))
    @Test fun heavyRemovesRemasterBracket() = assertEquals("Song", TitleCleaner.heavyTitle("Song (Remastered 2011)"))
    @Test fun heavyRemovesDashRemaster() = assertEquals("Song", TitleCleaner.heavyTitle("Song - Remastered 2011"))
    @Test fun heavyRemovesRadioEdit() = assertEquals("Wake Me Up", TitleCleaner.heavyTitle("Wake Me Up - Radio Edit"))
    @Test fun heavyRemovesLiveSuffix() = assertEquals("Song", TitleCleaner.heavyTitle("Song - Live at Wembley"))
    @Test fun otherBracketsAreKept() = assertEquals("Song (Part 2)", TitleCleaner.heavyTitle("Song (Part 2)"))
    @Test fun hyphenInsideWordIsKept() = assertEquals("Jay-Z Song", TitleCleaner.heavyTitle("Jay-Z Song"))
    @Test fun neverReturnsEmpty() = assertEquals("(Official Video)", TitleCleaner.lightTitle("(Official Video)"))

    @Test fun artistTopicAndVevoSuffixes() {
        assertEquals("Daft Punk", TitleCleaner.cleanArtist("Daft Punk - Topic"))
        assertEquals("Adele", TitleCleaner.cleanArtist("AdeleVEVO"))
    }

    @Test fun artistParts() {
        assertEquals(listOf("A", "B", "C"), TitleCleaner.artistParts("A, B feat. C"))
        assertEquals("A", TitleCleaner.primaryArtist("A & B"))
    }

    @Test fun foldStripsLatinAccentsPunctuationAndApostrophes() {
        assertEquals("beyonce", TextMatch.fold("Beyoncé"))
        assertEquals(TextMatch.fold("Don't Stop"), TextMatch.fold("Dont Stop"))
        assertEquals("rock and roll", TextMatch.fold("Rock & Roll!"))
    }

    @Test fun foldKeepsThaiIntact() {
        assertEquals("สวัสดี", TextMatch.fold("สวัสดี"))
        assertEquals("ไม่เป็นไร", TextMatch.fold("ไม่เป็นไร"))
    }

    @Test fun similarityBehaviour() {
        assertEquals(1.0, TextMatch.textSimilarity("love me", "love me"), 0.0)
        assertTrue(TextMatch.textSimilarity("love me", "love me do") < 0.85)
        assertTrue(TextMatch.textSimilarity("hello", "helo") > 0.5)
    }
}
