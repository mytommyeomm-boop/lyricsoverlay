# Lyrics Overlay – Android (Phase 3: floating lyrics window)

Version 0.3.0-phase3. Phases 1 and 2 (MediaSession detection, LRCLIB lyrics engine, sync) are kept unchanged; Phase 3
adds a real floating window above other apps, a foreground service that owns it, and an overlay settings section.

## VERIFICATION STATUS (read first)
- **Phase 3 is NOT complete.** It is complete only when (1) CI shows green for "Unit tests" and "Build debug APK" and
  (2) the floating window has been tried on a real phone. **Neither has happened.** The environment that produced this
  update has no Gradle, Kotlin compiler, Android SDK or network, so no test was run, no APK was built and the window
  was never drawn on any screen. The new code may contain compile errors; the first CI run will show.
- Phase 1 and 2 were reported by the user as tested on a real device (the Phase 2.2 retry/duration changes included, as
  far as I know). I did not verify that myself.
- Tests: **421 @Test methods in 28 classes**: the 268 of Phase 2.2 are kept untouched, 153 are new (overlay package:
  `OverlayControllerTest` 56, `OverlayContentTest` 33, `OverlayGeometryTest` 17, `OverlayPresenterTest` 14,
  `OverlayStaticChecksTest` 13, `OverlaySettingsTest` 12, `OverlayPermissionTest` 8). Results: **none (never executed)**.
- The overlay tests run on the JVM against a fake window. They prove the rules (no duplicate window, drag clamping,
  persistence, click-through flags, state updates, cleanup, revocation handling). They are NOT proof that Android shows
  or hides a window, that touches pass through, or that the service survives in the background.

## Phase 3: what was built
Package `com.lyricsoverlay.overlay`:
- `AndroidOverlayWindowHost`: the real window. One view added with `WindowManager.addView`, type
  `TYPE_APPLICATION_OVERLAY` (the only non-deprecated overlay type), plain Android views (no Compose) for low cost.
  Dark translucent rounded panel, cyan highlight, shadowed text. Expanded layout: title, artist, previous line,
  CURRENT line (cyan, bold), next line; header buttons: click-through, lock, minimize, close. Minimized: a small pill with
  a music note and the song title; tap to expand. Smooth slide/fade when the line changes (stops on low memory).
- `OverlayService`: owns the window. Reads the EXISTING `MediaTracker.status` and `LyricsEngine.state` flows through
  `OverlayPresenter`. It makes no network request, creates no MediaSession listener and does not touch the lyrics
  engine (`OverlayStaticChecksTest` greps for this).
- `OverlayController`: lifecycle and interaction rules (pure Kotlin, unit-tested). `OverlayPresenter` +
  `OverlayContentBuilder`: turn track + lyrics state into the three visible lines. Lyrics of another song are never shown
  (trackId check); lines come only from the loaded LRC data; before the first timestamp a music note is shown;
  unsynced lyrics are not shown as synced.
- No polling: the presenter recomputes when `MediaTracker`/`LyricsEngine` emit (play, pause, seek and song changes all do)
  and otherwise sleeps exactly until the next line's timestamp. Paused = no wake-ups. The view is only touched when the
  visible text changes.
- `OverlaySettings`/`OverlaySettingsRepository` (SharedPreferences): opacity 30-100%, text size 12-28 sp, width 50-100%
  of the screen (capped at 560 dp), compact mode (header + current line only), show previous/next, lock position,
  click-through, position (restored on next start, clamped to the screen). "Reset position" and "Restore defaults".
  The "on/off" state is deliberately NOT stored: the overlay never starts by itself.
- Settings UI: new "Floating lyrics" card on the main screen (switch, permission help, all settings above).

## Controls
- **Drag**: drag the panel or the pill. The whole window is kept on screen. Position saved when you let go.
- **Minimize / expand**: header button / tap the pill. **Close**: removes the window and stops the service; Spotify keeps playing.
- **Lock**: freezes the position (tapping the pill still expands it).
- **Click-through**: the window ignores all touches so you can use the app/game beneath. Because the window can then not be
  touched, you turn it off from: the notification button "Make interactive" (needs notifications allowed on Android 13+),
  the switch in the app, or by closing the overlay from the notification/app. A toast explains this when you turn it on.

