package com.lyricsoverlay.overlay

import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 3.1: Android 12+ untrusted-touch protection. Touches pass through a TYPE_APPLICATION_OVERLAY window with
 * FLAG_NOT_TOUCHABLE only if the combined window alpha of this app's overlay windows is within the system maximum
 * (InputManager.getMaximumObscuringOpacityForTouch(), default 0.8). These tests check the arithmetic and flags; they
 * cannot prove that a game receives the touches (that needs a real device).
 */
class OverlayOpacityTest {
    private val limits = listOf(0.4f, 0.5f, 0.6f, 0.7f, 0.8f, 0.9f, 0.95f)

    // ---------- system limit ----------

    @Test fun defaultSystemLimitIsAndroidsDocumentedValue() =
        assertEquals(0.8f, OverlayOpacity.DEFAULT_SYSTEM_MAX, 0f)

    @Test fun unreadableSystemValuesFallBackToTheSafeDefault() {
        assertEquals(0.8f, OverlayOpacity.sanitizeSystemMax(Float.NaN), 0f)
        assertEquals(0f, OverlayOpacity.sanitizeSystemMax(-3f), 0f)
        assertEquals(1f, OverlayOpacity.sanitizeSystemMax(7f), 0f)
        assertEquals(0.5f, OverlayOpacity.sanitizeSystemMax(0.5f), 0f)
    }

    // ---------- combination rule ----------

    @Test fun oneWindowCombinesToItsOwnAlpha() =
        assertEquals(0.6f, OverlayOpacity.combined(listOf(0.6f)), 1e-6f)

    @Test fun twoWindowsCombineWithTheDocumentedFormula() =
        assertEquals(0.84f, OverlayOpacity.combined(listOf(0.6f, 0.6f)), 1e-5f) // 1 - 0.4 * 0.4

    @Test fun threeWindowsCombineWithTheDocumentedFormula() =
        assertEquals(1f - 0.5f * 0.5f * 0.5f, OverlayOpacity.combined(listOf(0.5f, 0.5f, 0.5f)), 1e-5f)

    @Test fun noWindowsAndFullyTransparentWindowsAddNothing() {
        assertEquals(0f, OverlayOpacity.combined(emptyList()), 0f)
        assertEquals(0.3f, OverlayOpacity.combined(listOf(0f, 0.3f, 0f)), 1e-6f)
    }

    @Test fun anOpaqueWindowMakesTheCombinationOpaque() =
        assertEquals(1f, OverlayOpacity.combined(listOf(0.2f, 1f)), 1e-6f)

    // ---------- per-window cap ----------

    @Test fun oneWindowAtTheDefaultLimitGetsJustUnderPointEight() =
        assertEquals(0.79f, OverlayOpacity.perWindowCap(0.8f, 1), 1e-4f)

    @Test fun twoWindowsGetASmallerShare() {
        val two = OverlayOpacity.perWindowCap(0.8f, 2)
        assertEquals(0.54f, two, 1e-4f)
        assertTrue(two < OverlayOpacity.perWindowCap(0.8f, 1))
    }

    @Test fun capShrinksAsWindowsAreAdded() {
        var last = 1f
        for (n in 1..8) {
            val cap = OverlayOpacity.perWindowCap(0.8f, n)
            assertTrue("n=$n", cap < last)
            last = cap
        }
    }

    @Test fun theCombinedOpacityOfNCappedWindowsNeverExceedsTheSystemLimit() {
        for (max in limits) {
            for (n in 1..8) {
                val cap = OverlayOpacity.perWindowCap(max, n)
                val combined = OverlayOpacity.combined(List(n) { cap })
                assertTrue("max=$max n=$n combined=$combined", combined <= max)
            }
        }
    }

    @Test fun theCapIsNeverMoreThanAHairBelowWhatWouldBeAllowedForOneWindow() {
        for (max in limits) {
            val cap = OverlayOpacity.perWindowCap(max, 1)
            assertTrue("max=$max cap=$cap", cap <= max && cap >= max - 0.03f)
        }
    }

    @Test fun noProtectionMeansNoLimit() {
        assertEquals(1f, OverlayOpacity.perWindowCap(1f, 1), 0f)
        assertEquals(1f, OverlayOpacity.perWindowCap(1f, 5), 0f)
    }

    @Test fun zeroOrNegativeWindowCountsAreTreatedAsOne() =
        assertEquals(OverlayOpacity.perWindowCap(0.8f, 1), OverlayOpacity.perWindowCap(0.8f, 0), 0f)

    @Test fun aLimitOfZeroLeavesNoUsableAlpha() {
        assertEquals(0f, OverlayOpacity.perWindowCap(0f, 1), 0f)
        assertFalse(OverlayOpacity.passThroughPossible(0f))
    }

    @Test fun passThroughNeedsAReadableAlpha() {
        assertTrue(OverlayOpacity.passThroughPossible(0.8f))
        assertTrue(OverlayOpacity.passThroughPossible(0.5f))
        assertFalse(OverlayOpacity.passThroughPossible(0.3f))
        assertFalse(OverlayOpacity.passThroughPossible(0.1f))
    }

