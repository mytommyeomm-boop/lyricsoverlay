package com.lyricsoverlay.lyrics

import android.content.Context
import com.lyricsoverlay.BuildConfig
import com.lyricsoverlay.media.MediaTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import java.io.File

/**
 * Process-wide entry point, started from LyricsApp. It only reads MediaTracker.status; the Phase 1
 * detection does not depend on it and keeps running if lyrics fail.
 *
 * Providers are tried in list order; to add one, implement [LyricsProvider] and add it here.
 * No API key is needed for LRCLIB. If a future provider needs one, read it from local.properties /
 * BuildConfig or a CI secret, never from source code.
 */
object LyricsEngine {
    @Volatile private var controller: LyricsController? = null

    val state: StateFlow<LyricsState>
        get() = checkNotNull(controller) { "LyricsEngine.init() was not called" }.state

    @Synchronized
    fun init(context: Context) {
        if (controller != null) return
        val app = context.applicationContext
        val repository = LyricsRepository(
            providers = listOf<LyricsProvider>(
                LrclibProvider(
                    http = UrlConnectionHttpClient(),
                    // "LyricsOverlay/<version> (<project homepage>)"; the homepage comes from the build
                    // (-PprojectUrl=... or GITHUB_REPOSITORY in CI), see README.
                    userAgent = UserAgent.build("LyricsOverlay", BuildConfig.VERSION_NAME, BuildConfig.PROJECT_URL),
                )
            ),
            cache = FileLyricsCache(File(app.cacheDir, "lyrics")),
        )
        val monitor = NetworkMonitor(app).also { it.start() }
        controller = LyricsController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            repository = repository,
            tracks = MediaTracker.status.map { it.track },
            online = monitor.online,
        )
    }

    fun retry() {
        controller?.retry()
    }
}
