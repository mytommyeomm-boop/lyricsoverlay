package com.lyricsoverlay.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 3.1 rules, tested against a fake window: click-through safety and restoration, tap-to-reveal controls in the
 * small modes, position presets, safe margins and "never moves by itself". They do NOT prove that touches reach a game.
 */
class OverlayGameplayControllerTest {

    private fun rig(
        mode: OverlayMode = OverlayMode.MINIMAL,
        systemMax: Float = 0.8f,
        screen: ScreenBounds = ScreenBounds(1080, 2400),
        prefs: FakePrefs = FakePrefs(),
        configure: (OverlaySettingsRepository) -> Unit = {},
    ): LimitRig {
        val repo = OverlaySettingsRepository(prefs)
        repo.update { it.copy(mode = mode) }
        configure(repo)
        return LimitRig(repo, systemMax, screen)
    }

    private class LimitRig(val repo: OverlaySettingsRepository, var systemMax: Float, var screen: ScreenBounds) {
        val host = FakeHost()
        val listener = RecordingListener()
        val controller = OverlayController(repo, { true }, host, { screen }, listener, { systemMax })
    }

    // ---------- click-through ON / OFF ----------

    @Test fun clickThroughOnIsAppliedToTheWindowAndSaved() {
        val r = rig()
        r.controller.show()
        assertTrue(r.controller.setClickThrough(true))
        assertTrue(r.repo.settings.value.clickThrough)
        assertTrue(r.host.applied.last().first.clickThrough)
    }

    @Test fun clickThroughOffIsAppliedToTheWindowAndSaved() {
        val r = rig()
        r.controller.show()
        r.controller.setClickThrough(true)
        assertTrue(r.controller.setClickThrough(false))
        assertFalse(r.repo.settings.value.clickThrough)
        assertFalse(r.host.applied.last().first.clickThrough)
    }

    @Test fun clickThroughCanBeToggledManyTimes() {
        val r = rig()
        r.controller.show()
        repeat(5) {
            r.controller.setClickThrough(true)
            r.controller.setClickThrough(false)
        }
        assertFalse(r.repo.settings.value.clickThrough)
        assertEquals(10, r.host.applied.size)
        assertTrue(r.controller.onDragStart()) // fully interactive again
    }

    @Test fun nothingCanBeDraggedOrTappedWhileClickThroughIsOn() {
        val r = rig()
        r.controller.show()
        r.controller.setClickThrough(true)
        assertFalse(r.controller.onDragStart())
        r.controller.onTapped()
        assertTrue(r.host.controlsCalls.isEmpty())
    }

    @Test fun clickThroughIsRefusedWhenTheSystemLimitWouldMakeLyricsUnreadable() {
        val r = rig(systemMax = 0.3f)
        r.controller.show()
        assertFalse(r.controller.setClickThrough(true))
        assertFalse(r.repo.settings.value.clickThrough)
        assertEquals(listOf(OverlayController.CLICK_THROUGH_UNAVAILABLE_NOTICE), r.listener.notices)
        assertTrue(r.host.applied.isEmpty())
    }

    @Test fun theWindowButtonAlsoRefusesAndGivesNoMisleadingHint() {
        val r = rig(systemMax = 0.3f)
        r.controller.show()
        r.controller.onClickThroughClicked()
        assertEquals(listOf(OverlayController.CLICK_THROUGH_UNAVAILABLE_NOTICE), r.listener.notices)
        assertFalse(r.repo.settings.value.clickThrough)
    }

    @Test fun aSettingsScreenToggleThatIsNotPossibleIsRevertedNotForced() {
        val r = rig(systemMax = 0.3f)
        r.controller.show()
        r.repo.update { it.copy(clickThrough = true) }
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertFalse(r.repo.settings.value.clickThrough)
        assertTrue(r.host.applied.none { it.first.clickThrough })
        assertEquals(1, r.listener.notices.size)
    }