## Android restrictions and decisions (checked against developer.android.com on 2026-11-30)
- **Permission**: `SYSTEM_ALERT_WINDOW` ("Display over other apps") is granted by the user in system settings, never
  automatically. The app checks `Settings.canDrawOverlays()` before every start and shows a button that opens the
  `ACTION_MANAGE_OVERLAY_PERMISSION` screen for this package. Coming back does NOT start the overlay; the user taps the
  switch again. If the permission is revoked while the window is up, Android normally ends the process; in addition the
  service watches the app-op, and every window call is guarded, so the window is removed and the service stops (never a crash).
- **Foreground service**: I could not verify that a plain background service would be kept alive while the overlay is
  shown, so the window is held by a foreground service. Android 14+ requires a declared type. `mediaPlayback` is wrong
  (this app plays no audio), `systemExempted` does not qualify, `dataSync`/`location`/`camera`/`microphone`/
  `mediaProjection` do not describe it. Google's docs say that where no defined type fits, `specialUse` may be declared.
  So the manifest declares `specialUse` + `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE` and the required
  `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`. Consequences: an ongoing notification is shown while the overlay runs; **Google Play
  requires a special-use declaration in Play Console and may reject it**; for sideloaded/debug APKs this does not matter.
- **Start restrictions** (Android 12+, and the Android 15/16 `SYSTEM_ALERT_WINDOW` narrowing): the service is started only
  from the visible settings screen on a tap, which is an allowed context; no receiver, no boot start, `START_NOT_STICKY`.
  If Android still refuses (`ForegroundServiceStartNotAllowedException`), the app shows the error instead of crashing.
  Android 16 foreground-service timeouts apply to `dataSync`/`mediaProcessing`, not to `specialUse`. `targetSdk` stays 34.
- **Touch pass-through (Android 12+)**: touches that go through a `TYPE_APPLICATION_OVERLAY` window flagged
  `FLAG_NOT_TOUCHABLE` are dropped by the system unless the window alpha is <= 0.8. Click-through mode therefore caps the
  window alpha at 0.8 (text and panel look slightly dimmer in that mode). The window is also only as large as its content.
- **Things that cannot be worked around**: some apps/screens hide overlays (apps can request "hide overlay windows",
  banking/secure screens, some games with their own fullscreen rendering, system dialogs such as the permission prompt);
  the overlay is then simply not visible there. Some OEM ROMs kill background apps aggressively or add their own
  restrictions (battery optimisation, "floating window" permissions). Android may show a "app is displaying over other
  apps" notice. Overlays cannot be shown on the lock screen. "Works over YouTube and games" is therefore a goal, not a
  guarantee; it needs the real-device test.

## Installing and using it
1. Get `app-debug.apk` from the CI run (Actions -> latest run -> artifact `lyrics-overlay-debug-apk`), copy it to the phone,
   open it, allow "install unknown apps" for your file manager/browser if asked.
2. Open Lyrics Overlay. Grant **Notification Access** (existing step from Phase 1) so songs are detected.
3. Play a song on Spotify and wait until lyrics show on the main screen.
4. In the **Floating lyrics** card turn on **Show floating lyrics**. First time: tap **Open overlay permission settings**,
   switch on Lyrics Overlay under "Display over other apps", press back, and turn the switch on again.
   (Android 13+: optionally tap **Allow notifications** to get the Close / Click-through buttons.)
5. Switch to another app or game; the window floats above it. Drag, minimize, lock, click-through or close as described.
6. To remove it: the window's X, the switch in the app, or the notification's Close.

## Manual device checklist for Phase 3 (none done yet; ALL of these need a real phone)
1. Switch on without permission -> permission screen opens; after granting and returning, nothing starts until you tap.
2. Switch on with permission -> window appears; switching to Home, YouTube and a game keeps it on top.
3. Lines advance in time with Spotify; pause/resume freezes/continues; seek forward and back; skip songs: old lyrics vanish.
4. Drag to each screen edge (cannot leave the screen), rotate the phone, close and reopen (same position).
5. Minimize -> pill; tap -> expanded. Lock -> cannot drag. Reset position / Restore defaults in the app.
6. Click-through: tap, scroll and play the game beneath the window; confirm touches reach it (Android 12+ alpha rule!);
   turn it off from the notification and from the app.
