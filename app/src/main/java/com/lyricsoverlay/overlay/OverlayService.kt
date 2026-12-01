package com.lyricsoverlay.overlay

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.lyricsoverlay.MainActivity
import com.lyricsoverlay.R
import com.lyricsoverlay.lyrics.LyricsEngine
import com.lyricsoverlay.media.MediaTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Owns the floating window. Started only by an explicit user action (settings screen), never by boot or by the system:
 * it returns START_NOT_STICKY and there is no BOOT_COMPLETED receiver.
 *
 * It is a foreground service of type specialUse (see README: no other type fits). It reads the existing
 * MediaTracker.status and LyricsEngine.state flows; it makes no network request and creates no MediaSession listener.
 */
class OverlayService : Service(), OverlayController.Listener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    private var host: AndroidOverlayWindowHost? = null
    private var controller: OverlayController? = null
    private var appOps: AppOpsManager? = null
    private var appOpsListener: AppOpsManager.OnOpChangedListener? = null
    private var stopReason = OverlayStopReason.USER
    private var stopError: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Started with startForegroundService(): the foreground promotion must happen first, even if we stop right after.
        if (!promoteToForeground()) return START_NOT_STICKY

        when (intent?.action) {
            ACTION_START -> startOverlay()
            ACTION_TOGGLE_CLICK_THROUGH -> {
                if (controller == null) {
                    stopSelf()
                } else {
                    controller?.setClickThrough(!OverlayRuntime.settings.settings.value.clickThrough)
                    refreshNotification()
                }
            }
            else -> { // ACTION_STOP, or a null intent from the system: never keep running without a user action
                stopReason = OverlayStopReason.USER
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startOverlay() {
        val existing = controller
        if (existing != null) {
            // Already running: never create a second window.
            if (existing.show() == OverlayController.ShowResult.ALREADY_SHOWN) OverlayRuntime.markRunning()
            return
        }
        val h = AndroidOverlayWindowHost(this) { screenBounds() }
        val c = OverlayController(
            settings = OverlayRuntime.settings,
            permission = OverlayPermission.system(this),
            host = h,
            screen = { screenBounds() },
            listener = this,
        )
        host = h
        controller = c
        when (c.show()) {
            OverlayController.ShowResult.SHOWN, OverlayController.ShowResult.ALREADY_SHOWN -> {
                OverlayRuntime.markRunning()
                startCollectors(c)
                watchPermission()
            }
            OverlayController.ShowResult.PERMISSION_DENIED -> {
                stopReason = OverlayStopReason.PERMISSION
                stopSelf()
            }
            OverlayController.ShowResult.FAILED -> {
                stopReason = OverlayStopReason.ERROR
                stopError = "The floating window could not be created."
                stopSelf()
            }
        }
    }

    private fun startCollectors(c: OverlayController) {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        // The existing Phase 1/2 state: no new listener, no API request.
        val presenter = OverlayPresenter(
            tracks = MediaTracker.status.map { it.track },
            lyrics = LyricsEngine.state,
            sink = { c.showContent(it) },
        )
        s.launch { presenter.run() }
        s.launch {
            OverlayRuntime.settings.settings.collect {
                c.onSettingsChanged(it)
                refreshNotification()
            }
        }
    }

    // ---------- permission revocation ----------

    private fun watchPermission() {
        try {
            val ops = getSystemService(AppOpsManager::class.java) ?: return
            val l = AppOpsManager.OnOpChangedListener { _, _ -> mainHandler.post { controller?.checkPermission() } }
            ops.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, l)
            appOps = ops
            appOpsListener = l
        } catch (e: RuntimeException) {
            // Without the watcher the window calls still fail safely (see AndroidOverlayWindowHost).
        }
    }

    private fun unwatchPermission() {
        try {
            appOpsListener?.let { appOps?.stopWatchingMode(it) }
        } catch (e: RuntimeException) {
            // ignore
        }
        appOps = null
        appOpsListener = null
    }

    // ---------- OverlayController.Listener ----------

    override fun onClosedByUser() {
        stopReason = OverlayStopReason.USER
        stopSelf()
    }

    override fun onPermissionLost() {
        stopReason = OverlayStopReason.PERMISSION
        stopSelf()
    }

    override fun onFailure(message: String) {
        stopReason = OverlayStopReason.ERROR
        stopError = message
        stopSelf()
    }

    override fun onNotice(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
    }

    // ---------- lifecycle ----------

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        controller?.onScreenChanged()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The window holds a handful of views and no bitmaps; under pressure it only stops animating.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) host?.setAnimationsEnabled(false)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        host?.setAnimationsEnabled(false)
    }

    override fun onDestroy() {
        unwatchPermission()
        scope?.cancel()
        scope = null
        controller?.hide() // removes the window
        controller = null
        host?.detach()
        host = null
        mainHandler.removeCallbacksAndMessages(null)
        OverlayRuntime.markStopped(stopReason, stopError)
        super.onDestroy()
    }

    // ---------- foreground notification ----------

    private fun promoteToForeground(): Boolean =
        try {
            val n = buildNotification()
            if (Build.VERSION.SDK_INT >= 34) {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, n) // uses the type declared in the manifest
            }
            true
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException, SecurityException (missing permission / type), ...
            stopReason = OverlayStopReason.ERROR
            stopError = "Android refused to run the overlay as a foreground service: ${e.message}"
            stopSelf()
            false
        }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(CHANNEL_ID, "Floating lyrics", NotificationManager.IMPORTANCE_LOW)
        ch.description = "Shown while the floating lyrics window is on"
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    private fun refreshNotification() {
        try {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: RuntimeException) {
            // notifications may be blocked by the user; the service keeps running
        }
    }

    private fun buildNotification(): Notification {
        val clickThrough = OverlayRuntime.settings.settings.value.clickThrough
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun action(code: Int, act: String) = PendingIntent.getService(
            this, code, Intent(this, OverlayService::class.java).setAction(act),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle("Floating lyrics are on")
            .setContentText(if (clickThrough) "Click-through is on: the window ignores touches" else "Tap to open Lyrics Overlay")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, if (clickThrough) "Make interactive" else "Click-through", action(1, ACTION_TOGGLE_CLICK_THROUGH))
            .addAction(0, "Close", action(2, ACTION_STOP))
            .build()
    }

    @Suppress("DEPRECATION")
    private fun screenBounds(): ScreenBounds {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            ScreenBounds(b.width(), b.height())
        } else {
            val m = DisplayMetrics()
            wm.defaultDisplay.getRealMetrics(m)
            ScreenBounds(m.widthPixels, m.heightPixels)
        }
    }

    companion object {
        const val ACTION_START = "com.lyricsoverlay.overlay.START"
        const val ACTION_STOP = "com.lyricsoverlay.overlay.STOP"
        const val ACTION_TOGGLE_CLICK_THROUGH = "com.lyricsoverlay.overlay.TOGGLE_CLICK_THROUGH"
        private const val CHANNEL_ID = "overlay_running"
        private const val NOTIFICATION_ID = 4101
    }
}
