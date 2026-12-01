package com.lyricsoverlay.overlay

import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayGeometryTest {
    private val screen = ScreenBounds(1000, 2000)
    private val size = WindowSize(600, 300)

    @Test fun insidePositionIsUnchanged() =
        assertEquals(IntPoint(100, 200), OverlayGeometry.clamp(IntPoint(100, 200), size, screen))

    @Test fun cannotBeDraggedOffTheTopOrLeft() =
        assertEquals(IntPoint(0, 0), OverlayGeometry.clamp(IntPoint(-500, -40), size, screen))

    @Test fun cannotBeDraggedOffTheBottomOrRight() =
        assertEquals(IntPoint(400, 1700), OverlayGeometry.clamp(IntPoint(5000, 9000), size, screen))

    @Test fun exactlyAtTheEdgesIsAllowed() {
        assertEquals(IntPoint(400, 1700), OverlayGeometry.clamp(IntPoint(400, 1700), size, screen))
        assertEquals(IntPoint(0, 0), OverlayGeometry.clamp(IntPoint(0, 0), size, screen))
    }

    @Test fun aWindowLargerThanTheScreenIsPinnedToTheOrigin() =
        assertEquals(IntPoint(0, 0), OverlayGeometry.clamp(IntPoint(50, 50), WindowSize(2000, 3000), screen))

    @Test fun defaultPositionIsCenteredNearTheTop() =
        assertEquals(IntPoint(200, 240), OverlayGeometry.defaultPosition(size, screen))

    @Test fun defaultPositionStaysOnScreenForTinyScreens() {
        val p = OverlayGeometry.defaultPosition(WindowSize(500, 500), ScreenBounds(400, 400))
        assertEquals(IntPoint(0, 0), p)
    }

    @Test fun widthFollowsThePercentage() =
        assertEquals(850, OverlayGeometry.expandedWidthPx(1000, 85, 10f))

    @Test fun widthIsCappedOnWideScreens() {
        val capPx = (OverlayGeometry.MAX_WIDTH_DP * 2f).toInt()
        assertEquals(capPx, OverlayGeometry.expandedWidthPx(4000, 100, 2f))
    }

    @Test fun widthPercentIsClampedToTheAllowedRange() {
        assertEquals(500, OverlayGeometry.expandedWidthPx(1000, 1, 10f))
        assertEquals(1000, OverlayGeometry.expandedWidthPx(1000, 500, 10f))
    }

    @Test fun textSizesScaleWithTheBaseSize() {
        val small = OverlayTextSizes.from(12)
        val big = OverlayTextSizes.from(28)
        assertTrue(big.current > small.current)
        assertEquals(32f, big.current, 0f)
        assertEquals(16f, small.current, 0f)
        assertTrue(small.title >= 10f && small.artist >= 9f && small.side >= 10f)
    }

    @Test fun currentLineIsAlwaysLargerThanTheOtherLines() {
        for (base in OverlaySettings.MIN_TEXT_SIZE..OverlaySettings.MAX_TEXT_SIZE) {
            val t = OverlayTextSizes.from(base)
            assertTrue(t.current > t.side && t.current > t.title)
        }
    }

    // ---------- window type, flags, alpha ----------

    @Test fun usesTheApplicationOverlayWindowType() =
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, OverlayWindowParams.WINDOW_TYPE)

    @Test fun neverUsesADeprecatedOverlayType() {
        val deprecated = listOf(
            WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.TYPE_SYSTEM_ALERT,
            WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY,
            WindowManager.LayoutParams.TYPE_TOAST,
            WindowManager.LayoutParams.TYPE_PRIORITY_PHONE,
        )
        assertTrue(OverlayWindowParams.WINDOW_TYPE !in deprecated)
    }

    @Test fun interactiveWindowDoesNotStealFocusButCanBeTouched() {
        val f = OverlayWindowParams.flags(false)
        assertTrue(f and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertTrue(f and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL != 0)
        assertEquals(0, f and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
    }

    @Test fun clickThroughAddsNotTouchableAndKeepsTheOtherFlags() {
        val f = OverlayWindowParams.flags(true)
        assertTrue(f and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        assertTrue(f and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertEquals(OverlayWindowParams.flags(false) or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, f)
    }

    @Test fun clickThroughWindowAlphaStaysWithinAndroidsTouchPassThroughLimit() {
        assertTrue(OverlayWindowParams.windowAlpha(true) <= 0.8f)
        assertEquals(1f, OverlayWindowParams.windowAlpha(false), 0f)
    }
}
