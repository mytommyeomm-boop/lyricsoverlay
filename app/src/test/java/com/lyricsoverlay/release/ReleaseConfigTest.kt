package com.lyricsoverlay.release

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** V1.0 guards on the project files (they run on the JVM and cannot build or install anything). */
class ReleaseConfigTest {
    private val gradle = File("build.gradle.kts").readText()
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val readme = File("../README.md").readText()

    @Test fun versionIsOneZeroZero() = assertTrue(gradle.contains("versionName = \"1.0.0\""))

    @Test fun versionCodeIsSeven() = assertTrue(gradle.contains("versionCode = 7"))

    @Test fun sdkLevelsAreUnchanged() {
        assertTrue(gradle.contains("minSdk = 26"))
        assertTrue(gradle.contains("targetSdk = 34"))
        assertTrue(gradle.contains("compileSdk = 34"))
    }

    @Test fun noSigningSecretIsHardcoded() {
        assertFalse(Regex("""storePassword\s*=\s*"[^"]+"""").containsMatchIn(gradle))
        assertFalse(Regex("""keyPassword\s*=\s*"[^"]+"""").containsMatchIn(gradle))
        assertTrue(gradle.contains("RELEASE_KEYSTORE_FILE"))
    }

    @Test fun releaseSigningIsOnlyUsedWhenConfigured() = assertTrue(gradle.contains("if (hasReleaseSigning) signingConfig"))

    @Test fun theLauncherIconExistsAndIsReferenced() {
        assertTrue(manifest.contains("android:icon=\"@mipmap/ic_launcher\""))
        assertTrue(manifest.contains("android:roundIcon=\"@mipmap/ic_launcher_round\""))
        for (f in listOf(
            "src/main/res/mipmap-anydpi-v26/ic_launcher.xml",
            "src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml",
            "src/main/res/drawable/ic_launcher_foreground.xml",
            "src/main/res/values/colors.xml",
        )) assertTrue("missing $f", File(f).exists())
    }

    @Test fun noPermissionWasAddedBeyondThoseWithAReason() {
        val declared = Regex("""uses-permission android:name="([^"]+)"""").findAll(manifest).map { it.groupValues[1] }.toSet()
        val allowed = setOf(
            "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.SYSTEM_ALERT_WINDOW", "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE", "android.permission.POST_NOTIFICATIONS",
        )
        assertTrue("unexpected: ${declared - allowed}", allowed.containsAll(declared))
    }

    @Test fun theBackupIsOffSoSettingsAreNotLeakedOrRestoredOddly() = assertTrue(manifest.contains("android:allowBackup=\"false\""))

    @Test fun readmeStatesTheVersionAndTheVerificationStatus() {
        assertTrue(readme.contains("v1.0.0"))
        assertTrue(readme.contains("not verified yet", ignoreCase = true))
    }

    @Test fun ciBuildsTestsAndBothApks() {
        val ci = File("../.github/workflows/android.yml").readText()
        assertTrue(ci.contains(":app:testDebugUnitTest"))
        assertTrue(ci.contains(":app:assembleDebug"))
        assertTrue(ci.contains(":app:assembleRelease"))
    }

    @Test fun signingIsOnlyDetectedWhenAllFourSecretsExist() {
        val ci = File("../.github/workflows/android.yml").readText()
        val line = ci.lines().first { it.trim().startsWith("HAS_SIGNING:") }
        listOf("RELEASE_KEYSTORE_BASE64", "RELEASE_KEYSTORE_PASSWORD", "RELEASE_KEY_ALIAS", "RELEASE_KEY_PASSWORD")
            .forEach { assertTrue("$it missing from HAS_SIGNING", line.contains("secrets.$it != ''")) }
        assertTrue(ci.lines().filter { it.contains("apksigner") }.isNotEmpty())
    }

    @Test fun noKeystoreFileIsCheckedIn() {
        val bad = File("..").walkTopDown().onEnter { it.name != "build" && it.name != ".git" }
            .filter { it.isFile && (it.extension == "jks" || it.extension == "keystore") }.toList()
        assertTrue("keystore in repo: $bad", bad.isEmpty())
    }
}
