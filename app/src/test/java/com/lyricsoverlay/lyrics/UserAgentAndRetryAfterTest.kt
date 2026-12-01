package com.lyricsoverlay.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

class UserAgentAndRetryAfterTest {
    @Test fun userAgentContainsNameVersionAndHomepage() {
        assertEquals(
            "LyricsOverlay/0.2.1-phase2.1 (https://github.com/me/lyrics)",
            UserAgent.build("LyricsOverlay", "0.2.1-phase2.1", "https://github.com/me/lyrics"),
        )
    }

    @Test fun userAgentWithoutHomepageStillIdentifiesTheApp() {
        assertEquals("LyricsOverlay/1.0 (Android)", UserAgent.build("LyricsOverlay", "1.0", ""))
        assertEquals("LyricsOverlay/1.0 (Android)", UserAgent.build("LyricsOverlay", "1.0", null))
    }

    @Test fun userAgentDropsControlAndNonAsciiCharacters() {
        val ua = UserAgent.build("Lyrics Overlay", "1.0\r\nX-Evil: 1", "https://exa mple.org/ü")
        assertTrue(ua.none { it.code < 0x20 || it.code > 0x7E })
        assertTrue(!ua.contains("\n") && !ua.contains("\r"))
    }

    @Test fun retryAfterInSeconds() {
        assertEquals(120L, RetryAfter.parseSeconds("120", 0))
        assertEquals(5L, RetryAfter.parseSeconds("  5 ", 0))
        assertEquals(0L, RetryAfter.parseSeconds("-3", 0))
    }

    @Test fun retryAfterAsHttpDate() {
        val fmt = DateTimeFormatter.RFC_1123_DATE_TIME
        val now = ZonedDateTime.parse("Wed, 21 Oct 2015 07:27:30 GMT", fmt).toInstant().toEpochMilli()
        assertEquals(30L, RetryAfter.parseSeconds("Wed, 21 Oct 2015 07:28:00 GMT", now))
        assertEquals(0L, RetryAfter.parseSeconds("Wed, 21 Oct 2015 07:00:00 GMT", now)) // in the past
    }

    @Test fun retryAfterGarbageOrMissingIsNull() {
        assertNull(RetryAfter.parseSeconds("soon", 0))
        assertNull(RetryAfter.parseSeconds("", 0))
        assertNull(RetryAfter.parseSeconds("   ", 0))
        assertNull(RetryAfter.parseSeconds(null, 0))
    }
}
