package com.lyricsoverlay.media

import kotlin.math.abs
import kotlin.math.min

/**
 * Decides whether a new playback report is a real seek or just normal position error.
 *
 * Players report position as (position, lastUpdateTime) and we extrapolate between reports,
 * so small differences are expected: rounding, delayed callbacks, clock/speed drift.
 * The tolerance is 2 s, growing by 2 % of the time since the previous report while the song
 * was playing (drift accumulates only while playing), capped at 5 s.
 */
object SeekDetector {
    const val BASE_TOLERANCE_MS = 2_000L
    const val MAX_TOLERANCE_MS = 5_000L
    const val DRIFT_RATIO = 0.02

    /** Returns the new position if [next] is a seek relative to [prev], otherwise null. */
    fun detect(prev: TrackState, next: TrackState, now: Long): Long? {
        if (prev.trackId != next.trackId) return null
        // Same report seen again (e.g. a metadata-only callback): nothing moved.
        if (prev.basePositionMs == next.basePositionMs &&
            prev.baseElapsedRealtime == next.baseElapsedRealtime &&
            prev.playbackState == next.playbackState &&
            prev.speed == next.speed
        ) return null

        val expected = prev.positionAt(now) ?: return null
        val actual = next.positionAt(now) ?: return null

        val playedSinceReport = if (prev.isPlaying) (now - prev.baseElapsedRealtime).coerceAtLeast(0L) else 0L
        val tolerance = min(MAX_TOLERANCE_MS, BASE_TOLERANCE_MS + (playedSinceReport * DRIFT_RATIO).toLong())
        return if (abs(actual - expected) > tolerance) actual else null
    }
}
