# Lyrics Overlay v1.0.0

Floating, synchronized lyrics for the song playing on your Android phone: a small window above other apps and games.
It reads the current song from the media session of Spotify (YouTube / YouTube Music are detected too), fetches
time-synced lyrics from [LRCLIB](https://lrclib.net), and shows the current line in a window you can drag, minimize,
lock or make click-through so you can keep playing.

## Status of this release (read first)
V1.0.0 is **not verified yet**. The environment that prepared it had no Gradle, Kotlin compiler, Android SDK or network,
so **no unit test was run, no APK was built and nothing was tried on a phone in this step**. The project is set up so
GitHub Actions does all of it: push to GitHub, open the *Actions* tab, run **Android CI**. A green run (unit tests,
debug APK, release build) plus a real-device check is what makes 1.0.0 verified. Earlier phases were reported by their
owner as tested on a real device. See `docs/DEVELOPMENT_NOTES.md` for the full history.

## Features
- Automatic song detection (title, artist, playback position, pause / resume / seek) with no polling.
- LRCLIB lyrics with careful matching, local cache, offline recovery and retry rules that follow the LRCLIB API docs.
- Floating window with three modes: **Minimal** (current line, recommended for games), **Compact**, **Full**.
- Drag, lock position, minimize to a pill, position presets (top/bottom/left/right), safe margins around system bars.
- **Click-through** for gaming: touches pass to the app below. Android limits the window opacity while it is on
  (about 79% by default); the app reads the system limit and explains it in settings.
- Always a way back: the in-app switch and the notification buttons ("Make interactive", "Close").
- Settings are saved locally and survive app restarts and updates. Nothing starts at boot or without your tap.

## Install
1. Get `app-debug.apk` from the CI run (Actions -> latest run -> artifact **lyrics-overlay-debug-apk**), or
   `app-release.apk` (artifact **lyrics-overlay-release-apk**) if release signing is configured.
2. Copy it to the phone, open it and allow installing from that source. Requires Android 8.0 (API 26) or newer.
3. Open **Lyrics Overlay** and grant **Notification Access** (needed to read the media session).
4. Play a song on Spotify. Lyrics appear in the app.
5. In **Floating lyrics** turn on *Show floating lyrics*. First time: open the overlay permission screen, enable
   *Display over other apps* for Lyrics Overlay, come back and turn the switch on again.
   Optional (Android 13+): allow notifications to get the Close / Click-through buttons.

## Using it
- Minimal / Compact: tap the window to show its buttons for 5 seconds; Full always shows them.
- Click-through: turn on in the window buttons or settings; turn off with the notification button or in the app.
- Close: window button, in-app switch or notification. Spotify keeps playing.

## Build
CI (`.github/workflows/android.yml`) runs `:app:testDebugUnitTest`, `:app:assembleDebug` and `:app:assembleRelease`.
Locally: JDK 17, Android SDK 34, Gradle 8.9 (no wrapper jar is included):
`gradle :app:testDebugUnitTest :app:assembleDebug`. APKs: `app/build/outputs/apk/debug/app-debug.apk`.

### Release signing (optional)
Without a keystore the release APK is **unsigned and cannot be installed**; use the debug APK. To sign in CI add
repository secrets `RELEASE_KEYSTORE_BASE64` (base64 of your .jks), `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`,
`RELEASE_KEY_PASSWORD`. Locally set the matching `RELEASE_KEYSTORE_FILE` etc. environment variables. Never commit a keystore.

## Known limitations
- Android may hide overlays on some screens/games, and some ROMs kill background apps; verify on your device and game.
- Foreground service type is `specialUse` (no standard type fits); publishing on Google Play would need a Play Console
  declaration and a newer `targetSdk` (34 here). Not needed for sideloading.
- Lyrics only come from LRCLIB; songs without synced lyrics are shown as "not synced" and not highlighted.
- R8/minification is off. YouTube only exposes a media session in the background or PiP.
