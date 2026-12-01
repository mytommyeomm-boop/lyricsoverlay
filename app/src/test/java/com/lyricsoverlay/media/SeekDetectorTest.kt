package com.lyricsoverlay.media

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekDetectorTest {

    @Test fun normalUpdateIsNotSeek() {
        // expected 15_000 at now=5_000, player reports 15_400
        assertNull(SeekDetector.detect(testTrack(), testTrack(pos = 15_400, at = 5_000), now = 5_000))
    }

    @Test fun jitterBelowToleranceIsNotSeek() {
        assertNull(SeekDetector.detect(testTrack(), testTrack(pos = 16_900, at = 5_000), now = 5_000))
    }

    @Test fun forwardSeekIsDetected() {
        val r = SeekDetector.detect(testTrack(), testTrack(pos = 60_000, at = 5_000), now = 5_000)
        assertTrue(r == 60_000L)
    }

    @Test fun backwardSeekIsDetected() {
        val r = SeekDetector.detect(testTrack(), testTrack(pos = 2_000, at = 5_000), now = 5_000)
        assertTrue(r == 2_000L)
    }

    @Test fun pauseIsNotSeek() {
        assertNull(SeekDetector.detect(testTrack(), testTrack(playing = false, pos = 15_300, at = 5_000), now = 5_000))
    }

    @Test fun pauseThenResumeIsNotSeek() {
        val playing = testTrack(pos = 10_000, at = 0)
        val paused = testTrack(playing = false, pos = 15_050, at = 5_000)
        val resumed = testTrack(pos = 15_050, at = 65_000)
        assertNull(SeekDetector.detect(playing, paused, now = 5_000))
        assertNull(SeekDetector.detect(paused, resumed, now = 65_000))
    }

    @Test fun seekWhilePausedIsDetected() {
        val prev = testTrack(playing = false, pos = 10_000, at = 0)
        val r = SeekDetector.detect(prev, testTrack(playing = false, pos = 90_000, at = 600_000), now = 600_000)
        assertTrue(r == 90_000L)
    }

    @Test fun smallChangeWhilePausedIsNotSeek() {
        val prev = testTrack(playing = false, pos = 10_000, at = 0)
        assertNull(SeekDetector.detect(prev, testTrack(playing = false, pos = 10_500, at = 600_000), now = 600_000))
    }

    @Test fun longGapAllowsSomeDrift() {
        // 100 s since last report: tolerance = 2 s + 2 s = 4 s
        val prev = testTrack(pos = 0, at = 0)
        assertNull(SeekDetector.detect(prev, testTrack(pos = 103_500, at = 100_000), now = 100_000))
        assertTrue(SeekDetector.detect(prev, testTrack(pos = 106_000, at = 100_000), now = 100_000) == 106_000L)
    }

    @Test fun identicalReportIsIgnored() {
        assertNull(SeekDetector.detect(testTrack(), testTrack(), now = 5_000))
    }

    @Test fun differentTrackIdIsIgnored() {
        assertNull(SeekDetector.detect(testTrack(trackId = 1), testTrack(trackId = 2, pos = 90_000, at = 5_000), now = 5_000))
    }

    @Test fun lateMetadataDoesNotTriggerSeek() {
        // artist arrives later; same position report => no seek
        val prev = testTrack(artist = "")
        val next = testTrack(artist = "Artist")
        assertNull(SeekDetector.detect(prev, next, now = 5_000))
    }

    @Test fun unknownPositionIsIgnored() {
        assertNull(SeekDetector.detect(testTrack(), testTrack(pos = null, at = 5_000), now = 5_000))
    }
}
