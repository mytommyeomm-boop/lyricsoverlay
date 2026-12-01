package com.lyricsoverlay.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Static checks on the shipped manifest and sources. They guard the rules from the Phase 3 brief (foreground-service
 * type, no boot start, no second MediaSession listener, no second lyrics API). They cannot prove runtime behaviour.
 */
class OverlayStaticChecksTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"
    private val manifestFile = File("src/main/AndroidManifest.xml")
    private val overlayDir = File("src/main/java/com/lyricsoverlay/overlay")

    private val manifest by lazy {
        assertTrue("manifest not found at ${manifestFile.absolutePath}", manifestFile.exists())
        val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        f.newDocumentBuilder().parse(manifestFile).documentElement
    }

    private fun elements(tag: String): List<Element> {
        val list = manifest.getElementsByTagName(tag)
        return (0 until list.length).map { list.item(it) as Element }
    }

    private fun Element.attr(name: String) = getAttributeNS(androidNs, name)

    private val permissions get() = elements("uses-permission").map { it.attr("name") }
    private val overlayService get() = elements("service").first { it.attr("name").endsWith("OverlayService") }

    @Test fun theOverlayPermissionIsDeclared() =
        assertTrue("android.permission.SYSTEM_ALERT_WINDOW" in permissions)

    @Test fun theOverlayServiceDeclaresTheSpecialUseForegroundServiceType() {
        assertEquals("specialUse", overlayService.attr("foregroundServiceType"))
        assertTrue("android.permission.FOREGROUND_SERVICE" in permissions)
        assertTrue("android.permission.FOREGROUND_SERVICE_SPECIAL_USE" in permissions)
    }

    @Test fun specialUseHasAnExplanatoryPropertyForTheSubtype() {
        val props = overlayService.getElementsByTagName("property")
        val found = (0 until props.length).map { props.item(it) as Element }
            .firstOrNull { it.attr("name") == "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" }
        assertNotNull(found)
        assertTrue(found!!.attr("value").isNotBlank())
    }

    @Test fun noInappropriateForegroundServiceTypeIsDeclared() {
        val text = manifestFile.readText()
        listOf("mediaPlayback", "systemExempted", "dataSync", "location", "camera", "microphone", "mediaProjection")
            .forEach { assertFalse("manifest must not mention $it", text.contains(it)) }
        assertFalse("android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" in permissions)
        assertFalse("android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED" in permissions)
    }

    @Test fun theOverlayServiceIsNotExported() =
        assertEquals("false", overlayService.attr("exported"))

    @Test fun nothingStartsTheOverlayAtBoot() {
        assertFalse("android.permission.RECEIVE_BOOT_COMPLETED" in permissions)
        assertTrue("no <receiver> may exist", elements("receiver").isEmpty())
        assertFalse(manifestFile.readText().contains("BOOT_COMPLETED"))
    }

    @Test fun onlyTheExistingNotificationListenerAndTheOverlayServiceExist() {
        val names = elements("service").map { it.attr("name") }.sorted()
        assertEquals(listOf(".media.MediaListenerService", ".overlay.OverlayService"), names)
    }

    @Test fun serviceSourceIsNotStickyAndDoesNotRestartItself() {
        val src = File(overlayDir, "OverlayService.kt").readText()
        assertTrue(src.contains("START_NOT_STICKY"))
        assertFalse(src.contains("START_STICKY"))
        assertFalse(src.contains("START_REDELIVER_INTENT"))
    }

    private fun overlaySources() = overlayDir.listFiles { f -> f.extension == "kt" }!!.map { it.name to it.readText() }

    @Test fun overlayCodeCreatesNoSecondMediaListenerOrLyricsApiClient() {
        val forbidden = listOf(
            "HttpClient", "LrclibProvider", "HttpURLConnection", "OkHttp", "MediaSessionManager",
            "addOnActiveSessionsChangedListener", "MediaController", "NotificationListenerService",
        )
        for ((name, text) in overlaySources()) {
            forbidden.forEach { assertFalse("$name must not use $it", text.contains(it)) }
        }
    }

    @Test fun overlayCodeReadsTheExistingStateFlows() {
        val service = File(overlayDir, "OverlayService.kt").readText()
        assertTrue(service.contains("MediaTracker.status"))
        assertTrue(service.contains("LyricsEngine.state"))
    }

    @Test fun noDeprecatedOverlayWindowTypeIsUsedAnywhere() {
        val deprecated = listOf("TYPE_PHONE", "TYPE_SYSTEM_ALERT", "TYPE_SYSTEM_OVERLAY", "TYPE_PRIORITY_PHONE", "TYPE_TOAST")
        for ((name, text) in overlaySources()) {
            val code = text.lines().filter { !it.trimStart().startsWith("//") && !it.trimStart().startsWith("*") }.joinToString("\n")
            deprecated.forEach { assertFalse("$name uses $it", code.contains(it)) }
        }
        assertTrue(File(overlayDir, "OverlayWindow.kt").readText().contains("TYPE_APPLICATION_OVERLAY"))
    }

    @Test fun overlayWindowIsAddedThroughWindowManagerNotFaked() {
        val host = File(overlayDir, "AndroidOverlayWindowHost.kt").readText()
        assertTrue(host.contains("wm.addView("))
        assertTrue(host.contains("removeViewImmediate"))
        assertTrue(host.contains("OverlayWindowParams.WINDOW_TYPE"))
    }

    @Test fun overlayStartsOnlyFromTheLauncherWhichChecksThePermission() {
        val sources = overlaySources().filter { it.first != "OverlayRuntime.kt" && it.first != "OverlayService.kt" }
        for ((name, text) in sources) {
            assertFalse("$name must not start the service itself", text.contains("startForegroundService(") || text.contains(".startService("))
        }
    }

}