    @Test fun aStoredClickThroughThatIsNoLongerPossibleIsDroppedBeforeTheWindowAppears() {
        val prefs = FakePrefs()
        OverlaySettingsRepository(prefs).update { it.copy(clickThrough = true) }
        val r = rig(systemMax = 0.2f, prefs = prefs)
        r.controller.show()
        assertFalse(r.repo.settings.value.clickThrough)
        assertEquals(listOf(OverlayController.CLICK_THROUGH_UNAVAILABLE_NOTICE), r.listener.notices)
    }

    @Test fun aStoredClickThroughThatIsPossibleIsKept() {
        val prefs = FakePrefs()
        OverlaySettingsRepository(prefs).update { it.copy(clickThrough = true) }
        val r = rig(prefs = prefs)
        r.controller.show()
        assertTrue(r.repo.settings.value.clickThrough)
        assertTrue(r.listener.notices.isEmpty())
    }

    @Test fun oldAndroidWithoutProtectionAllowsClickThrough() {
        val r = rig(systemMax = 1f)
        r.controller.show()
        assertTrue(r.controller.setClickThrough(true))
    }

    @Test fun aLimitThatChangesLaterIsRespectedTheNextTimeItIsTurnedOn() {
        val r = rig()
        r.controller.show()
        assertTrue(r.controller.setClickThrough(true))
        r.controller.setClickThrough(false)
        r.systemMax = 0.2f
        assertFalse(r.controller.setClickThrough(true))
    }

    // ---------- interactive mode restoration ----------

    @Test fun returningToInteractiveModeRestoresAMinimizedWindow() {
        val r = rig(mode = OverlayMode.FULL)
        r.controller.show()
        r.controller.onMinimizeClicked()
        r.controller.setClickThrough(true)
        r.controller.setClickThrough(false)
        assertTrue(r.controller.isMinimized)
        assertTrue(r.host.applied.last().second)
    }

    @Test fun returningToInteractiveModeRestoresAnExpandedWindow() {
        val r = rig(mode = OverlayMode.FULL)
        r.controller.show()
        r.controller.setClickThrough(true)
        r.controller.setClickThrough(false)
        assertFalse(r.controller.isMinimized)
        assertFalse(r.host.applied.last().second)
    }

    @Test fun returningToInteractiveModeRestoresRevealedControls() {
        val r = rig(mode = OverlayMode.COMPACT)
        r.controller.show()
        r.controller.onTapped()
        assertTrue(r.controller.controlsAreRevealed)
        r.controller.setClickThrough(true)
        assertFalse(r.controller.controlsAreRevealed)
        assertEquals(false, r.host.controlsCalls.last()) // buttons are hidden while they cannot be touched
        r.controller.setClickThrough(false)
        assertTrue(r.controller.controlsAreRevealed)
        assertEquals(true, r.host.controlsCalls.last())
    }

    @Test fun controlsThatWereHiddenStayHiddenAfterwards() {
        val r = rig(mode = OverlayMode.MINIMAL)
        r.controller.show()
        r.controller.setClickThrough(true)
        r.controller.setClickThrough(false)
        assertFalse(r.controller.controlsAreRevealed)
        assertTrue(r.host.controlsCalls.isEmpty())
    }

    @Test fun theDisplayModeIsUntouchedByClickThrough() {
        for (mode in OverlayMode.entries) {
            val r = rig(mode = mode)
            r.controller.show()
            r.controller.setClickThrough(true)
            assertEquals(mode, r.repo.settings.value.mode)
            r.controller.setClickThrough(false)
            assertEquals(mode, r.repo.settings.value.mode)
        }
    }

    @Test fun theNotificationStyleDisableWorksWithoutTheWindowButton() {
        val r = rig()
        r.controller.show()
        r.controller.setClickThrough(true)
        r.controller.setClickThrough(false) // what the notification action calls
        assertTrue(r.controller.onDragStart())
    }

