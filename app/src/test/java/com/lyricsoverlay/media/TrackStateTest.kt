package com.lyricsoverlay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackStateTest {
    @Test fun playingTrackAdvancesWithTime() {
        assertEquals(12_000L, testTrack(pos = 10_000, at = 5_000).positionAt(7_000))
    }

    @Test fun positionNeverMovesBackwardsWhenTheReportIsNewerThanNow() {
        assertEquals(10_000L, testTrack(pos = 10_000, at = 5_000).positionAt(4_000))
    }

    @Test fun pausedTrackIgnoresTime() {
        assertEquals(10_000L, testTrack(playing = false, pos = 10_000, at = 5_000).positionAt(500_000))
    }

    @Test fun positionIsClampedToTheDuration() {
        assertEquals(200_000L, testTrack(pos = 199_000, at = 0, durationMs = 200_000).positionAt(10_000))
    }

    @Test fun unknownPositionStaysUnknown() {
        assertNull(testTrack(pos = null).positionAt(10_000))
    }
}
