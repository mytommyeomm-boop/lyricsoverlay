package com.lyricsoverlay.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayModesAndPositionTest {
    // ---------- modes and migration ----------

    @Test fun minimalIsTheDefaultModeForNewInstalls() {
        assertEquals(OverlayMode.MINIMAL, OverlayMode.DEFAULT)
        assertEquals(OverlayMode.MINIMAL, OverlaySettings.DEFAULT.mode)
        assertEquals(OverlayMode.MINIMAL, OverlaySettingsRepository(FakePrefs()).settings.value.mode)
    }

    @Test fun everyModeSurvivesSaveAndLoad() {
        for (mode in OverlayMode.entries) {
            val prefs = FakePrefs()
            OverlaySettingsRepository(prefs).update { it.copy(mode = mode, textSizeSp = 20) }
            assertEquals(mode, OverlaySettingsRepository(prefs).settings.value.mode)
        }
    }

    @Test fun anUnknownStoredModeFallsBackToMinimal() {
        val prefs = FakePrefs()
        prefs.ints[OverlaySettingsCodec.K_MODE] = 99
        assertEquals(OverlayMode.MINIMAL, OverlaySettingsRepository(prefs).settings.value.mode)
    }

    @Test fun aPhase3UserWhoUsedTheCompactSwitchGetsMinimal() {
        val prefs = FakePrefs()
        prefs.ints[OverlaySettingsCodec.K_OPACITY] = 70
        prefs.bools[OverlaySettingsCodec.K_COMPACT] = true
        val s = OverlaySettingsRepository(prefs).settings.value
        assertEquals(OverlayMode.MINIMAL, s.mode)
        assertEquals(70, s.opacityPercent) // everything else is kept
    }

    @Test fun aPhase3UserWithTheDefaultFullLayoutKeepsFull() {
        val prefs = FakePrefs()
        prefs.ints[OverlaySettingsCodec.K_OPACITY] = 85
        prefs.bools[OverlaySettingsCodec.K_COMPACT] = false
        assertEquals(OverlayMode.FULL, OverlaySettingsRepository(prefs).settings.value.mode)
    }

    @Test fun aPhase3UserWithOnlyASavedPositionKeepsFull() {
        val prefs = FakePrefs()
        prefs.bools[OverlaySettingsCodec.K_HAS_POS] = true
        prefs.ints[OverlaySettingsCodec.K_POS_X] = 40
        prefs.ints[OverlaySettingsCodec.K_POS_Y] = 60
        val s = OverlaySettingsRepository(prefs).settings.value
        assertEquals(OverlayMode.FULL, s.mode)
        assertEquals(IntPoint(40, 60), s.position)
    }

    @Test fun anExplicitlyStoredModeBeatsTheLegacyFlag() {
        val prefs = FakePrefs()
        prefs.ints[OverlaySettingsCodec.K_OPACITY] = 85
        prefs.bools[OverlaySettingsCodec.K_COMPACT] = true
        prefs.ints[OverlaySettingsCodec.K_MODE] = OverlayMode.COMPACT.code
        assertEquals(OverlayMode.COMPACT, OverlaySettingsRepository(prefs).settings.value.mode)
    }

    @Test fun theLegacyFlagIsRemovedOnTheNextSave() {
        val prefs = FakePrefs()
        prefs.ints[OverlaySettingsCodec.K_OPACITY] = 85
        prefs.bools[OverlaySettingsCodec.K_COMPACT] = true
        OverlaySettingsRepository(prefs).update { it.copy(textSizeSp = 20) }
        assertFalse(prefs.contains(OverlaySettingsCodec.K_COMPACT))
        assertEquals(OverlayMode.MINIMAL, OverlaySettingsRepository(prefs).settings.value.mode)
    }

    @Test fun allPhase3SettingsSurviveTheUpgrade() {
        val prefs = FakePrefs()
        prefs.ints[OverlaySettingsCodec.K_OPACITY] = 60
        prefs.ints[OverlaySettingsCodec.K_TEXT_SIZE] = 22
        prefs.ints[OverlaySettingsCodec.K_WIDTH] = 70
        prefs.bools[OverlaySettingsCodec.K_SHOW_PREV] = false
        prefs.bools[OverlaySettingsCodec.K_SHOW_NEXT] = false
        prefs.bools[OverlaySettingsCodec.K_LOCKED] = true
        prefs.bools[OverlaySettingsCodec.K_CLICK_THROUGH] = true
        prefs.bools[OverlaySettingsCodec.K_HAS_POS] = true
        prefs.ints[OverlaySettingsCodec.K_POS_X] = 11
        prefs.ints[OverlaySettingsCodec.K_POS_Y] = 22
        val s = OverlaySettingsRepository(prefs).settings.value
        assertEquals(60, s.opacityPercent)
        assertEquals(22, s.textSizeSp)
        assertEquals(70, s.widthPercent)
        assertFalse(s.showPrevious)
        assertFalse(s.showNext)
        assertTrue(s.locked)
        assertTrue(s.clickThrough)
        assertEquals(IntPoint(11, 22), s.position)
    }

    // ---------- anchors ----------

    @Test fun aPendingAnchorIsStoredAndRestored() {
        val prefs = FakePrefs()
        OverlaySettingsRepository(prefs).update { it.copy(anchor = OverlayAnchor.RIGHT) }
        assertEquals(OverlayAnchor.RIGHT, OverlaySettingsRepository(prefs).settings.value.anchor)
    }

    @Test fun noAnchorIsTheDefault() = assertNull(OverlaySettingsRepository(FakePrefs()).settings.value.anchor)

    @Test fun resetPositionAlsoClearsAPendingAnchor() {
        val repo = OverlaySettingsRepository(FakePrefs())
        repo.update { it.copy(anchor = OverlayAnchor.TOP, posX = 1, posY = 2) }
        repo.resetPosition()
        assertNull(repo.settings.value.anchor)
        assertNull(repo.settings.value.position)
    }

    @Test fun anAnchorIsNotALookChange() {
        val a = OverlaySettings.DEFAULT
        assertEquals(a.withoutPosition(), a.copy(anchor = OverlayAnchor.LEFT).withoutPosition())
    }

    @Test fun anchorCodesRoundTrip() {
        for (a in OverlayAnchor.entries) assertEquals(a, OverlayAnchor.fromCode(a.code))
        assertNull(OverlayAnchor.fromCode(-1))
        assertNull(OverlayAnchor.fromCode(17))
    }

    // ---------- widths per mode ----------

    @Test fun minimalIsNarrowerThanCompactWhichIsNarrowerThanFull() {
        val min = OverlayGeometry.modeWidthPx(OverlayMode.MINIMAL, 1000, 85, 2f)
        val comp = OverlayGeometry.modeWidthPx(OverlayMode.COMPACT, 1000, 85, 2f)
        val full = OverlayGeometry.modeWidthPx(OverlayMode.FULL, 1000, 85, 2f)
        assertEquals(595, min)
        assertEquals(722, comp)
        assertEquals(850, full)
        assertTrue(min < comp && comp < full)
    }

    @Test fun modeWidthsAreCappedOnWideScreens() {
        assertEquals(720, OverlayGeometry.modeWidthPx(OverlayMode.MINIMAL, 4000, 100, 2f))
        assertEquals(920, OverlayGeometry.modeWidthPx(OverlayMode.COMPACT, 4000, 100, 2f))
        assertEquals(1120, OverlayGeometry.modeWidthPx(OverlayMode.FULL, 4000, 100, 2f))
    }

    @Test fun theWidthSettingStillScalesEveryMode() {
        for (mode in OverlayMode.entries) {
            assertTrue(
                OverlayGeometry.modeWidthPx(mode, 1000, 50, 2f) < OverlayGeometry.modeWidthPx(mode, 1000, 100, 2f),
            )
        }
    }

    // ---------- safe area ----------

    private val bounds = ScreenBounds(1000, 2000, insetLeft = 0, insetTop = 100, insetRight = 0, insetBottom = 80, margin = 10)
    private val size = WindowSize(600, 300)

    @Test fun safeAreaIsTheScreenMinusInsetsAndMargins() {
        assertEquals(10, bounds.safeLeft)
        assertEquals(110, bounds.safeTop)
        assertEquals(990, bounds.safeRight)
        assertEquals(1910, bounds.safeBottom)
        assertEquals(980, bounds.safeWidth)
        assertEquals(1800, bounds.safeHeight)
    }

    @Test fun noInsetsAndNoMarginMeansTheWholeScreen() {
        val b = ScreenBounds(1080, 2400)
        assertEquals(0, b.safeLeft)
        assertEquals(0, b.safeTop)
        assertEquals(1080, b.safeRight)
        assertEquals(2400, b.safeBottom)
    }

    @Test fun theWindowCannotEnterTheStatusBarOrMargins() =
        assertEquals(IntPoint(10, 110), OverlayGeometry.clamp(IntPoint(0, 0), size, bounds))

    @Test fun theWindowCannotEnterTheNavigationBarOrMargins() =
        assertEquals(IntPoint(390, 1610), OverlayGeometry.clamp(IntPoint(5000, 5000), size, bounds))

    @Test fun insetsOnTheSidesAreRespectedToo() {
        val landscape = ScreenBounds(2400, 1080, insetLeft = 90, insetTop = 0, insetRight = 90, insetBottom = 0, margin = 10)
        assertEquals(IntPoint(100, 10), OverlayGeometry.clamp(IntPoint(0, 0), size, landscape))
        assertEquals(IntPoint(1700, 770), OverlayGeometry.clamp(IntPoint(9999, 9999), size, landscape))
    }

    @Test fun aWindowLargerThanTheSafeAreaIsPinnedToItsCorner() =
        assertEquals(IntPoint(10, 110), OverlayGeometry.clamp(IntPoint(400, 400), WindowSize(5000, 5000), bounds))

    @Test fun defaultPositionIsInsideTheSafeAreaNearTheTop() =
        assertEquals(IntPoint(200, 326), OverlayGeometry.defaultPosition(size, bounds))

    @Test fun clampingIsIdempotent() {
        val once = OverlayGeometry.clamp(IntPoint(-50, 4000), size, bounds)
        assertEquals(once, OverlayGeometry.clamp(once, size, bounds))
    }

    // ---------- presets ----------

    @Test fun topPresetSitsAtTheTopOfTheSafeAreaCentered() =
        assertEquals(IntPoint(200, 110), OverlayGeometry.presetPosition(OverlayAnchor.TOP, size, bounds))

    @Test fun bottomPresetSitsAboveTheNavigationArea() =
        assertEquals(IntPoint(200, 1610), OverlayGeometry.presetPosition(OverlayAnchor.BOTTOM, size, bounds))

    @Test fun leftPresetSitsAtTheLeftEdgeVerticallyCentered() =
        assertEquals(IntPoint(10, 860), OverlayGeometry.presetPosition(OverlayAnchor.LEFT, size, bounds))

    @Test fun rightPresetSitsAtTheRightEdgeVerticallyCentered() =
        assertEquals(IntPoint(390, 860), OverlayGeometry.presetPosition(OverlayAnchor.RIGHT, size, bounds))

    @Test fun everyPresetStaysInsideTheSafeAreaEvenForBigWindows() {
        for (a in OverlayAnchor.entries) {
            val p = OverlayGeometry.presetPosition(a, WindowSize(5000, 5000), bounds)
            assertEquals(IntPoint(10, 110), p)
        }
    }

    @Test fun marginConstantIsEightDp() = assertEquals(8, OverlayGeometry.SAFE_MARGIN_DP)
}
