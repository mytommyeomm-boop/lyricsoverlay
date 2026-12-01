package com.lyricsoverlay.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Reads real MediaSessions (Spotify / YouTube / YouTube Music) through the
 * NotificationListener permission. All work happens on the main thread.
 * No audio capture, no API keys, no login.
 *
 * Sessions are tracked by MediaSession.Token. Song identity is decided by [TrackIdentity],
 * source selection by [SessionSelector], seek detection by [SeekDetector].
 */
object MediaTracker {
    private const val TAG = "MediaTracker"
    private const val MAX_LOG = 40
    private const val MAX_ART_PX = 512

    data class Status(
        val listenerConnected: Boolean = false,
        val track: TrackState? = null,
        /** Active sessions of apps we do not support (shown so the user knows why nothing is detected). */
        val otherSessions: List<String> = emptyList(),
        /** Supported apps that have a session but no usable song title (yet). */
        val pendingApps: List<String> = emptyList(),
        val log: List<String> = emptyList(),
    )

    private class Entry(val controller: MediaController, val callback: MediaController.Callback)

    /** Controller state read once per recompute (each getter is a binder call). */
    private class Snap(val controller: MediaController, val metadata: MediaMetadata?, val state: PlaybackState?)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _events = MutableSharedFlow<MediaEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<MediaEvent> = _events.asSharedFlow()

