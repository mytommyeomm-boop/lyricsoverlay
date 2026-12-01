package com.lyricsoverlay.overlay

/**
 * Window lifecycle and user-interaction rules, with no Android types so it is unit-testable.
 * It never talks to a lyrics provider; it only receives [OverlayContent] from [OverlayPresenter].
 *
 * [systemMaxOpacity] is the system's maximum obscuring opacity for touch pass-through (see [OverlayOpacity]).
 */
class OverlayController(
    private val settings: OverlaySettingsRepository,
    private val permission: OverlayPermissionChecker,
    private val host: OverlayWindowHost,
    private val screen: () -> ScreenBounds,
    private val listener: Listener,
    private val systemMaxOpacity: () -> Float = { OverlayOpacity.DEFAULT_SYSTEM_MAX },
) : OverlayInteractions {

    interface Listener {
        /** The user pressed the window's close button. */
        fun onClosedByUser()
        /** The permission is gone: the window has been removed. */
        fun onPermissionLost()
        /** The window could not be created or updated: it has been removed. */
        fun onFailure(message: String)
        /** A short message for the user (shown as a toast by the service). */
        fun onNotice(message: String)
    }

    enum class ShowResult { SHOWN, ALREADY_SHOWN, PERMISSION_DENIED, FAILED }

    /** What the window looked like when click-through was switched on, so interactive mode comes back exactly. */
    private data class Snapshot(val minimized: Boolean, val controlsRevealed: Boolean)

    companion object {
        const val CLICK_THROUGH_NOTICE =
            "Click-through is on. Turn it off from the notification or in the Lyrics Overlay app."
        const val CLICK_THROUGH_UNAVAILABLE_NOTICE =
            "Click-through is not available: this device's touch protection only lets overlays be too faint to read."
    }

    private var content: OverlayContent = OverlayContent.IDLE
    private var minimized = false
    private var controlsRevealed = false
    private var preClickThrough: Snapshot? = null
    private var x = 0
    private var y = 0
    private var dragging = false
    private var applied: OverlaySettings? = null
    private var savedPos: IntPoint? = null

    init {
        host.interactions = this
    }

    val isShown: Boolean get() = host.isAttached
    val isMinimized: Boolean get() = minimized
    val controlsAreRevealed: Boolean get() = controlsRevealed
    val position: IntPoint get() = IntPoint(x, y)

    private fun granted() = OverlayPermission.isGranted(permission)
    private fun current() = settings.settings.value
    private fun clampNow(p: IntPoint) = OverlayGeometry.clamp(p, host.windowSize(), screen())
    private fun passThroughFeasible() =
        OverlayOpacity.passThroughPossible(systemMaxOpacity(), OverlayWindowParams.OVERLAY_WINDOWS_PER_APP)

    // ---------- lifecycle ----------

    /** Shows the window. Never creates a second one, and never tries without the permission. */
    fun show(): ShowResult {
        if (host.isAttached) return ShowResult.ALREADY_SHOWN
        if (!granted()) return ShowResult.PERMISSION_DENIED
        dropInfeasibleClickThrough()
        val s = current()
        minimized = false
        controlsRevealed = false
        preClickThrough = null
        val size = host.prepare(s, false, content)
        val bounds = screen()
        val anchorPos = s.anchor?.let { OverlayGeometry.presetPosition(it, size, bounds) }
        val start = anchorPos ?: s.position ?: OverlayGeometry.defaultPosition(size, bounds)
        val p = OverlayGeometry.clamp(start, size, bounds)
        return when (host.attach(p.x, p.y)) {
            AttachResult.OK -> {
                x = p.x
                y = p.y
                applied = s
                savedPos = s.position
                if (s.anchor != null) {
                    savedPos = p
                    settings.update { it.copy(anchor = null, posX = p.x, posY = p.y) }
                }
                ShowResult.SHOWN
            }
            AttachResult.NO_PERMISSION -> {
                host.detach()
                ShowResult.PERMISSION_DENIED
            }
            AttachResult.FAILED -> {
                host.detach()
                ShowResult.FAILED
            }
        }
    }

    /** Removes the window. Idempotent. */
    fun hide() {
        dragging = false
        host.detach()
        applied = null
        savedPos = null
        minimized = false
        controlsRevealed = false
        preClickThrough = null
    }

    /** Call when the permission may have changed. Returns false (and removes the window) if it is gone. */
    fun checkPermission(): Boolean {
        if (host.isAttached && !granted()) {
            hide()
            listener.onPermissionLost()
            return false
        }
        return true
    }

    private fun hostFailed() {
        if (!granted()) {
            hide()
            listener.onPermissionLost()
        } else {
            hide()
            listener.onFailure("The floating window could not be updated and was closed.")
        }
    }

    // ---------- content and settings ----------

    fun showContent(newContent: OverlayContent) {
        if (newContent == content) return
        content = newContent
        if (host.isAttached && !host.showContent(newContent)) hostFailed()
    }

    /** Click-through that the system's touch protection would make unreadable is switched off, never forced. */
    private fun dropInfeasibleClickThrough() {
        if (current().clickThrough && !passThroughFeasible()) {
            settings.update { it.copy(clickThrough = false) }
            listener.onNotice(CLICK_THROUGH_UNAVAILABLE_NOTICE)
        }
    }

    /** Applies changed settings. Cheap when nothing visible changed (also called after the controller's own saves). */
    fun onSettingsChanged(newSettings: OverlaySettings) {
        if (!host.isAttached) return
        dropInfeasibleClickThrough()
        val s = if (newSettings.clickThrough && !current().clickThrough) current() else newSettings
        val before = applied

        var revealAfter = false
        if (before != null) {
            if (s.mode != before.mode && controlsRevealed) {
                controlsRevealed = false
                host.setControlsVisible(false)
            }
            if (s.clickThrough != before.clickThrough) {
                if (s.clickThrough) {
                    // Entering click-through: remember how the window was, and hide the (untouchable) buttons.
                    preClickThrough = Snapshot(minimized, controlsRevealed)
                    if (controlsRevealed) {
                        controlsRevealed = false
                        host.setControlsVisible(false)
                    }
                } else {
                    // Back to interactive: restore exactly what was there before.
                    val snap = preClickThrough
                    preClickThrough = null
                    if (snap != null) {
                        minimized = snap.minimized
                        revealAfter = snap.controlsRevealed && !snap.minimized && s.mode != OverlayMode.FULL
                    }
                }
            }
        }

        if (s.withoutPosition() != before?.withoutPosition()) {
            applied = s
            if (!host.apply(s, minimized)) {
                hostFailed()
                return
            }
        }
        if (revealAfter) {
            controlsRevealed = true
            if (!host.setControlsVisible(true)) {
                hostFailed()
                return
            }
        }
        if (dragging) return

        val anchor = s.anchor
        if (anchor != null) {
            applyAnchor(anchor)
            return
        }
        val target = s.position
        if (target != null) {
            if (target != savedPos) {
                savedPos = target
                moveTo(clampNow(target))
            }
        } else if (savedPos != null) {
            // "Reset overlay position"
            savedPos = null
            moveTo(clampNow(OverlayGeometry.defaultPosition(host.windowSize(), screen())))
        }
    }

    /** A preset is a one-time move requested by the user: resolve it, save the coordinates, clear the request. */
    private fun applyAnchor(anchor: OverlayAnchor) {
        val p = clampNow(OverlayGeometry.presetPosition(anchor, host.windowSize(), screen()))
        savedPos = p
        moveTo(p)
        if (host.isAttached) settings.update { it.copy(anchor = null, posX = p.x, posY = p.y) }
    }

    /** Rotation / screen size change: width depends on the screen, and the window must stay on screen. */
    fun onScreenChanged() {
        if (!host.isAttached) return
        if (!host.apply(current(), minimized)) {
            hostFailed()
            return
        }
        moveTo(clampNow(IntPoint(x, y)))
    }

    private fun moveTo(p: IntPoint) {
        if (p.x == x && p.y == y) return
        x = p.x
        y = p.y
        if (!host.moveTo(x, y)) hostFailed()
    }

    /**
     * Used by the notification action and the window button. Returns false if click-through was requested but
     * refused because the system's opacity limit would make the lyrics unreadable.
     */
    fun setClickThrough(enabled: Boolean): Boolean {
        if (current().clickThrough == enabled) return true
        if (enabled && !passThroughFeasible()) {
            listener.onNotice(CLICK_THROUGH_UNAVAILABLE_NOTICE)
            return false
        }
        settings.update { it.copy(clickThrough = enabled) }
        onSettingsChanged(current())
        return true
    }

    // ---------- OverlayInteractions ----------

    override fun onDragStart(): Boolean {
        val s = current()
        if (!host.isAttached || s.locked || s.clickThrough) return false
        dragging = true
        return true
    }

    override fun onDragTo(x: Int, y: Int) {
        if (!dragging) return
        moveTo(clampNow(IntPoint(x, y)))
    }

    override fun onDragEnd() {
        if (!dragging) return
        dragging = false
        val p = IntPoint(x, y)
        savedPos = p // set first, so the settings change below does not move the window again
        settings.update { it.copy(posX = p.x, posY = p.y, anchor = null) }
    }

    override fun onMinimizeClicked() {
        if (!host.isAttached || minimized) return
        if (controlsRevealed) {
            controlsRevealed = false
            host.setControlsVisible(false)
        }
        minimized = true
        if (!host.apply(current(), true)) hostFailed()
    }

    override fun onExpandClicked() {
        if (!host.isAttached || !minimized) return
        minimized = false
        if (!host.apply(current(), false)) hostFailed()
    }

    override fun onLockClicked() {
        settings.update { it.copy(locked = !it.locked) }
        onSettingsChanged(current())
    }

    override fun onClickThroughClicked() {
        val enable = !current().clickThrough
        if (setClickThrough(enable) && enable) listener.onNotice(CLICK_THROUGH_NOTICE)
    }

    override fun onCloseClicked() {
        hide()
        listener.onClosedByUser()
    }

    override fun onWindowSizeChanged() {
        if (!host.isAttached || dragging) return
        moveTo(clampNow(IntPoint(x, y)))
    }

    override fun onTapped() {
        val s = current()
        if (!host.isAttached || s.clickThrough || s.mode == OverlayMode.FULL || minimized) return
        controlsRevealed = !controlsRevealed
        if (!host.setControlsVisible(controlsRevealed)) hostFailed()
    }

    override fun onControlsTimeout() {
        if (!host.isAttached || !controlsRevealed) return
        controlsRevealed = false
        if (!host.setControlsVisible(false)) hostFailed()
    }
}
