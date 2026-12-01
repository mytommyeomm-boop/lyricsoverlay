package com.lyricsoverlay.lyrics

data class LyricsLine(val timeMs: Long, val text: String)

/** What we ask providers for. Title/artist are already cleaned; duration is in whole seconds. */
data class TrackQuery(
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationSec: Int? = null,
    /** Version markers of the ORIGINAL title (live, acoustic, remix, edit...). Cleaned variants share them. */
    val tags: Set<String> = emptySet(),
)

/** Lyrics as returned by a provider, plus where they came from. Nothing here is ever generated locally. */
data class LyricsData(
    val provider: String,
    val matchedTitle: String,
    val matchedArtist: String,
    val matchedDurationSec: Double?,
    val instrumental: Boolean,
    /** Raw LRC text, kept for the cache. Null when the provider had no usable timestamps. */
    val syncedRaw: String?,
    val syncedLines: List<LyricsLine>,
    val plain: String?,
) {
    val hasSynced: Boolean get() = syncedLines.isNotEmpty()

    companion object {
        /** Parses timestamps; if the LRC text has no usable line, synced lyrics are treated as absent. */
        fun create(
            provider: String,
            matchedTitle: String,
            matchedArtist: String,
            durationSec: Double?,
            instrumental: Boolean,
            syncedRaw: String?,
            plain: String?,
        ): LyricsData {
            val lines = syncedRaw?.let { LrcParser.parse(it) }?.takeIf { LrcParser.isUsable(it) } ?: emptyList()
            return LyricsData(
                provider = provider,
                matchedTitle = matchedTitle,
                matchedArtist = matchedArtist,
                matchedDurationSec = durationSec,
                instrumental = instrumental,
                syncedRaw = if (lines.isEmpty()) null else syncedRaw,
                syncedLines = lines,
                plain = plain?.takeIf { it.isNotBlank() },
            )
        }
    }
}

enum class FailureKind { NETWORK, RATE_LIMITED, SERVER, BAD_RESPONSE, NO_ARTIST }

sealed interface ProviderOutcome {
    data class Found(val data: LyricsData) : ProviderOutcome
    data object NotFound : ProviderOutcome
    data class Failure(
        val kind: FailureKind,
        val message: String,
        val retryAfterMs: Long? = null,
    ) : ProviderOutcome
}

/** What the UI shows. Every state except Idle carries the trackId it belongs to, so stale lyrics can be rejected. */
sealed interface LyricsState {
    data object Idle : LyricsState
    data class Loading(val trackId: Long) : LyricsState
    data class Ready(val trackId: Long, val data: LyricsData, val fromCache: Boolean) : LyricsState
    data class NotFound(val trackId: Long) : LyricsState
    data class Failed(val trackId: Long, val kind: FailureKind, val message: String) : LyricsState
}

val LyricsState.trackIdOrNull: Long?
    get() = when (this) {
        LyricsState.Idle -> null
        is LyricsState.Loading -> trackId
        is LyricsState.Ready -> trackId
        is LyricsState.NotFound -> trackId
        is LyricsState.Failed -> trackId
    }