    private val handler = Handler(Looper.getMainLooper())
    private val entries = LinkedHashMap<MediaSession.Token, Entry>()
    /** Tokens in the order the system listed them (used as tie-break order). */
    private var orderedTokens: List<MediaSession.Token> = emptyList()
    private var currentToken: MediaSession.Token? = null
    private var trackCounter = 0L
    private var manager: MediaSessionManager? = null
    private var started = false
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> syncSessions(list.orEmpty()) }

    fun start(context: Context, listener: ComponentName) {
        releaseAll()
        val mgr = context.applicationContext.getSystemService(MediaSessionManager::class.java) ?: return
        try {
            mgr.addOnActiveSessionsChangedListener(sessionsListener, listener, handler)
            manager = mgr
            started = true
            _status.update { it.copy(listenerConnected = true) }
            log("Listener connected")
            syncSessions(mgr.getActiveSessions(listener))
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification access not granted", e)
            releaseAll()
            _status.update { it.copy(listenerConnected = false, track = null, otherSessions = emptyList(), pendingApps = emptyList()) }
            log("Notification access denied")
        }
    }

    /** Idempotent: safe to call from both onListenerDisconnected and onDestroy. */
    fun stop() {
        val wasStarted = started
        releaseAll()
        _status.update { it.copy(listenerConnected = false, track = null, otherSessions = emptyList(), pendingApps = emptyList()) }
        if (wasStarted) log("Listener disconnected")
    }

    /** Drops every reference to controllers, callbacks and bitmaps held by this object. */
    private fun releaseAll() {
        try {
            manager?.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (e: Exception) {
            Log.w(TAG, "removeOnActiveSessionsChangedListener failed", e)
        }
        entries.keys.toList().forEach { removeEntry(it) }
        orderedTokens = emptyList()
        currentToken = null
        manager = null
        started = false
    }

    private fun removeEntry(token: MediaSession.Token) {
        val e = entries.remove(token) ?: return
        try {
            e.controller.unregisterCallback(e.callback)
        } catch (ex: Exception) {
            Log.w(TAG, "unregisterCallback failed", ex)
        }
    }

    private fun syncSessions(list: List<MediaController>) {
        val live = list.associateBy { it.sessionToken }
        entries.keys.filter { it !in live }.forEach { removeEntry(it) }
        for ((token, controller) in live) {
            if (token in entries) continue
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) = recompute()
                override fun onPlaybackStateChanged(state: PlaybackState?) = recompute()
                override fun onSessionDestroyed() {
                    removeEntry(token)
                    recompute()
                }
            }
            controller.registerCallback(cb, handler)
            entries[token] = Entry(controller, cb)
        }
        orderedTokens = list.map { it.sessionToken }
        recompute()
    }

    // ---------- metadata fallbacks ----------

    private fun clean(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() }

    /** Title: TITLE, then DISPLAY_TITLE. Null means the session has no usable song title. */
    private fun readTitle(md: MediaMetadata?): String? {
        if (md == null) return null
        return clean(md.getString(MediaMetadata.METADATA_KEY_TITLE))
            ?: clean(md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))
    }

    /** Artist: ARTIST, ALBUM_ARTIST, DISPLAY_SUBTITLE (unless it just repeats the title), else "". */
    private fun readArtist(md: MediaMetadata, title: String): String =
        clean(md.getString(MediaMetadata.METADATA_KEY_ARTIST))
            ?: clean(md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))
            ?: clean(md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE))?.takeIf { it != title }
            ?: ""

    private fun appName(pkg: String): String = SupportedApps.names[pkg] ?: pkg

    // ---------- core ----------

    private fun recompute() {
        val now = SystemClock.elapsedRealtime()
        val snaps = orderedTokens.mapNotNull { entries[it]?.controller }.map { c ->
            val isSupported = c.packageName in SupportedApps.names
            Snap(c, if (isSupported) c.metadata else null, c.playbackState)
        }
        val supported = snaps.filter { it.controller.packageName in SupportedApps.names }
        val others = snaps.filter { it.controller.packageName !in SupportedApps.names }
            .map { s ->
                val pkg = s.controller.packageName
                if (s.state?.state == PlaybackState.STATE_PLAYING) "$pkg (playing)" else pkg
            }
            .distinct()

        val infos = supported.map {
            SessionInfo(it.controller.sessionToken, it.controller.packageName, readTitle(it.metadata) != null, it.state?.state)
        }
        val pendingApps = infos.filter { !it.hasUsableTitle }.map { appName(it.packageName) }.distinct()

        val previousToken = currentToken
        val picked = SessionSelector.select(infos, previousToken)
        currentToken = picked
        val chosen = if (picked == null) null else supported.firstOrNull { it.controller.sessionToken == picked }

        val old = _status.value
        val prev = old.track
        val next = chosen?.let { buildTrack(it, prev, now) }
        val tokenChanged = next != null && prev != null && picked != previousToken

        if (pendingApps.isNotEmpty() && pendingApps != old.pendingApps) {
            log("No song info yet from: ${pendingApps.joinToString()}")
        }

        when {
            next == null && prev != null -> {
                _events.tryEmit(MediaEvent.SessionLost)
                log(if (supported.isEmpty()) "No active supported session" else "No usable song info")
            }
            next != null && (prev == null || next.trackId != prev.trackId) -> {
                _events.tryEmit(MediaEvent.TrackChanged(next))
                val idTag = if (next.mediaId != null) "id" else "no id"
                log("Track: ${next.title} - ${next.artist.ifBlank { "(no artist)" }} [${next.appName}, ${next.stateLabel}, $idTag]")
            }
            next != null && prev != null -> {
                if (tokenChanged) log("Session changed (same song): ${next.appName}")
                if (infoChanged(prev, next)) {
                    _events.tryEmit(MediaEvent.MetadataUpdated(next))
                    log("Info updated: ${next.title} - ${next.artist.ifBlank { "(no artist)" }}")
                }
                if (prev.playbackState != next.playbackState) {
                    if (prev.isPlaying != next.isPlaying) {
                        _events.tryEmit(MediaEvent.PlayStateChanged(next.isPlaying))
                    }
                    log(next.stateLabel)
                }
                // Positions of two different sessions are not comparable.
                if (!tokenChanged) {
                    SeekDetector.detect(prev, next, now)?.let { pos ->
                        _events.tryEmit(MediaEvent.Seeked(pos))
                        log("Seek to ${pos / 1000}s")
                    }
                }
            }
        }
        _status.update { it.copy(track = next, otherSessions = others, pendingApps = pendingApps) }
    }

    private fun infoChanged(a: TrackState, b: TrackState): Boolean =
        a.title != b.title || a.artist != b.artist || a.album != b.album || a.durationMs != b.durationMs

    private fun buildTrack(s: Snap, prev: TrackState?, now: Long): TrackState? {
        val md = s.metadata ?: return null
        val title = readTitle(md) ?: return null
        val ps = s.state
        val position = ps?.position?.takeIf { it != PlaybackState.PLAYBACK_POSITION_UNKNOWN }

        val raw = TrackState(
            trackId = 0L,
            mediaId = clean(md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)),
            packageName = s.controller.packageName,
            appName = appName(s.controller.packageName),
            title = title,
            artist = readArtist(md, title),
            album = clean(md.getString(MediaMetadata.METADATA_KEY_ALBUM)),
            durationMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION).takeIf { it > 0 },
            isPlaying = ps?.state == PlaybackState.STATE_PLAYING,
            playbackState = ps?.state ?: PlaybackState.STATE_NONE,
            basePositionMs = position,
            baseElapsedRealtime = ps?.lastPositionUpdateTime?.takeIf { it > 0 } ?: now,
            speed = ps?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
            artwork = null,
        )

        val track = if (prev != null && TrackIdentity.isSameTrack(prev, raw)) {
            TrackIdentity.merge(prev, raw)
        } else {
            raw.copy(trackId = ++trackCounter)
        }
        // Artwork is read only while this song still has none, so repeated callbacks cost nothing.
        return if (track.artwork == null) track.copy(artwork = readArtwork(md)) else track
    }

    private fun readArtwork(md: MediaMetadata): Bitmap? {
        val src = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        return src?.let { downscale(it) }
    }

    private fun downscale(src: Bitmap): Bitmap {
        val longest = maxOf(src.width, src.height)
        if (longest <= MAX_ART_PX) return src
        val scale = MAX_ART_PX.toFloat() / longest
        return try {
            Bitmap.createScaledBitmap(
                src,
                (src.width * scale).toInt().coerceAtLeast(1),
                (src.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } catch (e: Exception) {
            Log.w(TAG, "artwork downscale failed, using original", e)
            src
        }
    }

    private fun log(msg: String) {
        val line = "${timeFmt.format(Date())}  $msg"
        _status.update { it.copy(log = (listOf(line) + it.log).take(MAX_LOG)) }
    }
}