7. Revoke the permission in system settings while it runs -> window disappears, app does not crash, app shows a message.
8. Close from the window and from the notification; Spotify keeps playing; no notification remains. Reboot: nothing starts.
9. Leave it on for ~30 minutes with the screen on/off: window still there; note battery use. Try with Spotify in the background.

### How to verify (exact steps)
1. Create a GitHub repository and push the CONTENTS of this folder as the repository root, so that
   `.github/workflows/android.yml` is at the root.
2. Open the repository's **Actions** tab, choose **Android CI**, and run it (push triggers it; or **Run workflow**).
3. Open the finished run. Check, in order:
   - step **Unit tests**: green = all tests passed. If red, open the log; `Test summary` (in the run summary page) lists
     the failed test names and counts.
   - step **Build debug APK**: green = it compiles and packages.
   - artifacts at the bottom of the run page: `unit-test-reports` (HTML + XML) and `lyrics-overlay-debug-apk`.
4. If anything is red, send me the log of the failing step and I will fix it.
5. Install `app-debug.apk` on the phone (copy it and open it, or `adb install -r app-debug.apk`) and run the manual
   checklist below. Do not treat the lyrics engine as verified until steps 3 and 5 are done.

Phase 3 expected results, once CI runs: 421 tests, 0 failures, debug APK produced. Anything else means this
update still has a problem; send me the log.

Local build alternative: Android Studio (Koala+, JDK 17) or `gradle :app:testDebugUnitTest :app:assembleDebug` with
Gradle 8.7+ and Android SDK 34. The Gradle wrapper is still INCOMPLETE (only `gradle-wrapper.properties`; no `gradlew`,
`gradlew.bat`, or jar), so `./gradlew` does not work; CI installs Gradle 8.9 itself.

## Bugs found and fixed in 2.1
1. **A stale lookup could delay the next song.** `collectLatest` waits for the cancelled block to finish, and the old
   HTTP call was a blocking call that ignored cancellation, so a hung request could hold up the new song for up to ~18 s.
   Now `UrlConnectionHttpClient.get` is a suspend function; cancelling it calls `disconnect()` on the socket.
2. **HTTP 503 ignored Retry-After** and 429 only understood a number. Now both honour Retry-After as seconds or HTTP-date
   (2.1 clamped it to 1..300 s; 2.2 removed the upper clamp, see below).
3. **No bounded retry.** Now: a Retry-After of at most 8 s is waited and retried once; 502/504 and 503 without
   Retry-After are retried once after 1 s; 500, 4xx and network errors are not retried. Never more than 2 attempts per
   request, and retries count toward the 4-requests-per-song cap. Longer waits make the provider refuse requests until
   the time has passed (no hammering).
4. **Automatic recovery after a long Retry-After.** The controller now shows the error, waits the server's time (if at
   most 120 s) and retries, at most 2 times per lookup; a song change or manual Retry cancels it.
5. **Exact endpoint called with unusable durations.** `/api/get` is used only when album is known and duration is in the
   documented range (2.1 guessed 1..10,800 s, which was wrong; 2.2 fixed it to 1..3600 s); otherwise search is used.
   Durations <= 0 are treated as unknown.
6. **User-Agent had no homepage and no real version.** Now `LyricsOverlay/<versionName> (<project URL>)`, built from
   BuildConfig. The URL comes from `-PprojectUrl=...` or, in CI, `GITHUB_REPOSITORY`. If you build locally without it, the
   header is `LyricsOverlay/<version> (Android)` – set `projectUrl` before publishing the app.
7. **Wrong versions could be accepted.** The cleaning step removed "(Acoustic Version)", "- Live", "- Radio Edit" etc.,
   so an acoustic/live/remix/instrumental record could match the studio song (an instrumental often has the same
   length). Now markers from brackets/dash suffixes of the playing title are compared with the candidate's: live,
   acoustic, remix, instrumental, karaoke, demo, cover, sped, slowed, reverb, nightcore must match exactly; edit, mix,
   extended may differ only if both durations are known and within 2 s.
8. **Thai title with English translation in brackets** ("รักนะ (Love You)") never matched. A bracket in a different
   script than the rest of the title is now treated as a translation and dropped when comparing.
9. **Cache evicted versions of the same song.** Entries were keyed by title+artist only, so playing studio and live
   versions alternately re-fetched every time. Now one file keeps up to 4 versions told apart by duration (+-5 s); "not
   found" is remembered per duration and never blocks another version; a forced refresh finding nothing does not erase an
   earlier find. Old-format files are ignored and deleted.
