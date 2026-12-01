package com.lyricsoverlay.media

import java.util.Locale
import kotlin.math.abs

/**
 * Decides whether two reports describe the same song, so late metadata (artist, album,
 * duration, artwork) enriches the current song instead of looking like a new one.
 *
 * 1. Same app is required.
 * 2. If both reports carry a media ID, the ID decides.
 * 3. Otherwise the title (case/whitespace-insensitive) must match; a blank artist or an unknown
 *    duration is "not known yet" and compatible with anything, but two known artists must match
 *    and two known durations must be within [DURATION_TOLERANCE_MS].
 *
 * Known weakness: two consecutive songs with the same title where the first had no artist yet
 * are treated as one song.
 */
object TrackIdentity {
    const val DURATION_TOLERANCE_MS = 2_000L

    private val whitespace = Regex("\\s+")

    private fun norm(s: String): String = s.trim().replace(whitespace, " ").lowercase(Locale.ROOT)

    fun isSameTrack(prev: TrackState, next: TrackState): Boolean {
        if (prev.packageName != next.packageName) return false

        val a = prev.mediaId
        val b = next.mediaId
        if (a != null && b != null) return a == b

        if (norm(prev.title) != norm(next.title)) return false
        if (prev.artist.isNotBlank() && next.artist.isNotBlank() && norm(prev.artist) != norm(next.artist)) {
            return false
        }
        val d1 = prev.durationMs
        val d2 = next.durationMs
        if (d1 != null && d2 != null && abs(d1 - d2) > DURATION_TOLERANCE_MS) return false
        return true
    }

    /** Playback fields come from [next]; descriptive fields keep what we already knew if [next] lacks them. */
    fun merge(prev: TrackState, next: TrackState): TrackState = next.copy(
        trackId = prev.trackId,
        mediaId = next.mediaId ?: prev.mediaId,
        artist = next.artist.ifBlank { prev.artist },
        album = next.album ?: prev.album,
        durationMs = next.durationMs ?: prev.durationMs,
        artwork = next.artwork ?: prev.artwork,
    )
}
