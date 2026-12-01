package com.lyricsoverlay.overlay

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.core.content.ContextCompat

enum class OverlayStopReason { USER, PERMISSION, ERROR }

/** What the settings screen shows about the overlay. */
data class OverlayStatus(
    val running: Boolean = false,
    /** Why the overlay last stopped on its own or by the user; null before the first stop. */
    val lastStopReason: OverlayStopReason? = null,
    val error: String? = null,
)

/** Process-wide holder of the settings and of the overlay's running state. */
object OverlayRuntime {
    @Volatile private var repo: OverlaySettingsRepository? = null

    val settings: OverlaySettingsRepository
        get() = checkNotNull(repo) { "OverlayRuntime.init() was not called" }

    private val _status = MutableStateFlow(OverlayStatus())
    val status: StateFlow<OverlayStatus> = _status.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (repo != null) return
        val prefs = context.applicationContext.getSharedPreferences("overlay_settings", Context.MODE_PRIVATE)
        repo = OverlaySettingsRepository(SharedPrefsBackend(prefs))
    }

    internal fun markRunning() {
        _status.value = OverlayStatus(running = true)
    }

    internal fun markStopped(reason: OverlayStopReason, error: String? = null) {
        _status.value = OverlayStatus(running = false, lastStopReason = reason, error = error)
    }
}

/** Android-side entry points used by the settings screen and the notification. */
object OverlayLauncher {
    /**
     * Starts the overlay service. Only call this from a user action on a visible screen: the foreground-service
     * start restrictions (Android 12+) allow it there, and the user explicitly asked for it.
     */
    fun start(context: Context): OverlayStartCoordinator.Result {
        val app = context.applicationContext
        val result = OverlayStartCoordinator(OverlayPermission.system(app)) {
            try {
                ContextCompat.startForegroundService(app, Intent(app, OverlayService::class.java).setAction(OverlayService.ACTION_START))
                true
            } catch (e: IllegalStateException) { // ForegroundServiceStartNotAllowedException is a subclass (API 31+)
                OverlayRuntime.markStopped(OverlayStopReason.ERROR, "Android did not allow the overlay service to start: ${e.message}")
                false
            } catch (e: SecurityException) {
                OverlayRuntime.markStopped(OverlayStopReason.ERROR, "The overlay service could not start: ${e.message}")
                false
            }
        }.requestStart()
        return result
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        app.stopService(Intent(app, OverlayService::class.java))
    }
}