10. **Synced list stayed scrolled down** after seeking back to before the first line. It now scrolls back to the top.
11. **Position could jump backwards by up to 250 ms** when a seek report was newer than the UI clock. `positionAt` never
    extrapolates backwards now.

## Phase 2.2 changes
1. **Exact-endpoint duration.** `MAX_EXACT_DURATION_SEC` is now **3600** (was 10,800, which LRCLIB would have rejected
   with HTTP 400). `/api/get` is used only when title, artist, album are non-blank and duration is 1..3600 s.
   3601 s and longer, unknown, 0 and negative durations use `/api/search`. No request to `/api/get` can carry another
   duration. HTTP 400 (and any other unexpected 4xx) is a `BAD_RESPONSE` failure, never "lyrics not found", is not
   retried and does not block the provider. Only 404 means not found. Title/artist matching is unchanged.
2. **Retry-After with jitter (429 and 503, one shared code path `serverRequestedWait`).**
   - The full Retry-After is honoured (minimum 1 s). The old 300 s clamp is removed because it could retry earlier than
     the server asked; the only bound is a 30-day sanity limit against overflow.
   - Jitter of 0..30% of the Retry-After is added AFTER the required time (`RetryDelay.withJitter`). The jittered
     total is used for the single inline wait, for the provider block, and for the `retryAfterMs` shown to the
     controller, so a retry never leaves early and nothing waits twice (the spacing throttle does not add a second wait).
   - The jitter source is an injectable constructor parameter (`jitter: () -> Double`, a fraction in 0..1; out-of-range
     or NaN values are clamped), so tests are deterministic.
   - Unchanged: a Retry-After of at most 8 s (judged on the required time, not the jitter) is waited inline and retried
     once; longer ones block the provider with no request until the time has passed; at most 2 attempts per request and
     4 requests per song; 502/504 and 503 without Retry-After retry once after 1 s (no jitter: not a server-requested time).
   - `LyricsController.maxAutoRetryWaitMs` default raised from 120 s to 156 s (120 s + 30% jitter) so a 120 s Retry-After
     is still retried automatically.
3. **Version/CI:** versionName 0.2.2-phase2.2, versionCode 4. Gradle prints a warning if `projectUrl` is not set.

## LRCLIB API compliance review
Checked against the official documentation text at https://lrclib.net/docs (the page itself needs JavaScript; I read
https://lrclib.net/docs.txt) on 2026-11-30. Documentation can change; re-check before publishing.

| Topic | Documentation says | This app |
|---|---|---|
| User-Agent | Required: app name, version and a homepage link or e-mail. | `LyricsOverlay/<version> (<project URL>)` on every request. **Gap:** without `-PprojectUrl` (CI sets it from `GITHUB_REPOSITORY`) the header is `LyricsOverlay/<version> (Android)`, which has no link or e-mail. Set a real URL before releasing. |
| `/api/get` parameters | `track_name`, `artist_name` required; `album_name` optional (recommended); `duration` optional, 1..3600. | Sends all four, only with duration 1..3600; this app additionally requires a known album before using `/api/get` (its own choice, the docs allow omitting it). |
| `/api/search` | `q` or `track_name`; `artist_name`, `album_name` optional; max 20 results, no paging. | Sends `track_name` + `artist_name`; every record is verified by LyricsMatcher. |
| Status handling | 400 ValidationError, 401 (app-id/key errors), 404 TrackNotFound, 429 RateLimitExceeded, 500 UnknownError, 503 ServerOverloaded. | 404 = not found; 429/503 = Retry-After handling; 500 and other 5xx = SERVER failure; 400/401/other 4xx = BAD_RESPONSE failure; network errors = NETWORK failure. |
| Rate limiting | ~90 req/min per IP for an identified client; stricter for unidentified; limits may change. Honour Retry-After, add jitter (e.g. up to 30%). | See change 2. Minimum 500 ms between requests, max 4 per song. |
| Retry-After | Documented as a number of seconds. | Seconds are parsed; an HTTP-date is also accepted (standard HTTP, not mentioned in the LRCLIB docs). |
| JSON parsing | Check status and Content-Type before assuming JSON; edge responses and some 400s are not JSON. | Bodies are parsed only for 2xx; a body that is not valid JSON becomes a BAD_RESPONSE failure. Content-Type is not inspected (the HTTP layer does not expose it). Unknown extra fields (`id`, `name`, `hasWordSync`, `lyricsfile`) are ignored; null lyrics are handled. |
| Not used | `/api/get/{id}`, `/api/v2/search` (beta), publish/flag, `Lrclib-App-Id` registration. | Not used. Registering the app would raise the rate limit but is not needed. |

