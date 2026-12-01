package com.lyricsoverlay.overlay

import android.view.WindowManager

enum class AttachResult { OK, NO_PERMISSION, FAILED }

/** What the window tells the controller about the user's touches. Implemented by [OverlayController]. */
interface OverlayInteractions {
    /** Returns whether a drag may start (false when locked or click-through). */
    fun onDragStart(): Boolean
    fun onDragTo(x: Int, y: Int)
    fun onDragEnd()
    fun onMinimizeClicked()
    fun onExpandClicked()
    fun onLockClicked()
    fun onClickThroughClicked()
    fun onCloseClicked()
    fun onWindowSizeChanged()
}

/**
 * The real WindowManager window lives behind this interface ([AndroidOverlayWindowHost]); the controller's logic
 * is unit-tested against a fake. A fake can prove the logic, NOT that Android shows a window.
 */
interface OverlayWindowHost {
    var interactions: OverlayInteractions?
    val isAttached: Boolean

    /** Builds the view and returns the size the window will have, without showing it. */
    fun prepare(settings: OverlaySettings, minimized: Boolean, content: OverlayContent): WindowSize
    fun attach(x: Int, y: Int): AttachResult
    /** Idempotent. Removes the window (if shown) and drops every view reference. */
    fun detach()
    fun apply(settings: OverlaySettings, minimized: Boolean): Boolean
    fun showContent(content: OverlayContent): Boolean
    fun moveTo(x: Int, y: Int): Boolean
    fun windowSize(): WindowSize
}

/** Window type, flags and alpha, kept in one testable place. */
object OverlayWindowParams {
    /** The only non-deprecated overlay window type (API 26+). Needs the "Display over other apps" permission. */
    const val WINDOW_TYPE = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    /**
     * Since Android 12, touches that pass through a TYPE_APPLICATION_OVERLAY window with FLAG_NOT_TOUCHABLE are only
     * delivered to the app below if the window's alpha is at most this value (InputManager's maximum obscuring
     * opacity, currently 0.8). So click-through mode caps the window alpha here; otherwise the system would drop the
     * touches and the game underneath would not react.
     */
    const val MAX_TOUCH_THROUGH_ALPHA = 0.8f

    fun flags(clickThrough: Boolean): Int {
        var f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or // never steals the keyboard or back button
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or // touches outside the window go to the app below
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (clickThrough) f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return f
    }

    fun windowAlpha(clickThrough: Boolean): Float = if (clickThrough) MAX_TOUCH_THROUGH_ALPHA else 1f
}
