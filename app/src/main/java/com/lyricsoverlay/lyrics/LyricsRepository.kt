package com.lyricsoverlay.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface LoadResult {
    data class Found(val data: LyricsData, val fromCache: Boolean) : LoadResult
    data class NotFound(val fromCache: Boolean) : LoadResult
    data class Failure(val kind: FailureKind, val message: String, val retryAfterMs: Long? = null) : LoadResult
}

/**
 * Cache first, then providers in order. A result is cached only when it is certain:
 * found, or every provider answered "not found". If any provider failed and none found lyrics,
 * the result is a Failure and nothing is cached, so the next attempt asks the network again.
 */
class LyricsRepository(
    private val providers: List<LyricsProvider>,
    private val cache: LyricsCache,
) {
    suspend fun load(queries: List<TrackQuery>, force: Boolean): LoadResult {
        val primary = queries.firstOrNull()
            ?: return LoadResult.Failure(
                FailureKind.NO_ARTIST,
                "The player did not report an artist, so lyrics can't be matched reliably.",
            )

        if (!force) {
            when (val hit = withContext(Dispatchers.IO) { cache.get(primary) }) {
                is CacheEntry.Found -> return LoadResult.Found(hit.data, fromCache = true)
                CacheEntry.NotFound -> return LoadResult.NotFound(fromCache = true)
                null -> Unit
            }
        }

        var failure: ProviderOutcome.Failure? = null
        for (provider in providers) {
            when (val outcome = provider.fetch(queries)) {
                is ProviderOutcome.Found -> {
                    withContext(Dispatchers.IO) { cache.putFound(primary, outcome.data) }
                    return LoadResult.Found(outcome.data, fromCache = false)
                }
                ProviderOutcome.NotFound -> Unit
                is ProviderOutcome.Failure -> if (failure == null) failure = outcome
            }
        }
        failure?.let { return LoadResult.Failure(it.kind, it.message, it.retryAfterMs) }

        withContext(Dispatchers.IO) { cache.putNotFound(primary) }
        return LoadResult.NotFound(fromCache = false)
    }
}
