package com.lyricsoverlay.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlaySettingsTest {
    @Test fun defaultsAreTheDocumentedOnes() {
        val d = OverlaySettings.DEFAULT
        assertEquals(85, d.opacityPercent)
        assertEquals(16, d.textSizeSp)
        assertEquals(85, d.widthPercent)
        assertEquals(OverlayMode.MINIMAL, d.mode)
        assertTrue(d.showPrevious)
        assertTrue(d.showNext)
        assertFalse(d.locked)
        assertFalse(d.clickThrough)
        assertNull(d.position)
    }

    @Test fun sanitizedClampsEveryRange() {
        val s = OverlaySettings(opacityPercent = 5, textSizeSp = 99, widthPercent = 1, posX = -10, posY = 999_999).sanitized()
        assertEquals(OverlaySettings.MIN_OPACITY, s.opacityPercent)
        assertEquals(OverlaySettings.MAX_TEXT_SIZE, s.textSizeSp)
        assertEquals(OverlaySettings.MIN_WIDTH, s.widthPercent)
        assertEquals(IntPoint(0, OverlaySettings.MAX_POSITION), s.position)
        assertEquals(OverlaySettings.MAX_OPACITY, OverlaySettings(opacityPercent = 500).sanitized().opacityPercent)
        assertEquals(OverlaySettings.MIN_TEXT_SIZE, OverlaySettings(textSizeSp = -3).sanitized().textSizeSp)
        assertEquals(OverlaySettings.MAX_WIDTH, OverlaySettings(widthPercent = 400).sanitized().widthPercent)
    }

    @Test fun halfAPositionIsDropped() {
        val s = OverlaySettings(posX = 10, posY = null).sanitized()
        assertNull(s.posX)
        assertNull(s.posY)
        assertNull(s.position)
    }

    @Test fun savedSettingsAreRestoredByANewRepository() {
        val prefs = FakePrefs()
        val a = OverlaySettingsRepository(prefs)
        a.update {
            it.copy(opacityPercent = 60, textSizeSp = 22, widthPercent = 70, mode = OverlayMode.COMPACT, showPrevious = false,
                showNext = false, locked = true, clickThrough = true, posX = 120, posY = 340)
        }
        val b = OverlaySettingsRepository(prefs).settings.value
        assertEquals(60, b.opacityPercent)
        assertEquals(22, b.textSizeSp)
        assertEquals(70, b.widthPercent)
        assertEquals(OverlayMode.COMPACT, b.mode)
        assertFalse(b.showPrevious)
        assertFalse(b.showNext)
        assertTrue(b.locked)
        assertTrue(b.clickThrough)
        assertEquals(IntPoint(120, 340), b.position)
    }

    @Test fun emptyStorageGivesDefaults() {
        assertEquals(OverlaySettings.DEFAULT, OverlaySettingsRepository(FakePrefs()).settings.value)
    }

    @Test fun corruptStoredValuesAreClampedOnLoad() {
        val prefs = FakePrefs()
        prefs.ints[OverlaySettingsCodec.K_OPACITY] = -50
        prefs.ints[OverlaySettingsCodec.K_TEXT_SIZE] = 1000
        prefs.ints[OverlaySettingsCodec.K_WIDTH] = 0
        prefs.bools[OverlaySettingsCodec.K_HAS_POS] = true
        prefs.ints[OverlaySettingsCodec.K_POS_X] = -7
        prefs.ints[OverlaySettingsCodec.K_POS_Y] = 5
        val s = OverlaySettingsRepository(prefs).settings.value
        assertEquals(OverlaySettings.MIN_OPACITY, s.opacityPercent)
        assertEquals(OverlaySettings.MAX_TEXT_SIZE, s.textSizeSp)
        assertEquals(OverlaySettings.MIN_WIDTH, s.widthPercent)
        assertEquals(IntPoint(0, 5), s.position)
    }

    @Test fun positionFlagWithoutCoordinatesIsTreatedAsNoPositionWhenFlagIsFalse() {
        val prefs = FakePrefs()
        prefs.ints[OverlaySettingsCodec.K_POS_X] = 50
        prefs.ints[OverlaySettingsCodec.K_POS_Y] = 60
        assertNull(OverlaySettingsRepository(prefs).settings.value.position)
    }

    @Test fun updateWithTheSameValuesDoesNotWriteAgain() {
        val prefs = FakePrefs()
        val repo = OverlaySettingsRepository(prefs)
        repo.update { it.copy(mode = OverlayMode.COMPACT) }
        val writes = prefs.writes
        repo.update { it.copy(mode = OverlayMode.COMPACT) }
        assertEquals(writes, prefs.writes)
    }

    @Test fun updatesAreSanitizedBeforeTheyAreStored() {
        val prefs = FakePrefs()
        val repo = OverlaySettingsRepository(prefs)
        repo.update { it.copy(opacityPercent = 1) }
        assertEquals(OverlaySettings.MIN_OPACITY, repo.settings.value.opacityPercent)
        assertEquals(OverlaySettings.MIN_OPACITY, prefs.ints[OverlaySettingsCodec.K_OPACITY])
    }

    @Test fun resetPositionKeepsEverythingElse() {
        val prefs = FakePrefs()
        val repo = OverlaySettingsRepository(prefs)
        repo.update { it.copy(opacityPercent = 50, posX = 10, posY = 20) }
        repo.resetPosition()
        assertNull(repo.settings.value.position)
        assertEquals(50, repo.settings.value.opacityPercent)
        assertNull(OverlaySettingsRepository(prefs).settings.value.position)
        assertFalse(prefs.ints.containsKey(OverlaySettingsCodec.K_POS_X))
    }

    @Test fun restoreDefaultsResetsEverythingIncludingPosition() {
        val prefs = FakePrefs()
        val repo = OverlaySettingsRepository(prefs)
        repo.update { it.copy(opacityPercent = 50, locked = true, clickThrough = true, mode = OverlayMode.COMPACT, posX = 1, posY = 2) }
        repo.restoreDefaults()
        assertEquals(OverlaySettings.DEFAULT, repo.settings.value)
        assertEquals(OverlaySettings.DEFAULT, OverlaySettingsRepository(prefs).settings.value)
    }

    @Test fun thereIsNoStoredAutoStartFlag() {
        val prefs = FakePrefs()
        OverlaySettingsRepository(prefs).update { it.copy(mode = OverlayMode.COMPACT) }
        val keys = prefs.ints.keys + prefs.bools.keys
        assertTrue(keys.none { it.contains("enabled") || it.contains("autostart") || it.contains("running") })
    }
}