## What was reviewed and found OK (by reading, not by running)
- Playback position -> active line: `LyricsSync` (binary search on timestamp <= position); pause/resume/seek come from
  Phase 1's position reports. Highlight refresh is 4x/second, so up to ~250 ms lag.
- No invented timestamps: lines come only from provider LRC text; `[offset:]` is ignored on purpose; LRC text with no
  usable line is treated as plain; plain lyrics show a "Not synced" banner and nothing is highlighted; if the player
  gives no position, lyrics are shown without highlighting and the UI says so.
- No stale lyrics: states carry `trackId`, new song cancels the lookup, UI refuses lyrics with another `trackId`.
- Late metadata: 600 ms settle delay; a finished result for the same song/title/artist is kept.
- Offline: error + Retry; automatic retry when connectivity returns (only for NETWORK failures); failures never cached.

## Matching rules (unchanged thresholds)
Title similarity >= 0.85, artist similarity >= 0.7, duration within 5 s when both known, matching version markers
(see 7). Thresholds are my own choice and were NOT weakened; they are not validated on real songs. A candidate that
fails is dropped, so "Lyrics not found" is preferred over wrong lyrics.

## Configuration
No API key (LRCLIB is keyless). Permissions: INTERNET, ACCESS_NETWORK_STATE, SYSTEM_ALERT_WINDOW, FOREGROUND_SERVICE, FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS (optional). I did not read LRCLIB's terms directly;
lyrics belong to their rights holders. The app only displays them and caches them in the app cache dir (up to 200 songs).
Check LRCLIB's terms before publishing.

## Manual test checklist (none done yet)
1. Spotify song -> "Searching" -> lyrics + source line (check the "matched ..." footer is the same song).
2. Switch songs quickly several times -> only the last song's lyrics appear, never an earlier song's.
3. Pause/resume -> highlight freezes/continues. 4. Seek forward/backward (also back to 0:00) -> highlight and scroll follow.
5. Missing lyrics -> "Lyrics not found" + Retry. 6. Airplane mode + new song -> network error; disable -> loads by itself.
7. Provider errors (429/503/garbage) cannot be forced on a phone; they are covered only by unit tests.
8. Songs titled "... (Live)", "... - Radio Edit", "... (Acoustic)" must never show the studio version's lyrics.
9. Thai songs: note which show lyrics and which say not found.

## Remaining limitations
- Only LRCLIB; coverage and timing depend on its community data. Transliterated/other-language titles are not matched.
- Heuristic matching; "Remastered" is treated as the same recording; version markers only catch the words listed above.
- If the playing track has no duration, version differences that need the duration check cannot be ruled out.
- Spotify ads are searched like songs and normally end in "not found".
- No manual offset, .lrc import or pasted lyrics. Highlight lag up to ~250 ms.
- Debug-signed APK; no launcher icon; Gradle wrapper incomplete (CI works around it).
- Phase 2.2: not compiled, not tested, not built (see VERIFICATION STATUS). Jitter and Retry-After behaviour was never
  seen against the live server. The 500 ms request spacing allows up to 120 requests/min if a user skips songs
  continuously, above the ~90/min documented for identified clients; the 429 handling then applies. A very long
  Retry-After (up to 30 days) blocks lyrics lookups until the app process restarts or the time passes.
- Phase 3: not compiled, not tested, not built, never shown on a device (see VERIFICATION STATUS). Foreground-service
  survival, overlay-over-games/YouTube, touch pass-through and the vector icons are unverified. `specialUse` needs a Play
  Console declaration if ever published. In click-through mode the window cannot be touched at all (by design) and its
  alpha is capped at 0.8. Lyrics lines are not word-synced, long lines wrap to at most 3 lines (2 in compact mode).
  Only one overlay window exists; there is no per-app hiding, no tablet-specific layout and no accessibility actions.
