package com.lyricsoverlay.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * These tests check the controller's rules against a fake window. They do NOT prove that Android draws the window;
 * that needs a real device (see README).
 */
class OverlayControllerTest {

    // ---------- permission and window lifecycle ----------

    @Test fun withoutPermissionNothingIsCreated() {
        val r = ControllerRig(granted = false)
        assertEquals(OverlayController.ShowResult.PERMISSION_DENIED, r.controller.show())
        assertEquals(0, r.host.prepareCalls)
        assertEquals(0, r.host.attachCalls)
        assertFalse(r.controller.isShown)
    }

    @Test fun aThrowingPermissionCheckDoesNotCrashAndShowsNothing() {
        val host = FakeHost()
        val c = OverlayController(OverlaySettingsRepository(FakePrefs()), { throw SecurityException("x") }, host, { ScreenBounds(1000, 2000) }, RecordingListener())
        assertEquals(OverlayController.ShowResult.PERMISSION_DENIED, c.show())
        assertEquals(0, host.attachCalls)
    }

    @Test fun withPermissionTheWindowIsShown() {
        val r = ControllerRig()
        assertEquals(OverlayController.ShowResult.SHOWN, r.controller.show())
        assertTrue(r.controller.isShown)
        assertEquals(1, r.host.attachCalls)
    }

    @Test fun showingTwiceNeverCreatesASecondWindow() {
        val r = ControllerRig()
        r.controller.show()
        assertEquals(OverlayController.ShowResult.ALREADY_SHOWN, r.controller.show())
        assertEquals(OverlayController.ShowResult.ALREADY_SHOWN, r.controller.show())
        assertEquals(1, r.host.attachCalls)
        assertEquals(1, r.host.maxAttached)
    }

