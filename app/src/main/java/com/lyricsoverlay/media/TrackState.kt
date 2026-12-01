package com.lyricsoverlay.media

import android.graphics.Bitmap
import android.media.session.PlaybackState
import android.os.SystemClock

object SupportedApps {
    val names: Map<String, String> = mapOf(
        "com.spotify.music" to "Spotify",
        "com.google.android.youtube" to "YouTube",
        "com.google.android.apps.youtube.music" to "YouTube Music",
    )
}

/** Snapshot of what a media session reported. Position is extrapolated, never invented. */
data class TrackState(
    /**
     * Identifies one song for as long as it plays. Assigned by MediaTracker; stays the same when
     * artist/album/duration/artwork arrive late and across pause/resume, changes only for a new song.
     */
    val trackId: Long,
    /** METADATA_KEY_MEDIA_ID when the player provides one. */
    val mediaId: String?,
    val packageName: String,
    val appName: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long?,
    val isPlaying: Boolean,
    val playbackState: Int,
    /** Position reported by the app at [baseElapsedRealtime]; null if the app does not report it. */
    val basePositionMs: Long?,
    val baseElapsedRealtime: Long,
    val speed: Float,
    /** Downscaled copy (max 512 px). Kept from the first report for this song. */
    val artwork: Bitmap?,
) {
    /** False when the player gave no artist at all; lyrics lookup (Phase 2) must handle this. */
    val hasArtist: Boolean get() = artist.isNotBlank()

    val stateLabel: String
        get() = when (playbackState) {
            PlaybackState.STATE_PLAYING -> "Playing"
            PlaybackState.STATE_PAUSED -> "Paused"
            PlaybackState.STATE_BUFFERING -> "Buffering"
            PlaybackState.STATE_STOPPED -> "Stopped"
            PlaybackState.STATE_NONE -> "No state"
            else -> "State $playbackState"
        }

    /** Current position in ms, or null if the player does not expose it. */
    fun positionAt(now: Long = SystemClock.elapsedRealtime()): Long? {
        val base = basePositionMs ?: return null
        val elapsed = (now - baseElapsedRealtime).coerceAtLeast(0L) // a newer report than `now` must not move backwards
        val p = if (isPlaying) base + (elapsed * speed).toLong() else base
        val max = durationMs
        return if (max != null) p.coerceIn(0L, max) else p.coerceAtLeast(0L)
    }
}

sealed interface MediaEvent {
    /** A different song started (or the first song was detected). */
    data class TrackChanged(val track: TrackState) : MediaEvent

    /** Same song, but artist/album/duration/title text changed (e.g. artist arrived late). */
    data class MetadataUpdated(val track: TrackState) : MediaEvent
    data class PlayStateChanged(val isPlaying: Boolean) : MediaEvent
    data class Seeked(val positionMs: Long) : MediaEvent
    data object SessionLost : MediaEvent
}
