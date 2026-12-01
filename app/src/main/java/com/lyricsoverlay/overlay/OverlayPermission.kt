package com.lyricsoverlay.overlay

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

fun interface OverlayPermissionChecker {
    fun canDrawOverlays(): Boolean
}

enum class OverlayPermissionState { GRANTED, NOT_GRANTED }

object OverlayPermission {
    /** Any exception while asking the system counts as "not granted": the overlay is never shown on a guess. */
    fun state(checker: OverlayPermissionChecker): OverlayPermissionState =
        try {
            if (checker.canDrawOverlays()) OverlayPermissionState.GRANTED else OverlayPermissionState.NOT_GRANTED
        } catch (e: Exception) {
            OverlayPermissionState.NOT_GRANTED
        }

    fun isGranted(checker: OverlayPermissionChecker): Boolean = state(checker) == OverlayPermissionState.GRANTED

    fun system(context: Context): OverlayPermissionChecker {
        val app = context.applicationContext
        return OverlayPermissionChecker { Settings.canDrawOverlays(app) }
    }

    /** Opens the "Display over other apps" screen for this app. */
    fun settingsIntent(packageName: String): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Fallback if a device has no dedicated overlay screen. */
    fun appDetailsIntent(packageName: String): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/**
 * The only way the overlay is started. It checks the permission first and never starts the service without it.
 * [startService] must start OverlayService (a user-initiated start from a visible screen) and report success.
 */
class OverlayStartCoordinator(
    private val permission: OverlayPermissionChecker,
    private val startService: () -> Boolean,
) {
    enum class Result { STARTED, NEEDS_PERMISSION, START_FAILED }

    fun requestStart(): Result {
        if (!OverlayPermission.isGranted(permission)) return Result.NEEDS_PERMISSION
        return if (startService()) Result.STARTED else Result.START_FAILED
    }
}
