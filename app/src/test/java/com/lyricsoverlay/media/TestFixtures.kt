package com.lyricsoverlay.media

import android.media.session.PlaybackState

internal fun testTrack(
    trackId: Long = 1,
    mediaId: String? = null,
    pkg: String = "com.spotify.music",
    title: String = "Song",
    artist: String = "Artist",
    album: String? = "Album",
    durationMs: Long? = 200_000,
    playing: Boolean = true,
    state: Int = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
    pos: Long? = 10_000,
    at: Long = 0,
) = TrackState(
    trackId = trackId,
    mediaId = mediaId,
    packageName = pkg,
    appName = SupportedApps.names[pkg] ?: pkg,
    title = title,
    artist = artist,
    album = album,
    durationMs = durationMs,
    isPlaying = state == PlaybackState.STATE_PLAYING,
    playbackState = state,
    basePositionMs = pos,
    baseElapsedRealtime = at,
    speed = 1f,
    artwork = null,
)
