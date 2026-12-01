package com.lyricsoverlay.overlay

import android.os.SystemClock
import com.lyricsoverlay.lyrics.LyricsState
import com.lyricsoverlay.lyrics.LyricsSync
import com.lyricsoverlay.lyrics.trackIdOrNull
import com.lyricsoverlay.media.TrackState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * What the floating window shows. A small value type: the window only redraws when it changes.
 * [isLyrics] is true only when [current] is a real lyric line of the playing song (otherwise it is a status message).
 */
data class OverlayContent(
    val title: String,
    val artist: String,
    val previous: String?,
    val current: String,
    val next: String?,
    val isLyrics: Boolean,
    /** Two lines before / after the current one; only the FULL mode shows them. */
    val previous2: String? = null,
    val next2: String? = null,
) {
    companion object {
        val IDLE = OverlayContent("Lyrics Overlay", "", null, "Play a song on Spotify", null, false)
    }
}

/**
 * Turns the existing Phase 1/2 state (TrackState + LyricsState) into [OverlayContent]. It never asks a provider
 * for anything and never invents lines or timestamps: every lyric line shown comes from the loaded LRC data.
 */
object OverlayContentBuilder {
    const val NOTE = "\u266A"

    fun build(track: TrackState?, state: LyricsState, nowMs: Long): OverlayContent {
        if (track == null) return OverlayContent.IDLE
        val title = track.title
        val artist = track.artist
        fun status(text: String) = OverlayContent(title, artist, null, text, null, false)

        // Lyrics that belong to another song (or no lyrics yet) are never shown for this one.
        val shown = if (state.trackIdOrNull == track.trackId) state else LyricsState.Loading(track.trackId)
        return when (shown) {
            LyricsState.Idle, is LyricsState.Loading -> status("Searching for lyrics\u2026")
            is LyricsState.NotFound -> status("Lyrics not found")
            is LyricsState.Failed -> status(shown.message)
            is LyricsState.Ready -> {
                val d = shown.data
                when {
                    d.hasSynced -> {
                        val position = track.positionAt(nowMs)
                            ?: return status("This player does not report the playback position, so lyrics cannot be synced.")
                        val lines = d.syncedLines
                        val index = LyricsSync.activeIndex(lines, position)
                        fun text(i: Int): String? = lines.getOrNull(i)?.text?.ifBlank { NOTE }
                        OverlayContent(
                            title = title,
                            artist = artist,
                            previous = if (index >= 1) text(index - 1) else null,
                            // Before the first line nothing is highlighted: show a note, and the first real line as "next".
                            current = if (index >= 0) text(index).orEmpty() else NOTE,
                            next = text(index + 1),
                            isLyrics = true,
                            previous2 = if (index >= 2) text(index - 2) else null,
                            next2 = text(index + 2),
                        )
                    }
                    d.plain != null -> status("These lyrics have no timestamps, so they cannot be shown in sync. Open the app to read them.")
                    d.instrumental -> status("Instrumental")
                    else -> status("No lyrics in this match")
                }
            }
        }
    }

    /** Minimum wait, so a rounding edge can never turn the wake-up loop into a busy loop. */
    const val MIN_WAKE_MS = 30L

    /**
     * Milliseconds until the highlighted line changes by itself (playback running, synced lyrics, a next line
     * exists), or null when nothing will change until the track/lyrics state changes (paused, no synced lyrics, last
     * line). This replaces polling: the overlay sleeps until the exact moment the next line starts.
     */
    fun nextWakeDelayMs(track: TrackState?, state: LyricsState, nowMs: Long): Long? {
        if (track == null || !track.isPlaying) return null
        if (state !is LyricsState.Ready || state.trackId != track.trackId) return null
        val lines = state.data.syncedLines
        if (lines.isEmpty()) return null
        val position = track.positionAt(nowMs) ?: return null
        val next = LyricsSync.activeIndex(lines, position) + 1
        if (next >= lines.size) return null
        val nextTime = lines[next].timeMs
        val duration = track.durationMs
        if (duration != null && nextTime > duration) return null // position is clamped at the end; it would never get there
        val gap = nextTime - position
        val speed = track.speed.toDouble().takeIf { it > 0.0 } ?: 1.0
        val wait = Math.ceil(gap / speed).toLong() + 1
        return wait.coerceAtLeast(MIN_WAKE_MS)
    }
}

/**
 * Connects the existing state flows to the window. No polling: it recomputes when the track or lyrics state changes
 * (play, pause, seek and song changes all arrive as a new TrackState from MediaTracker) and otherwise sleeps until
 * the next line starts. [sink] is called only when the content actually changed.
 */
class OverlayPresenter(
    private val tracks: Flow<TrackState?>,
    private val lyrics: Flow<LyricsState>,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val sink: (OverlayContent) -> Unit,
) {
    private var last: OverlayContent? = null

    suspend fun run() {
        combine(tracks.distinctUntilChanged(), lyrics) { t, l -> t to l }
            .collectLatest { (track, state) -> renderLoop(track, state) }
    }

    private suspend fun renderLoop(track: TrackState?, state: LyricsState) {
        while (true) {
            val now = clock()
            val content = OverlayContentBuilder.build(track, state, now)
            if (content != last) {
                last = content
                sink(content)
            }
            val wait = OverlayContentBuilder.nextWakeDelayMs(track, state, now) ?: return
            delayFn(wait)
        }
    }
}
