package com.lyricsoverlay.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source-level guards for the Phase 3.1 touch-safety rules. They cannot prove runtime behaviour. */
class OverlayPhase31StaticChecksTest {
    private val dir = File("src/main/java/com/lyricsoverlay/overlay")
    private fun src(name: String) = File(dir, name).readText()
    private fun allSources() = dir.listFiles { f -> f.extension == "kt" }!!.map { it.readText() }

    @Test fun theWindowAlphaIsSetFromTheComputedOpacity() =
        assertTrue(src("AndroidOverlayWindowHost.kt").contains("lp.alpha = opacity().windowAlpha"))

    @Test fun theSystemLimitIsReadFromInputManager() {
        val s = src("OverlayOpacity.kt")
        assertTrue(s.contains("maximumObscuringOpacityForTouch"))
        assertTrue(s.contains("InputManager"))
    }

    @Test fun theSystemLimitIsNeverChangedOrBypassed() {
        for (text in allSources()) {
            assertFalse(text.contains("setMaximumObscuringOpacityForTouch"))
            assertFalse(text.contains("setFilterTouchesWhenObscured(false)"))
            assertFalse(text.contains("BLOCK_UNTRUSTED_TOUCHES"))
        }
    }

    @Test fun thePassThroughFlagComesFromOneFunctionUsingNotTouchable() {
        assertTrue(src("OverlayWindow.kt").contains("FLAG_NOT_TOUCHABLE"))
        assertTrue(src("AndroidOverlayWindowHost.kt").contains("OverlayWindowParams.flags(settings.clickThrough)"))
    }

    @Test fun onlyOneOverlayWindowIsEverAdded() {
        val adds = allSources().sumOf { Regex("""wm\.addView\(""").findAll(it).count() }
        assertEquals(1, adds)
        assertEquals(1, OverlayWindowParams.OVERLAY_WINDOWS_PER_APP)
    }

    @Test fun layoutUpdatesAreSkippedWhenNothingChanged() {
        val host = src("AndroidOverlayWindowHost.kt")
        assertTrue(host.contains("if (key == lastPushed) return true"))
    }

    @Test fun settingsEventsAreConflatedBeforeTheyReachWindowManager() {
        val service = src("OverlayService.kt")
        assertTrue(service.contains("OverlayRuntime.settings.settings.collect"))
        assertTrue(service.contains("SETTINGS_APPLY_INTERVAL_MS"))
    }

    @Test fun thePresenterStillUsesNoPolling() {
        val content = src("OverlayContent.kt")
        // the render loop ends (returns) whenever no next line change is due; it only sleeps until that exact moment
        assertTrue(content.contains("nextWakeDelayMs(track, state, now) ?: return"))
    }

    @Test fun theSafeAreaUsesWindowInsets() {
        val service = src("OverlayService.kt")
        assertTrue(service.contains("getInsetsIgnoringVisibility"))
        assertTrue(service.contains("ScreenBounds(w, h, left, top, right, bottom, margin)"))
    }

    @Test fun theNotificationStillOffersAWayBackToInteractiveMode() {
        val service = src("OverlayService.kt")
        assertTrue(service.contains("Make interactive"))
        assertTrue(service.contains("ACTION_TOGGLE_CLICK_THROUGH"))
        assertTrue(service.contains("ACTION_STOP"))
    }

    @Test fun theSettingsScreenExplainsTheOpacityLimit() {
        val ui = src("OverlaySettingsUi.kt")
        assertTrue(ui.contains("touch protection"))
        assertTrue(ui.contains("cannot be turned off"))
        assertTrue(ui.contains("Minimal (recommended for games)"))
    }

    @Test fun minimalIsTheDefaultMode() = assertEquals(OverlayMode.MINIMAL, OverlaySettings.DEFAULT.mode)

    @Test fun noPhase4FeatureWasAdded() {
        // Phase 4 is out of scope: no accessibility service, no screen capture, no extra window types.
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertFalse(manifest.contains("AccessibilityService"))
        assertFalse(manifest.contains("MediaProjection"))
        assertFalse(manifest.contains("TileService"))
    }
}