    @Test fun clickThroughSurvivesHideAndShowButNeverTrapsTheUser() {
        val prefs = FakePrefs()
        val a = rig(prefs = prefs)
        a.controller.show()
        a.controller.setClickThrough(true)
        a.controller.hide()
        val b = rig(prefs = prefs)
        b.controller.show()
        assertTrue(b.repo.settings.value.clickThrough)
        assertTrue(b.controller.setClickThrough(false)) // the way out is always available
        assertFalse(b.repo.settings.value.clickThrough)
    }

    // ---------- tap to reveal controls (Minimal / Compact) ----------

    @Test fun tappingMinimalRevealsAndHidesTheControls() {
        val r = rig(mode = OverlayMode.MINIMAL)
        r.controller.show()
        r.controller.onTapped()
        assertTrue(r.controller.controlsAreRevealed)
        r.controller.onTapped()
        assertFalse(r.controller.controlsAreRevealed)
        assertEquals(listOf(true, false), r.host.controlsCalls)
    }

    @Test fun tappingCompactRevealsTheControls() {
        val r = rig(mode = OverlayMode.COMPACT)
        r.controller.show()
        r.controller.onTapped()
        assertTrue(r.controller.controlsAreRevealed)
    }

    @Test fun fullModeAlwaysShowsItsControlsSoTapsDoNothing() {
        val r = rig(mode = OverlayMode.FULL)
        r.controller.show()
        r.controller.onTapped()
        assertFalse(r.controller.controlsAreRevealed)
        assertTrue(r.host.controlsCalls.isEmpty())
    }

    @Test fun theAutoHideTimerHidesRevealedControls() {
        val r = rig()
        r.controller.show()
        r.controller.onTapped()
        r.controller.onControlsTimeout()
        assertFalse(r.controller.controlsAreRevealed)
        assertEquals(listOf(true, false), r.host.controlsCalls)
    }

    @Test fun aTimeoutWithNothingRevealedIsIgnored() {
        val r = rig()
        r.controller.show()
        r.controller.onControlsTimeout()
        assertTrue(r.host.controlsCalls.isEmpty())
    }

    @Test fun minimizingHidesRevealedControls() {
        val r = rig()
        r.controller.show()
        r.controller.onTapped()
        r.controller.onMinimizeClicked()
        assertFalse(r.controller.controlsAreRevealed)
        assertEquals(false, r.host.controlsCalls.last())
        r.controller.onTapped() // a minimized pill has no controls to reveal
        assertFalse(r.controller.controlsAreRevealed)
    }

    @Test fun changingTheModeHidesRevealedControls() {
        val r = rig(mode = OverlayMode.MINIMAL)
        r.controller.show()
        r.controller.onTapped()
        r.repo.update { it.copy(mode = OverlayMode.FULL) }
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertFalse(r.controller.controlsAreRevealed)
        assertEquals(OverlayMode.FULL, r.host.applied.last().first.mode)
    }

    @Test fun controlsAreHiddenAgainWhenTheWindowIsReopened() {
        val r = rig()
        r.controller.show()
        r.controller.onTapped()
        r.controller.hide()
        r.controller.show()
        assertFalse(r.controller.controlsAreRevealed)
    }

    @Test fun aFailingControlsUpdateClosesTheWindowSafely() {
        val r = rig()
        r.controller.show()
        r.host.failControls = true
        r.controller.onTapped()
        assertEquals(1, r.listener.failures.size)
        assertFalse(r.host.isAttached)
    }

    @Test fun lockingAndTappingAreIndependent() {
        val r = rig()
        r.repo.update { it.copy(locked = true) }
        r.controller.show()
        assertFalse(r.controller.onDragStart())
        r.controller.onTapped()
        assertTrue(r.controller.controlsAreRevealed) // a locked window can still show its buttons
    }

    // ---------- position presets and safe margins ----------

    private val screen = ScreenBounds(1080, 2400, insetTop = 0, insetBottom = 0, margin = 20)

    @Test fun bottomPresetMovesTheWindowOnceAndSavesTheCoordinates() {
        val r = rig(screen = screen)
        r.controller.show()
        r.repo.update { it.copy(anchor = OverlayAnchor.BOTTOM, posX = null, posY = null) }
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertEquals(IntPoint(140, 2080), r.host.moves.last())
        assertEquals(IntPoint(140, 2080), r.repo.settings.value.position)
        assertNull(r.repo.settings.value.anchor)
    }