    @Test fun manyOverlappingWindowsEventuallyMakePassThroughUnreadable() {
        assertTrue(OverlayOpacity.passThroughPossible(0.8f, 1))
        assertFalse(OverlayOpacity.passThroughPossible(0.8f, 6))
    }

    // ---------- the computed result ----------

    @Test fun interactiveWindowIsNotLimitedAtAll() {
        val r = OverlayOpacity.compute(85, clickThrough = false, systemMax = 0.8f)
        assertEquals(1f, r.windowAlpha, 0f)
        assertEquals(0.85f, r.backgroundAlpha, 1e-6f)
        assertEquals(85, r.effectiveBackgroundPercent)
        assertFalse(r.limited)
    }

    @Test fun clickThroughKeepsTheWindowAlphaWithinTheSystemLimit() {
        for (max in limits) {
            val r = OverlayOpacity.compute(100, clickThrough = true, systemMax = max)
            assertTrue("max=$max alpha=${r.windowAlpha}", r.windowAlpha <= max)
        }
    }

    @Test fun clickThroughRaisesTheBackgroundToCompensateForTheWindowAlpha() {
        val r = OverlayOpacity.compute(70, clickThrough = true, systemMax = 0.8f)
        assertTrue(r.backgroundAlpha > 0.70f)
        assertEquals(70, r.effectiveBackgroundPercent)
        assertFalse(r.limited)
    }

    @Test fun aRequestAboveTheLimitIsReportedAsLimited() {
        val r = OverlayOpacity.compute(100, clickThrough = true, systemMax = 0.8f)
        assertEquals(1f, r.backgroundAlpha, 0f)
        assertEquals(79, r.effectiveBackgroundPercent)
        assertTrue(r.limited)
        assertTrue(r.passThroughPossible)
    }

    @Test fun theEffectiveBackgroundNeverExceedsWhatWasRequested() {
        for (user in 30..100 step 5) {
            val r = OverlayOpacity.compute(user, clickThrough = true, systemMax = 0.8f)
            assertTrue("user=$user eff=${r.effectiveBackgroundPercent}", r.effectiveBackgroundPercent <= user)
        }
    }

    @Test fun noProtectionOnOldAndroidMeansNoLimitEvenInClickThrough() {
        val r = OverlayOpacity.compute(90, clickThrough = true, systemMax = 1f)
        assertEquals(1f, r.windowAlpha, 0f)
        assertEquals(90, r.effectiveBackgroundPercent)
        assertFalse(r.limited)
    }

    @Test fun aTooStrictLimitIsReportedAsNotPossible() =
        assertFalse(OverlayOpacity.compute(85, clickThrough = true, systemMax = 0.2f).passThroughPossible)

    @Test fun multipleWindowsLowerTheComputedWindowAlpha() {
        val one = OverlayOpacity.compute(85, true, 0.8f, 1).windowAlpha
        val two = OverlayOpacity.compute(85, true, 0.8f, 2).windowAlpha
        assertTrue(two < one)
    }

    @Test fun theAppOnlyEverHasOneOverlayWindow() =
        assertEquals(1, OverlayWindowParams.OVERLAY_WINDOWS_PER_APP)

    // ---------- flags and window alpha, ON / OFF ----------

    @Test fun clickThroughOnSetsNotTouchableNotFocusableAndNotTouchModal() {
        val f = OverlayWindowParams.flags(true)
        assertTrue(f and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        assertTrue(f and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertTrue(f and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL != 0)
    }

    @Test fun clickThroughOffRestoresNormalTouchHandling() {
        val f = OverlayWindowParams.flags(false)
        assertEquals(0, f and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertTrue(f and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL != 0) // outside touches still reach the game
        assertEquals(1f, OverlayWindowParams.windowAlpha(false), 0f)
    }

    @Test fun togglingClickThroughOnAndOffReturnsToTheExactSameFlags() {
        val before = OverlayWindowParams.flags(false)
        OverlayWindowParams.flags(true)
        assertEquals(before, OverlayWindowParams.flags(false))
    }

    @Test fun windowAlphaFollowsTheSystemLimitInClickThrough() {
        for (max in limits) assertTrue(OverlayWindowParams.windowAlpha(true, max) <= max)
        assertEquals(1f, OverlayWindowParams.windowAlpha(true, 1f), 0f)
    }

    @Test fun windowAlphaShrinksWithMoreOverlayWindows() =
        assertTrue(OverlayWindowParams.windowAlpha(true, 0.8f, 3) < OverlayWindowParams.windowAlpha(true, 0.8f, 1))

    @Test fun theInteractiveWindowStillCoversOnlyItsContent() {
        // WRAP_CONTENT height and a mode width: never a full-screen touchable window (see AndroidOverlayWindowHost).
        val size = OverlayGeometry.modeWidthPx(OverlayMode.FULL, 1000, 100, 2f)
        assertTrue(size <= (OverlayGeometry.MAX_WIDTH_DP * 2f).toInt())
    }
}
