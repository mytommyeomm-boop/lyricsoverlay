package com.lyricsoverlay.media

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService

/**
 * Exists so Android grants us MediaSessionManager.getActiveSessions().
 * The system binds/unbinds it; we attach MediaTracker on connect and ask the
 * system to rebind if it gets disconnected (Reconnect).
 */
class MediaListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        MediaTracker.start(applicationContext, ComponentName(this, MediaListenerService::class.java))
    }

    override fun onListenerDisconnected() {
        MediaTracker.stop()
        NotificationListenerService.requestRebind(ComponentName(this, MediaListenerService::class.java))
    }

    override fun onDestroy() {
        MediaTracker.stop()
        super.onDestroy()
    }

    companion object {
        fun requestReconnect(context: Context) {
            NotificationListenerService.requestRebind(ComponentName(context, MediaListenerService::class.java))
        }
    }
}