    @Test fun everyPresetLandsInsideTheSafeMargins() {
        val expected = mapOf(
            OverlayAnchor.TOP to IntPoint(140, 20),
            OverlayAnchor.BOTTOM to IntPoint(140, 2080),
            OverlayAnchor.LEFT to IntPoint(20, 1050),
            OverlayAnchor.RIGHT to IntPoint(260, 1050),
        )
        for ((anchor, point) in expected) {
            val r = rig(screen = screen)
            r.controller.show()
            r.repo.update { it.copy(anchor = anchor, posX = null, posY = null) }
            r.controller.onSettingsChanged(r.repo.settings.value)
            assertEquals(anchor.name, point, r.controller.position)
        }
    }

    @Test fun aPresetChosenBeforeTheWindowExistsIsAppliedWhenItAppears() {
        val r = rig(screen = screen, configure = { it.update { s -> s.copy(anchor = OverlayAnchor.RIGHT) } })
        r.controller.show()
        assertEquals(IntPoint(260, 1050), r.host.lastAttach)
        assertEquals(IntPoint(260, 1050), r.repo.settings.value.position)
        assertNull(r.repo.settings.value.anchor)
    }

    @Test fun aPresetOverridesAnOlderSavedPosition() {
        val r = rig(screen = screen, configure = { it.update { s -> s.copy(posX = 500, posY = 500, anchor = OverlayAnchor.TOP) } })
        r.controller.show()
        assertEquals(IntPoint(140, 20), r.host.lastAttach)
    }

    @Test fun afterAPresetTheWindowCanStillBeDragged() {
        val r = rig(screen = screen)
        r.controller.show()
        r.repo.update { it.copy(anchor = OverlayAnchor.TOP) }
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertTrue(r.controller.onDragStart())
        r.controller.onDragTo(200, 400)
        r.controller.onDragEnd()
        assertEquals(IntPoint(200, 400), r.repo.settings.value.position)
    }

    @Test fun draggingIsKeptInsideTheSafeMargins() {
        val r = rig(screen = screen)
        r.controller.show()
        r.controller.onDragStart()
        r.controller.onDragTo(0, 0)
        assertEquals(IntPoint(20, 20), r.host.moves.last())
        r.controller.onDragTo(99_999, 99_999)
        assertEquals(IntPoint(260, 2080), r.host.moves.last())
    }

    @Test fun theWindowStaysOutOfTheSystemBars() {
        val bars = ScreenBounds(1080, 2400, insetTop = 100, insetBottom = 120, margin = 20)
        val r = rig(screen = bars)
        r.controller.show()
        r.controller.onDragStart()
        r.controller.onDragTo(0, 0)
        assertEquals(IntPoint(20, 120), r.host.moves.last())
        r.controller.onDragTo(99_999, 99_999)
        assertEquals(IntPoint(260, 1960), r.host.moves.last())
    }

    @Test fun aPresetStaysOutOfTheSystemBarsToo() {
        val bars = ScreenBounds(1080, 2400, insetTop = 100, insetBottom = 120, margin = 20)
        val r = rig(screen = bars)
        r.controller.show()
        r.repo.update { it.copy(anchor = OverlayAnchor.BOTTOM) }
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertEquals(IntPoint(140, 1960), r.controller.position)
    }

    @Test fun resetPositionGoesBackToTheDefaultInsideTheSafeArea() {
        val r = rig(screen = screen, configure = { it.update { s -> s.copy(posX = 500, posY = 700) } })
        r.controller.show()
        r.repo.resetPosition()
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertEquals(OverlayGeometry.defaultPosition(r.host.size, screen), r.controller.position)
    }

