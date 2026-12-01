plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Project homepage for the LRCLIB User-Agent. Set it with -PprojectUrl=https://... (or in gradle.properties);
// GitHub Actions fills it from GITHUB_REPOSITORY. If neither is set, the User-Agent has no homepage.
val projectUrl: String = (project.findProperty("projectUrl") as String?)
    ?: System.getenv("GITHUB_REPOSITORY")?.let { "https://github.com/$it" }
    ?: ""

if (projectUrl.isEmpty()) {
    // LRCLIB asks clients to identify themselves with name, version and a homepage link or email.
    logger.warn("WARNING: projectUrl is not set; the LRCLIB User-Agent will have no homepage link. Use -PprojectUrl=https://...")
}

// Release signing is optional: set these environment variables (CI secrets) or -P properties. Without them the
// release build is produced UNSIGNED (not installable) and only the debug APK is a usable artifact.
fun signingValue(env: String, prop: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: (project.findProperty(prop) as String?)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("RELEASE_KEYSTORE_FILE", "releaseKeystoreFile")
val releaseStorePassword = signingValue("RELEASE_KEYSTORE_PASSWORD", "releaseKeystorePassword")
val releaseKeyAlias = signingValue("RELEASE_KEY_ALIAS", "releaseKeyAlias")
val releaseKeyPassword = signingValue("RELEASE_KEY_PASSWORD", "releaseKeyPassword")
val hasReleaseSigning = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).all { it != null } &&
    file(releaseStoreFile!!).exists()

android {
    namespace = "com.lyricsoverlay"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.lyricsoverlay"
        minSdk = 26
        targetSdk = 34
        versionCode = 7
        versionName = "1.0.0"
        buildConfigField("String", "PROJECT_URL", "\"$projectUrl\"")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false // R8 is not enabled: it could not be verified in this release
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    testImplementation("junit:junit:4.13.2")
    // android.jar stubs org.json for unit tests; this is the real implementation
    testImplementation("org.json:json:20240303")
}
