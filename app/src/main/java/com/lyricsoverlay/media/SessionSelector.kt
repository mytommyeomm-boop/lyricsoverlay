package com.lyricsoverlay.media

import android.media.session.PlaybackState

/** What the selector needs to know about one supported session. [id] is the MediaSession.Token. */
data class SessionInfo<T : Any>(
    val id: T,
    val packageName: String,
    /** True when the session has a non-blank song title. */
    val hasUsableTitle: Boolean,
    val state: Int?,
)

/**
 * Picks which session to follow. Sessions are identified by [SessionInfo.id], not by app,
 * so one app with several sessions is handled, and the input order is the system's order.
 *
 * Only sessions with a usable title are candidates. Preference:
 * 1. the current session while it is playing (no flapping between apps),
 * 2. another usable session that is playing,
 * 3. (wait) if a session is playing but has no title yet: nothing, instead of a paused song,
 * 4. the current session while it is buffering, 5. any usable buffering session,
 * 6. the current session (paused), 7. any usable session.
 */
object SessionSelector {
    fun <T : Any> select(sessions: List<SessionInfo<T>>, currentId: T?): T? {
        val usable = sessions.filter { it.hasUsableTitle }
        val current = usable.firstOrNull { it.id == currentId }

        if (current != null && current.state == PlaybackState.STATE_PLAYING) return current.id
        usable.firstOrNull { it.state == PlaybackState.STATE_PLAYING }?.let { return it.id }

        val waitingForTitle = sessions.any { !it.hasUsableTitle && it.state == PlaybackState.STATE_PLAYING }
        if (waitingForTitle) return null

        if (current != null && current.state == PlaybackState.STATE_BUFFERING) return current.id
        usable.firstOrNull { it.state == PlaybackState.STATE_BUFFERING }?.let { return it.id }

        return current?.id ?: usable.firstOrNull()?.id
    }
}