    @Test fun hideRemovesTheWindowAndIsIdempotent() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.hide()
        r.controller.hide()
        assertFalse(r.host.isAttached)
        assertEquals(0, r.host.attachedNow)
        assertFalse(r.controller.isShown)
    }

    @Test fun theWindowCanBeShownAgainAfterHiding() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.hide()
        assertEquals(OverlayController.ShowResult.SHOWN, r.controller.show())
        assertEquals(1, r.host.maxAttached)
        assertEquals(2, r.host.attachCalls)
    }

    @Test fun androidRefusingTheWindowWithABadTokenMeansPermissionDenied() {
        val r = ControllerRig()
        r.host.attachResult = AttachResult.NO_PERMISSION
        assertEquals(OverlayController.ShowResult.PERMISSION_DENIED, r.controller.show())
        assertFalse(r.host.isAttached)
        assertTrue(r.host.detachCalls >= 1) // the prepared views are released
    }

    @Test fun anAttachFailureIsReportedAndCleanedUp() {
        val r = ControllerRig()
        r.host.attachResult = AttachResult.FAILED
        assertEquals(OverlayController.ShowResult.FAILED, r.controller.show())
        assertFalse(r.host.isAttached)
        assertTrue(r.host.detachCalls >= 1)
    }

    @Test fun theCloseButtonRemovesTheWindowAndTellsTheService() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onCloseClicked()
        assertFalse(r.host.isAttached)
        assertEquals(1, r.listener.closed)
    }

    @Test fun closingLeavesTheSettingsAlone() {
        val r = ControllerRig()
        r.repo.update { it.copy(opacityPercent = 55, locked = true) }
        r.controller.show()
        r.controller.onCloseClicked()
        assertEquals(55, r.repo.settings.value.opacityPercent)
        assertTrue(r.repo.settings.value.locked)
    }

    // ---------- permission revocation ----------

    @Test fun revokingThePermissionWhileShownRemovesTheWindowAndNotifies() {
        val r = ControllerRig()
        r.controller.show()
        r.granted = false
        assertFalse(r.controller.checkPermission())
        assertFalse(r.host.isAttached)
        assertEquals(1, r.listener.permissionLost)
    }

    @Test fun checkingWhilePermissionIsStillGrantedChangesNothing() {
        val r = ControllerRig()
        r.controller.show()
        assertTrue(r.controller.checkPermission())
        assertTrue(r.host.isAttached)
        assertEquals(0, r.listener.permissionLost)
    }

    @Test fun checkingWhenNothingIsShownDoesNotNotify() {
        val r = ControllerRig(granted = false)
        assertTrue(r.controller.checkPermission())
        assertEquals(0, r.listener.permissionLost)
    }

    @Test fun aWindowFailureAfterRevocationIsReportedAsPermissionLost() {
        val r = ControllerRig()
        r.controller.show()
        r.granted = false
        r.host.failMove = true
        r.controller.onDragStart()
        r.controller.onDragTo(5, 5)
        assertEquals(1, r.listener.permissionLost)
        assertFalse(r.host.isAttached)
    }

    @Test fun aWindowFailureWithPermissionIntactIsReportedAsFailure() {
        val r = ControllerRig()
        r.controller.show()
        r.host.failContent = true
        r.controller.showContent(OverlayContent("T", "A", null, "line", null, true))
        assertEquals(1, r.listener.failures.size)
        assertEquals(0, r.listener.permissionLost)
        assertFalse(r.host.isAttached)
    }

    @Test fun afterRevocationTheServiceCanStillCleanUpSafely() {
        val r = ControllerRig()
        r.controller.show()
        r.granted = false
        r.controller.checkPermission()
        r.controller.hide() // what OverlayService.onDestroy does
        r.controller.hide()
        assertEquals(0, r.host.attachedNow)
    }

    @Test fun showingAfterRevocationIsRefused() {
        val r = ControllerRig()
        r.controller.show()
        r.granted = false
        r.controller.checkPermission()
        assertEquals(OverlayController.ShowResult.PERMISSION_DENIED, r.controller.show())
    }

    // ---------- position, drag, persistence ----------

    @Test fun firstShowUsesTheDefaultPosition() {
        val r = ControllerRig()
        r.controller.show()
        assertEquals(OverlayGeometry.defaultPosition(r.host.size, r.screen), r.host.lastAttach)
    }

    @Test fun aSavedPositionIsRestoredOnShow() {
        val r = ControllerRig()
        r.repo.update { it.copy(posX = 120, posY = 340) }
        r.controller.show()
        assertEquals(IntPoint(120, 340), r.host.lastAttach)
    }

    @Test fun aSavedPositionOutsideASmallerScreenIsClamped() {
        val r = ControllerRig(screen = ScreenBounds(1000, 1000))
        r.repo.update { it.copy(posX = 9_000, posY = 9_000) }
        r.controller.show()
        assertEquals(IntPoint(200, 700), r.host.lastAttach)
    }

    @Test fun draggingMovesTheWindow() {
        val r = ControllerRig()
        r.controller.show()
        assertTrue(r.controller.onDragStart())
        r.controller.onDragTo(100, 200)
        assertEquals(IntPoint(100, 200), r.host.moves.last())
        assertEquals(IntPoint(100, 200), r.controller.position)
    }

    @Test fun draggingIsClampedSoTheWindowStaysOnScreen() {
        val r = ControllerRig() // 1080x2400 screen, 800x300 window
        r.controller.show()
        r.controller.onDragStart()
        r.controller.onDragTo(-300, -300)
        assertEquals(IntPoint(0, 0), r.host.moves.last())
        r.controller.onDragTo(99_999, 99_999)
        assertEquals(IntPoint(280, 2100), r.host.moves.last())
    }

    @Test fun theNewPositionIsSavedWhenTheDragEnds() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onDragStart()
        r.controller.onDragTo(100, 200)
        assertNull(r.repo.settings.value.position) // not saved while dragging
        r.controller.onDragEnd()
        assertEquals(IntPoint(100, 200), r.repo.settings.value.position)
    }

    @Test fun aNewControllerRestoresTheDraggedPositionFromStorage() {
        val prefs = FakePrefs()
        val first = ControllerRig(prefs = prefs)
        first.controller.show()
        first.controller.onDragStart()
        first.controller.onDragTo(150, 450)
        first.controller.onDragEnd()
        first.controller.hide()

        val second = ControllerRig(prefs = prefs) // a fresh process reading the same preferences
        second.controller.show()
        assertEquals(IntPoint(150, 450), second.host.lastAttach)
    }

    @Test fun savingThePositionDoesNotMoveTheWindowAgain() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onDragStart()
        r.controller.onDragTo(100, 200)
        val moves = r.host.moves.size
        r.controller.onDragEnd()
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertEquals(moves, r.host.moves.size)
        assertEquals(0, r.host.applied.size) // a position change is not a look change
    }

    @Test fun aLockedWindowCannotBeDragged() {
        val r = ControllerRig()
        r.repo.update { it.copy(locked = true) }
        r.controller.show()
        assertFalse(r.controller.onDragStart())
        r.controller.onDragTo(300, 300)
        r.controller.onDragEnd()
        assertTrue(r.host.moves.isEmpty())
        assertNull(r.repo.settings.value.position)
    }

    @Test fun lockAndUnlockTogglesTheSavedSetting() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onLockClicked()
        assertTrue(r.repo.settings.value.locked)
        assertFalse(r.controller.onDragStart())
        r.controller.onLockClicked()
        assertFalse(r.repo.settings.value.locked)
        assertTrue(r.controller.onDragStart())
    }

    @Test fun lockingIsAppliedToTheWindow() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onLockClicked()
        assertTrue(r.host.applied.last().first.locked)
    }

    @Test fun dragEventsWithoutAStartAreIgnored() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onDragTo(100, 100)
        r.controller.onDragEnd()
        assertTrue(r.host.moves.isEmpty())
        assertNull(r.repo.settings.value.position)
    }

    @Test fun dragAfterHideIsIgnored() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.hide()
        assertFalse(r.controller.onDragStart())
        r.controller.onDragTo(10, 10)
        assertTrue(r.host.moves.isEmpty())
    }

    @Test fun resetPositionMovesTheWindowBackToTheDefault() {
        val r = ControllerRig()
        r.repo.update { it.copy(posX = 50, posY = 60) }
        r.controller.show()
        r.repo.resetPosition()
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertEquals(OverlayGeometry.defaultPosition(r.host.size, r.screen), r.host.moves.last())
        assertNull(r.repo.settings.value.position)
    }

    @Test fun anExternalPositionChangeMovesTheWindow() {
        val r = ControllerRig()
        r.controller.show()
        r.repo.update { it.copy(posX = 200, posY = 300) }
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertEquals(IntPoint(200, 300), r.host.moves.last())
    }

    @Test fun aGrowingWindowIsPulledBackOnScreen() {
        val r = ControllerRig()
        r.repo.update { it.copy(posX = 280, posY = 2_100) }
        r.controller.show()
        r.host.size = WindowSize(800, 500) // more lyric lines wrapped: the window got taller
        r.controller.onWindowSizeChanged()
        assertEquals(IntPoint(280, 1_900), r.host.moves.last())
    }

    @Test fun rotationReappliesTheLayoutAndKeepsTheWindowOnScreen() {
        val r = ControllerRig()
        r.repo.update { it.copy(posX = 280, posY = 2_100) }
        r.controller.show()
        r.screen = ScreenBounds(2400, 1080)
        r.controller.onScreenChanged()
        assertEquals(1, r.host.applied.size)
        assertEquals(IntPoint(280, 780), r.host.moves.last())
    }

    // ---------- minimize / restore ----------

    @Test fun minimizeCollapsesTheWindow() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onMinimizeClicked()
        assertTrue(r.controller.isMinimized)
        assertTrue(r.host.applied.last().second)
        assertTrue(r.host.isAttached) // still shown, as a pill
    }

    @Test fun tappingThePillExpandsTheWindowAgain() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onMinimizeClicked()
        r.controller.onExpandClicked()
        assertFalse(r.controller.isMinimized)
        assertFalse(r.host.applied.last().second)
    }

    @Test fun minimizeTwiceAppliesOnce() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onMinimizeClicked()
        r.controller.onMinimizeClicked()
        assertEquals(1, r.host.applied.size)
    }

    @Test fun expandingAnExpandedWindowDoesNothing() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onExpandClicked()
        assertTrue(r.host.applied.isEmpty())
    }

    @Test fun minimizeKeepsThePositionAndTheContent() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onDragStart()
        r.controller.onDragTo(100, 200)
        r.controller.onDragEnd()
        r.controller.onMinimizeClicked()
        assertEquals(IntPoint(100, 200), r.controller.position)
        assertEquals(1, r.host.contents.size + 1) // content is untouched by minimizing
    }

    @Test fun aPillCanBeShrunkWithoutLeavingTheScreen() {
        val r = ControllerRig()
        r.repo.update { it.copy(posX = 280, posY = 2_100) }
        r.controller.show()
        r.controller.onMinimizeClicked()
        r.host.size = WindowSize(300, 120)
        r.controller.onWindowSizeChanged()
        assertTrue(r.controller.position.x <= 1080 - 300 && r.controller.position.y <= 2400 - 120)
    }

    @Test fun showingAgainStartsExpanded() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onMinimizeClicked()
        r.controller.hide()
        r.controller.show()
        assertFalse(r.controller.isMinimized)
    }

    @Test fun minimizingWhileNotShownDoesNothing() {
        val r = ControllerRig()
        r.controller.onMinimizeClicked()
        assertFalse(r.controller.isMinimized)
        assertTrue(r.host.applied.isEmpty())
    }

    // ---------- click-through ----------

    @Test fun clickThroughButtonTurnsTheModeOnAndAppliesIt() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onClickThroughClicked()
        assertTrue(r.repo.settings.value.clickThrough)
        assertTrue(r.host.applied.last().first.clickThrough)
    }

    @Test fun turningClickThroughOnExplainsHowToTurnItOff() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onClickThroughClicked()
        assertEquals(listOf(OverlayController.CLICK_THROUGH_NOTICE), r.listener.notices)
        assertTrue(OverlayController.CLICK_THROUGH_NOTICE.contains("notification"))
    }

    @Test fun turningClickThroughOffGivesNoNoticeAndRestoresInteraction() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onClickThroughClicked()
        r.controller.setClickThrough(false) // the notification action
        assertFalse(r.repo.settings.value.clickThrough)
        assertFalse(r.host.applied.last().first.clickThrough)
        assertEquals(1, r.listener.notices.size)
        assertTrue(r.controller.onDragStart())
    }

    @Test fun aClickThroughWindowCannotBeDragged() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.setClickThrough(true)
        assertFalse(r.controller.onDragStart())
    }

    @Test fun clickThroughFromTheSettingsScreenIsAppliedViaTheSettingsFlow() {
        val r = ControllerRig()
        r.controller.show()
        r.repo.update { it.copy(clickThrough = true) } // the Compose switch
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertTrue(r.host.applied.last().first.clickThrough)
    }

    @Test fun settingClickThroughToItsCurrentValueDoesNothing() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.setClickThrough(false)
        assertTrue(r.host.applied.isEmpty())
    }

    @Test fun clickThroughIsRememberedForTheNextShow() {
        val prefs = FakePrefs()
        val a = ControllerRig(prefs = prefs)
        a.controller.show()
        a.controller.setClickThrough(true)
        a.controller.hide()
        val b = ControllerRig(prefs = prefs)
        assertTrue(b.repo.settings.value.clickThrough)
    }

    // ---------- settings and content ----------

    @Test fun lookChangesAreAppliedToTheWindow() {
        val r = ControllerRig()
        r.controller.show()
        r.repo.update { it.copy(opacityPercent = 50, textSizeSp = 20, mode = OverlayMode.COMPACT, showNext = false) }
        r.controller.onSettingsChanged(r.repo.settings.value)
        val applied = r.host.applied.last().first
        assertEquals(50, applied.opacityPercent)
        assertEquals(20, applied.textSizeSp)
        assertEquals(OverlayMode.COMPACT, applied.mode)
        assertFalse(applied.showNext)
    }

    @Test fun repeatedIdenticalSettingsAreNotReapplied() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.onSettingsChanged(r.repo.settings.value)
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertTrue(r.host.applied.isEmpty())
    }

    @Test fun settingsChangesWhileHiddenAreIgnoredButStored() {
        val r = ControllerRig()
        r.repo.update { it.copy(opacityPercent = 40) }
        r.controller.onSettingsChanged(r.repo.settings.value)
        assertTrue(r.host.applied.isEmpty())
        r.controller.show()
        assertEquals(40, r.repo.settings.value.opacityPercent)
    }

    @Test fun contentIsForwardedOnlyWhenItChanges() {
        val r = ControllerRig()
        r.controller.show()
        val c = OverlayContent("T", "A", "p", "now", "n", true)
        r.controller.showContent(c)
        r.controller.showContent(c)
        r.controller.showContent(c.copy())
        assertEquals(1, r.host.contents.size)
        r.controller.showContent(c.copy(current = "later"))
        assertEquals(2, r.host.contents.size)
    }

    @Test fun contentArrivingBeforeTheWindowIsUsedWhenItAppears() {
        val r = ControllerRig()
        val c = OverlayContent("T", "A", null, "hello", null, true)
        r.controller.showContent(c)
        assertTrue(r.host.contents.isEmpty())
        r.controller.show()
        assertEquals(c, r.host.lastPrepareContent)
    }

    @Test fun contentAfterHideIsNotPushedToAGoneWindow() {
        val r = ControllerRig()
        r.controller.show()
        r.controller.hide()
        r.controller.showContent(OverlayContent("T", "A", null, "x", null, true))
        assertTrue(r.host.contents.isEmpty())
    }

    @Test fun theControllerRegistersItselfAsTheWindowsTouchListener() {
        val r = ControllerRig()
        assertTrue(r.host.interactions === r.controller)
    }
}
