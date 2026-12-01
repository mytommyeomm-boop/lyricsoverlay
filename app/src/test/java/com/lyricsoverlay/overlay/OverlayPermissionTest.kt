package com.lyricsoverlay.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayPermissionTest {
    @Test fun grantedMapsToGranted() {
        assertEquals(OverlayPermissionState.GRANTED, OverlayPermission.state { true })
        assertTrue(OverlayPermission.isGranted { true })
    }

    @Test fun deniedMapsToNotGranted() {
        assertEquals(OverlayPermissionState.NOT_GRANTED, OverlayPermission.state { false })
        assertFalse(OverlayPermission.isGranted { false })
    }

    @Test fun aFailingCheckCountsAsNotGranted() {
        assertEquals(OverlayPermissionState.NOT_GRANTED, OverlayPermission.state { throw SecurityException("boom") })
        assertEquals(OverlayPermissionState.NOT_GRANTED, OverlayPermission.state { throw IllegalStateException() })
    }

    @Test fun startWithoutPermissionNeverStartsTheService() {
        var started = 0
        val c = OverlayStartCoordinator({ false }) { started++; true }
        assertEquals(OverlayStartCoordinator.Result.NEEDS_PERMISSION, c.requestStart())
        assertEquals(0, started)
    }

    @Test fun startWithPermissionStartsTheServiceExactlyOnce() {
        var started = 0
        val c = OverlayStartCoordinator({ true }) { started++; true }
        assertEquals(OverlayStartCoordinator.Result.STARTED, c.requestStart())
        assertEquals(1, started)
    }

    @Test fun aRefusedServiceStartIsReportedNotHidden() {
        val c = OverlayStartCoordinator({ true }) { false }
        assertEquals(OverlayStartCoordinator.Result.START_FAILED, c.requestStart())
    }

    @Test fun aThrowingPermissionCheckBlocksTheStart() {
        var started = 0
        val c = OverlayStartCoordinator({ throw RuntimeException() }) { started++; true }
        assertEquals(OverlayStartCoordinator.Result.NEEDS_PERMISSION, c.requestStart())
        assertEquals(0, started)
    }

    @Test fun thePermissionIsCheckedAgainOnEveryStartRequest() {
        var granted = true
        var started = 0
        val c = OverlayStartCoordinator({ granted }) { started++; true }
        assertEquals(OverlayStartCoordinator.Result.STARTED, c.requestStart())
        granted = false // revoked in system settings in between
        assertEquals(OverlayStartCoordinator.Result.NEEDS_PERMISSION, c.requestStart())
        assertEquals(1, started)
    }
}