    @Test fun rotationKeepsTheWindowInsideTheNewSafeArea() {
        val r = rig(screen = screen, configure = { it.update { s -> s.copy(posX = 260, posY = 2080) } })
        r.controller.show()
        r.screen = ScreenBounds(2400, 1080, insetLeft = 90, insetRight = 90, margin = 20)
        r.controller.onScreenChanged()
        assertEquals(IntPoint(260, 760), r.controller.position)
    }

    // ---------- no automatic movement, few window updates ----------

    @Test fun thePositionNeverChangesByItselfDuringPlayback() {
        val r = rig()
        r.controller.show()
        val start = r.controller.position
        repeat(200) { i -> r.controller.showContent(OverlayContent("T", "A", "p$i", "line $i", "n$i", true)) }
        r.controller.onSettingsChanged(r.repo.settings.value)
        r.controller.onWindowSizeChanged()
        assertEquals(start, r.controller.position)
        assertTrue(r.host.moves.isEmpty())
    }

    @Test fun lyricUpdatesNeverTriggerALayoutChangeOfTheWindow() {
        val r = rig()
        r.controller.show()
        repeat(50) { i -> r.controller.showContent(OverlayContent("T", "A", null, "line $i", null, true)) }
        assertEquals(50, r.host.contents.size)
        assertTrue(r.host.applied.isEmpty())
        assertTrue(r.host.moves.isEmpty())
    }

    @Test fun savingThePositionDoesNotCauseAnotherLayoutPass() {
        val r = rig()
        r.controller.show()
        r.controller.onDragStart()
        r.controller.onDragTo(200, 300)
        r.controller.onDragEnd()
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertEquals(1, r.host.moves.size)
        assertTrue(r.host.applied.isEmpty())
    }

    @Test fun anIdenticalSettingsEventIsFree() {
        val r = rig()
        r.controller.show()
        repeat(20) { r.controller.onSettingsChanged(r.repo.settings.value) }
        assertTrue(r.host.applied.isEmpty())
        assertTrue(r.host.moves.isEmpty())
    }

    // ---------- lifecycle and revocation in the new modes ----------

    @Test fun revocationRemovesTheWindowInEveryMode() {
        for (mode in OverlayMode.entries) {
            val granted = booleanArrayOf(true)
            val repo = OverlaySettingsRepository(FakePrefs())
            repo.update { it.copy(mode = mode) }
            val host = FakeHost()
            val listener = RecordingListener()
            val c = OverlayController(repo, { granted[0] }, host, { ScreenBounds(1080, 2400) }, listener)
            c.show()
            granted[0] = false
            assertFalse(c.checkPermission())
            assertFalse(host.isAttached)
            assertEquals(1, listener.permissionLost)
        }
    }

    @Test fun revocationWhileClickThroughIsOnStillCleansUp() {
        val granted = booleanArrayOf(true)
        val repo = OverlaySettingsRepository(FakePrefs())
        val host = FakeHost()
        val listener = RecordingListener()
        val c = OverlayController(repo, { granted[0] }, host, { ScreenBounds(1080, 2400) }, listener)
        c.show()
        c.setClickThrough(true)
        granted[0] = false
        c.checkPermission()
        c.hide()
        assertEquals(0, host.attachedNow)
        assertEquals(1, listener.permissionLost)
    }

    @Test fun showingTwiceInAnyModeKeepsOneWindow() {
        for (mode in OverlayMode.entries) {
            val r = rig(mode = mode)
            r.controller.show()
            r.controller.show()
            assertEquals(1, r.host.attachCalls)
            assertEquals(1, r.host.maxAttached)
        }
    }

    @Test fun songSwitchingAndSeekContentFlowsThroughInEveryMode() {
        for (mode in OverlayMode.entries) {
            val r = rig(mode = mode)
            r.controller.show()
            r.controller.showContent(OverlayContent("Old", "A", null, "old line", null, true))
            r.controller.showContent(OverlayContent("New", "B", null, "Searching for lyrics\u2026", null, false))
            assertEquals("New", r.host.contents.last().title)
            assertFalse(r.host.contents.last().isLyrics)
        }
    }
}
