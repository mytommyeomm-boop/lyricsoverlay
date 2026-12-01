package com.lyricsoverlay.lyrics

import com.lyricsoverlay.media.TrackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Follows the current track and keeps [state] in sync with it. Runs independently of the UI.
 *
 * - A new song cancels the previous lookup (collectLatest) and every state carries its trackId,
 *   so lyrics of an earlier song can never be shown for the current one.
 * - Late metadata (artist, album, duration) restarts the lookup after a short settle delay,
 *   but a finished result for the same song and the same title/artist is kept.
 * - Failures are not cached. Retries: [retry] (manual), when the network returns (after a NETWORK
 *   failure), and automatically after a server-provided Retry-After of at most [maxAutoRetryWaitMs],
 *   at most [maxAutoRetries] times per lookup.
 */
class LyricsController(
    scope: CoroutineScope,
    private val repository: LyricsRepository,
    tracks: Flow<TrackState?>,
    online: Flow<Boolean>,
    private val settleMs: Long = 600L,
    private val maxAutoRetries: Int = 2,
    // 120 s Retry-After plus up to 30% jitter added by the provider
    private val maxAutoRetryWaitMs: Long = 156_000L,
) {
    private data class Key(
        val trackId: Long,
        val pkg: String,
        val title: String,
        val artist: String,
        val album: String?,
        val durationMs: Long?,
    )

    private val _state = MutableStateFlow<LyricsState>(LyricsState.Idle)
    val state: StateFlow<LyricsState> = _state.asStateFlow()

    private val refresh = MutableStateFlow(0)
    private var handledRefresh = 0
    private var loaded: Pair<Long, String>? = null

    init {
        scope.launch {
            tracks
                .map { t -> t?.let { Key(it.trackId, it.packageName, it.title, it.artist, it.album, it.durationMs) } }
                .distinctUntilChanged()
                .combine(refresh) { key, nonce -> key to nonce }
                .collectLatest { (key, nonce) -> handle(key, nonce) }
        }
        scope.launch {
            online.distinctUntilChanged().collect { isOnline ->
                val s = _state.value
                if (isOnline && s is LyricsState.Failed && s.kind == FailureKind.NETWORK) retry()
            }
        }
    }

    /** Manual retry: skips the cache and asks the providers again. */
    fun retry() {
        refresh.update { it + 1 }
    }

    private suspend fun handle(key: Key?, nonce: Int) {
        val force = nonce != handledRefresh
        handledRefresh = nonce

        if (key == null) {
            loaded = null
            _state.value = LyricsState.Idle
            return
        }

        val queries = QueryBuilder.build(key.pkg, key.title, key.artist, key.album, key.durationMs)
        val cacheKey = queries.firstOrNull()?.let { TextMatch.fold(it.title) + "|" + TextMatch.fold(it.artist) } ?: ""
        val current = _state.value
        val finished = current is LyricsState.Ready || current is LyricsState.NotFound
        if (!force && finished && loaded == (key.trackId to cacheKey)) return

        _state.value = LyricsState.Loading(key.trackId)
        if (!force && settleMs > 0) delay(settleMs)

        var autoRetries = 0
        var skipCache = force
        while (true) {
            val result = repository.load(queries, skipCache)
            currentCoroutineContext().ensureActive() // a newer song or retry cancelled us: publish nothing

            when (result) {
                is LoadResult.Found -> {
                    loaded = key.trackId to cacheKey
                    _state.value = LyricsState.Ready(key.trackId, result.data, result.fromCache)
                    return
                }
                is LoadResult.NotFound -> {
                    loaded = key.trackId to cacheKey
                    _state.value = LyricsState.NotFound(key.trackId)
                    return
                }
                is LoadResult.Failure -> {
                    loaded = null
                    _state.value = LyricsState.Failed(key.trackId, result.kind, result.message)
                    val wait = result.retryAfterMs
                    if (wait == null || wait > maxAutoRetryWaitMs || autoRetries >= maxAutoRetries) return
                    autoRetries++
                    delay(wait + 250)
                    _state.value = LyricsState.Loading(key.trackId)
                    skipCache = false
                }
            }
        }
    }
}
