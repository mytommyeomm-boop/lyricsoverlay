package com.lyricsoverlay.overlay

/**
 * Window lifecycle and user-interaction rules, with no Android types so it is unit-testable.
 * It never talks to a lyrics provider; it only receives [OverlayContent] from [OverlayPresenter].
 */
class OverlayController(
    private val settings: OverlaySettingsRepository,
    private val permission: OverlayPermissionChecker,
    private val host: OverlayWindowHost,
    private val screen: () -> ScreenBounds,
    private val listener: Listener,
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

    companion object {
        const val CLICK_THROUGH_NOTICE =
            "Click-through is on. Turn it off from the notification or in the Lyrics Overlay app."
    }

    private var content: OverlayContent = OverlayContent.IDLE
    private var minimized = false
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
    val position: IntPoint get() = IntPoint(x, y)

    private fun granted() = OverlayPermission.isGranted(permission)
    private fun current() = settings.settings.value
    private fun clampNow(p: IntPoint) = OverlayGeometry.clamp(p, host.windowSize(), screen())

    // ---------- lifecycle ----------

    /** Shows the window. Never creates a second one, and never tries without the permission. */
    fun show(): ShowResult {
        if (host.isAttached) return ShowResult.ALREADY_SHOWN
        if (!granted()) return ShowResult.PERMISSION_DENIED
        val s = current()
        minimized = false
        val size = host.prepare(s, false, content)
        val bounds = screen()
        val start = s.position ?: OverlayGeometry.defaultPosition(size, bounds)
        val p = OverlayGeometry.clamp(start, size, bounds)
        return when (host.attach(p.x, p.y)) {
            AttachResult.OK -> {
                x = p.x
                y = p.y
                applied = s
                savedPos = s.position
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

    /** Applies changed settings. Cheap when nothing visible changed (also called after the controller's own saves). */
    fun onSettingsChanged(s: OverlaySettings) {
        if (!host.isAttached) return
        if (s.withoutPosition() != applied?.withoutPosition()) {
            applied = s
            if (!host.apply(s, minimized)) {
                hostFailed()
                return
            }
        }
        if (dragging) return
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

    /** Used by the notification action; same effect as the button in the window. */
    fun setClickThrough(enabled: Boolean) {
        if (current().clickThrough == enabled) return
        settings.update { it.copy(clickThrough = enabled) }
        onSettingsChanged(current())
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
        settings.update { it.copy(posX = p.x, posY = p.y) }
    }

    override fun onMinimizeClicked() {
        if (!host.isAttached || minimized) return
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
        setClickThrough(enable)
        if (enable) listener.onNotice(CLICK_THROUGH_NOTICE)
    }

    override fun onCloseClicked() {
        hide()
        listener.onClosedByUser()
    }

    override fun onWindowSizeChanged() {
        if (!host.isAttached || dragging) return
        moveTo(clampNow(IntPoint(x, y)))
    }
}
