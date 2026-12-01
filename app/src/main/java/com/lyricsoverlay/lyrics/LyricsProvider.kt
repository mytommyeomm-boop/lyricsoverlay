package com.lyricsoverlay.lyrics

/**
 * A source of lyrics. Add another provider by implementing this and adding it to the list in
 * LyricsEngine; providers are tried in order. [queries] are alternative spellings of the same song
 * (best first). A provider must return NotFound only when it really looked and found nothing,
 * and Failure when it could not find out.
 */
interface LyricsProvider {
    val name: String
    suspend fun fetch(queries: List<TrackQuery>): ProviderOutcome
}
