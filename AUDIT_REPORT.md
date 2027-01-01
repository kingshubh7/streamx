# StreamX (`com.antigem.streamx` v1.6) — Full Code & Security Audit

- **Source APK:** `/data/user/0/ai.antigem/files/home/streamx.apk` (`20,525,970` bytes, `versionCode: 7`, `versionName: 1.6`)
- **Backup:** `orig/streamx.apk`
- **SDK:** `minSdk 24`, `targetSdk 34`, `compileSdk 35`
- **Native ABI:** `arm64-v8a` only (`libvlc.so`, `libvlcjni.so`, `libc++_shared.so`)
- **Signing:** V3.0 (`CN=StreamX, OU=Mobile, O=User, L=NA, ST=NA, C=IN`)
- **Decompiled App Code:** `8` Java files (+ `R.java`, `8,837` lines via `jadx`), `166` smali classes in `com/antigem/streamx`, `assets/hub.html` (`3,261` lines), `assets/offline.html` (`144` lines)

> **Verification note:** All non-trivial findings below were cross-checked directly against `apktool_out/smali/` and `assets/hub.html` to eliminate `jadx` decompiler artifacts (e.g., `IptvHelper.getXtreamStreams()` duplicate `put()`, `LocalMediaScanner.getOrCreateThumbnail()` return value, `NativeSourcesHelper.queryFreeTv()` filter/hasMore, `MainActivity.checkServerStatus()` nested catch, and `MainActivity.refreshIptvSource()` emit were verified as `jadx` artifacts and excluded).

---

## Executive Summary

StreamX is a LibVLC-powered Android media hub combining a WebView UI (`assets/hub.html`), IPTV (M3U / Xtream Codes), Internet Archive movie search, Jellyfin client, local video/audio MediaStore scanners, an in-app OTT/music WebView (`MusicWebActivity`), and a native LibVLC player (`PlayerActivity`) with PiP, Chromecast discovery, EQ, gestures, and playlist queue.

Auditing all app Java classes, smali edge cases, `AndroidManifest.xml`, `hub.html`, and `offline.html` uncovered **25 grouped issues** across **Security**, **Crashes & Playback**, **Networking & Storage**, **Performance**, and **UI/UX**.

---

## 1. Security & Privacy Findings

### [S1] `AndroidBridge` Exposed to Arbitrary User-Configured Server URL + Prefix Bypass
- **File:** `MainActivity.java` (`onCreate`, `shouldOverrideUrlLoading`, `loadConfiguredServer`)
- **Severity:** Critical
- **Issue:**
  - `this.web.addJavascriptInterface(new AndroidBridge(), "AndroidBridge")` stays attached when navigating from `file:///android_asset/hub.html` to the external/local server URL in `loadConfiguredServer()` (with `usesCleartextTraffic="true"` and `setAllowFileAccess(true)`).
  - `shouldOverrideUrlLoading()` checks `url.startsWith(getSavedServerUrl())`, which allows prefix bypasses (e.g., if server URL is `http://example.com`, `http://example.com.evil.example/` passes).
  - Any compromised page, redirect, or MITM on the server URL gets full access to `AndroidBridge` — reading all IPTV/Xtream credentials (`getIptvSources()`), Jellyfin metadata (`getJellyfinStatus()`), local video/audio lists, overwriting the clipboard, opening arbitrary intents, or invoking `openMusicWeb()`.
- **Fix:** Validate origin by parsed `scheme + host + port` (never `startsWith`), remove or restrict `AndroidBridge` (or disable `setAllowFileAccess(false)` and gate sensitive methods to trusted local hub pages only), and isolate the Telegram server into a separate WebView/bridge surface with only `playNative*`.

### [S2] Unvalidated URL Loaded in `MusicWebActivity` (`file://` Exposure on API 24–29)
- **File:** `MusicWebActivity.java` (`onCreate`, `shouldOverrideUrlLoading`), `MainActivity.java` (`AndroidBridge.openMusicWeb`)
- **Severity:** High
- **Issue:**
  - `MusicWebActivity` loads `intent.getStringExtra("url")` directly into `webView.loadUrl(this.homeUrl)` with JS enabled and **no scheme allowlist** (`http`/`https` only). On API 24–29 (`minSdk 24`), `WebSettings.setAllowFileAccess(true)` is the default.
  - Because `AndroidBridge.openMusicWeb()` passes the JS string verbatim, untrusted JS (via `[S1]` or `[S5]`) can load `file://`, `content://`, or `javascript:` URLs in `MusicWebActivity`.
  - In `shouldOverrideUrlLoading()`, `intent://` fallback checks `queryParameter.startsWith("http")`, matching non-HTTP schemes such as `httpfoo://`.
- **Fix:** Explicitly call `settings.setAllowFileAccess(false)` and `settings.setAllowContentAccess(false)`, validate `scheme` is `http` or `https` before `loadUrl()` and fallback redirects, and enforce strict HTTPS for known OTT services.

### [S3] Plaintext Xtream Passwords & Jellyfin Tokens at Rest (+ Query-String Token Leak)
- **Files:** `IptvHelper.java`, `NativeSourcesHelper.java`, `PlaybackStore.java`
- **Severity:** High
- **Issue:**
  - Xtream `username` and `password` are stored in plaintext in `SharedPreferences("streamx_store_v1")` and returned verbatim to WebView JS via `getHubSnapshot()` and `getIptvSources()`.
  - Jellyfin `accessToken` is stored in plaintext in `SharedPreferences("streamx_jellyfin")`, and embedded directly in `poster` / `streamUrl` query strings (`?api_key=...`). Those tokenized URLs then get saved into plaintext `continue_watching` and `stream_items` history in `PlaybackStore`.
  - `AndroidManifest.xml` enables `android:usesCleartextTraffic="true"` globally, sending Xtream credentials, Jellyfin passwords/tokens, and Telegram `x-access-token` headers in cleartext over HTTP.
- **Fix:** Seal credentials/tokens using Android Keystore (AES-GCM), redact passwords/tokens from `getHubSnapshot()` when not required by UI, avoid embedding `api_key` in persisted history URLs (prefer header injection or ephemeral URLs), and restrict cleartext traffic via `network_security_config.xml` (localhost/LAN only if needed).

### [S4] `DOM XSS` in Inline `onclick` Handlers in `hub.html`
- **File:** `assets/hub.html` (`renderSeriesModalBody`, `renderJfLibs`)
- **Severity:** High
- **Issue:**
  - `setSeriesSeason('${esc(s.season)}')` and `selectJfLib('${esc(l.id)}')` interpolate server-controlled values into single-quoted JS string literals inside HTML `onclick="..."` attributes.
  - Because the HTML parser decodes `&#39;` back into `'` **before** JS evaluates the `onclick` attribute, a malicious Xtream season key or Jellyfin library ID containing `'` breaks out of the JS string and executes arbitrary JS inside a WebView with full `AndroidBridge` access.
- **Fix:** Replace inline string interpolation with `data-*` attributes + `addEventListener` (or pass array indices like `selectJfLibByIdx(${idx})`).

### [S5] `MusicWebActivity` Auto-Grants `PROTECTED_MEDIA_ID` to Any Origin
- **File:** `MusicWebActivity.java` (`onPermissionRequest`)
- **Severity:** Low
- **Issue:** `onPermissionRequest()` grants `android.webkit.resource.PROTECTED_MEDIA_ID` regardless of the requesting origin (including arbitrary sites opened via "Open Any Streaming Site In-App" or HTTP pages).
- **Fix:** Only grant `PROTECTED_MEDIA_ID` for HTTPS origins (or a trusted allowlist).

---

## 2. Crash, Playback & Android Platform Bugs

### [C1] `PlayerActivity.openTelegramExtrasPicker()` — NullPointerException on Empty HTTP Error Body
- **File:** `PlayerActivity.java` (`PlayerActivity$58`)
- **Severity:** High
- **Issue:** When `responseCode >= 400`, the code passes `httpURLConnection.getErrorStream()` directly into `new InputStreamReader(...)` with no null check. If the server returns an empty 401/404/500 body, `getErrorStream()` returns `null` and throws `NullPointerException`.
- **Fix:** Null-check `errorStream` (falling back to empty body / `"HTTP " + responseCode`), and close streams + `disconnect()` in `finally`.

### [C2] `PlayerActivity.downloadAndAttachTelegramSubtitle()` — Missing Auth Token & HTTP Status Check
- **File:** `PlayerActivity.java` (`PlayerActivity$60`)
- **Severity:** High
- **Issue:** Unlike `openTelegramExtrasPicker()`, `downloadAndAttachTelegramSubtitle()` never attaches the `x-access-token` header and never checks `getResponseCode()`. A 401/403/404 HTML error response is saved to cache as `.srt` and handed to VLC `addSlave()`, failing silently or producing garbage subtitles.
- **Fix:** Send `x-access-token` when `authToken` is non-empty, verify HTTP `200..299`, cap download size, and close streams/`disconnect()` in `finally`.

### [C3] Missing Foreground `mediaPlayback` Service for Background Play
- **Files:** `AndroidManifest.xml`, `PlayerActivity.java`
- **Severity:** High
- **Issue:** `AndroidManifest.xml` declares `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, but **no `<service>` is declared or implemented**. Background audio relies solely on keeping `PlayerActivity` alive after `moveTaskToBack(true)`, so Android 12–14 aggressively kills playback shortly after leaving the app or locking the screen.
- **Fix:** Move active `LibVLC`/`MediaPlayer`/`MediaSession` ownership (or attach a lightweight bound `MediaPlaybackService` with `foregroundServiceType="mediaPlayback"`) and post/stop the foreground notification properly.

### [C4] `POST_NOTIFICATIONS` Never Requested at Runtime (Android 13+)
- **Files:** `AndroidManifest.xml`, `MainActivity.java`, `PlayerActivity.java`
- **Severity:** High
- **Issue:** `targetSdkVersion` is `34` and `POST_NOTIFICATIONS` is declared, yet neither activity ever requests `android.permission.POST_NOTIFICATIONS` at runtime. On Android 13+, `updateMediaNotification()` silently fails to show the media controls / Dynamic Island pill notification.
- **Fix:** Check and request `POST_NOTIFICATIONS` on API 33+ when starting playback (or from Settings/first launch).

### [C5] Double-Tap Center Play/Pause HUD Shows Inverted / Racey State
- **File:** `PlayerActivity.java` (`handlePlayerTouch`, verified in `PlayerActivity.smali` lines 717–738)
- **Severity:** Medium
- **Issue:** Right after calling `togglePlayPause()`, it calls `mediaPlayer.isPlaying()` and displays `"❚❚ Paused"` when `true` and `"▶ Playing"` when `false`. Because `togglePlayPause()` can either update synchronously or asynchronously inside LibVLC, the HUD shows the wrong state when `isPlaying()` already reflects the toggle.
- **Fix:** Have `togglePlayPause()` return the intended target state (`boolean nowPlaying`) and display `"▶ Playing"` / `"❚❚ Paused"` deterministically.

### [C6] Missing `READ_MEDIA_VISUAL_USER_SELECTED` for Android 14 Partial Media Access
- **Files:** `AndroidManifest.xml`, `MainActivity.java`
- **Severity:** Medium
- **Issue:** On Android 14 (`targetSdk 34`), if a user chooses **"Select photos and videos"**, `READ_MEDIA_VIDEO` remains denied while `READ_MEDIA_VISUAL_USER_SELECTED` is granted. Because StreamX neither declares nor checks it, local video scanning stays locked out unless the user grants full access.
- **Fix:** Declare `READ_MEDIA_VISUAL_USER_SELECTED` and accept it in `hasVideoPermission()` (with a note explaining partial access).

### [C7] `PlayerActivity.installCrashCapture()` Clobbers Default Handler & Force-Kills Process
- **File:** `PlayerActivity.java` (`installCrashCapture`)
- **Severity:** Medium
- **Issue:** Every `PlayerActivity.onCreate()` replaces the global `Thread.setDefaultUncaughtExceptionHandler` without chaining to the prior handler, and invokes `Process.killProcess()` + `System.exit(1)`. Crashes in `MainActivity` or `MusicWebActivity` before opening the player aren't captured either.
- **Fix:** Install once in an `Application` subclass (or guard with a static flag) and chain safely to the previous handler.

### [C8] `MediaSession` Actions & Notification Intent Lifecycle Gaps
- **Files:** `PlayerActivity.java`, `AndroidManifest.xml`
- **Severity:** Medium
- **Issue:**
  - `setActions(550L)` (`PAUSE | PLAY | SKIP_TO_NEXT | PLAY_PAUSE`) omits `ACTION_SKIP_TO_PREVIOUS` (`16`), `ACTION_SEEK_TO` (`256`), and `ACTION_STOP` (`1`), and those `MediaSession.Callback` methods are missing.
  - `PlayerActivity` uses `FLAG_ACTIVITY_CLEAR_TOP | FLAG_ACTIVITY_SINGLE_TOP` in its notification `PendingIntent`, but has no `onNewIntent()` override.
  - `onStop()` sets `this.resumeTimeMs = this.mediaPlayer.getTime()` without verifying `> 0`, which can wipe a previously saved position if `getTime()` returns `-1` or `0`.
  - `wasPlayingBeforePause` is written in `onPause()` and never read.
  - `openAudioMenu()` / `openSubtitleMenu()` don't call `scheduleAutoHide()` when cancelled/dismissed.
- **Fix:** Add missing `MediaSession` actions/callbacks, guard `resumeTimeMs` with `if (t > 0)`, add `onCancelListener` to audio/subtitle dialogs, and remove dead `wasPlayingBeforePause` (or restore play state appropriately).

---

## 3. Networking, IPTV, Jellyfin & Storage Bugs

### [N1] Unencoded Xtream Credentials in Playback URL Paths
- **File:** `IptvHelper.java` (`getXtreamStreams`, `getXtreamSeriesInfo`)
- **Severity:** High
- **Issue:** While `xtreamApiUrl()` URL-encodes `username` and `password` in query parameters, stream playback URLs concatenate them raw into `/live/{user}/{pass}/{id}.m3u8`, `/movie/...`, and `/series/...`. Passwords or usernames containing `@`, `/`, `?`, `#`, `%`, or spaces produce broken URLs.
- **Fix:** Encode each path segment with `Uri.encode()` / `URLEncoder.encode(...).replace("+", "%20")`.

### [N2] Missing `finally` Resource Cleanup & Silent 40 MB Truncation
- **Files:** `IptvHelper.java` (`httpGet`, `saveRawM3u`, `readFileText`, `parseAndSaveM3u`), `NativeSourcesHelper.java` (`jfHttp`, `readFile`, `writeFile`), `MainActivity.java` (`onActivityResult` `REQ_PICK_M3U`)
- **Severity:** Medium
- **Issue:**
  - `HttpURLConnection.disconnect()` and input/output streams/writers are not inside `finally` / try-with-resources — any network or I/O exception leaks sockets/file descriptors.
  - `httpGet()` and `REQ_PICK_M3U` silently break at `41,943,040` bytes (40 MB), returning truncated/corrupt M3U playlists or invalid JSON without reporting an error.
  - `httpGet()` follows cross-scheme redirects (`https://` → `http://`) without warning/check.
  - `jfHttp()` has no response byte cap (large server response can cause `OutOfMemoryError`).
- **Fix:** Use try-with-resources / `finally` everywhere, throw a clear error when hitting size limits, enforce response caps in `jfHttp()`, and reject `https` → `http` downgrade redirects.

### [N3] Hardcoded Shared Jellyfin `DeviceId`
- **File:** `NativeSourcesHelper.java` (`JF_AUTH_HEADER`)
- **Severity:** Medium
- **Issue:** `DeviceId="streamx-android-v1"` is hardcoded identically across every device/install. Using StreamX on two phones against the same Jellyfin server causes session/token collisions and unexpected logouts.
- **Fix:** Generate and persist a random UUID `DeviceId` per installation in `SharedPreferences`.

### [N4] `PlaybackStore.saveStreamItem()` Wipes Custom Headers on Empty String
- **File:** `PlaybackStore.java` (`saveStreamItem`)
- **Severity:** Medium
- **Issue:** `if (str3 != null) obj.put("userAgent", str3.trim())` and same for `referer`. Replaying a saved URL from a path that passes `""` (instead of existing header values) silently overwrites and erases the saved `userAgent` and `referer`.
- **Fix:** Only overwrite `userAgent` / `referer` when non-empty (or add an explicit clear flag when editing).

---

## 4. Performance & Lifecycle Bugs

### [P1] N+1 `SharedPreferences` JSON Parsing in `LocalMediaScanner.scanVideos()`
- **Files:** `LocalMediaScanner.java` (`scanVideos`), `PlaybackStore.java` (`getSavedPositionMs`)
- **Severity:** High (on large video libraries)
- **Issue:** Inside the `MediaStore` cursor loop, `scanVideos()` calls `PlaybackStore.getSavedPositionMs(context, string5)` for **every video**. That method reads the full `continue_watching` JSON string from `SharedPreferences` and constructs a new `JSONArray` on every iteration (e.g., 1,000 videos = 1,000 full JSON parses!). Worse, `hub.html`'s `__onHubResume` re-runs `scanLocal()` whenever returning to the Videos tab.
- **Fix:** Load `continue_watching` once into a `HashMap<String, Long>` before the cursor loop (O(N) single parse).

### [P2] Unbounded Raw Thread Spawning (`36+` `new Thread().start()`)
- **File:** `MainActivity.java` (`AndroidBridge`, `onActivityResult`)
- **Severity:** Medium
- **Issue:** Every bridge call (IPTV query, Jellyfin call, Archive search, local scan, server check) spawns an unmanaged raw `Thread` holding an implicit reference to `MainActivity`, with no pooling, cancellation, or shutdown on `onDestroy()`.
- **Fix:** Use a shared bounded `ExecutorService` (and cancel/ignore callbacks when `isDestroyed()` / `isFinishing()`).

### [P3] `LocalMediaScanner.scanAudio()` Uses Deprecated `_data` Column
- **File:** `LocalMediaScanner.java` (`scanAudio`)
- **Severity:** Low
- **Issue:** `_data` is deprecated on Android 10+ (Scoped Storage) for deriving folder names. Prefer `BUCKET_DISPLAY_NAME` / `RELATIVE_PATH` with `_data` only as fallback.

### [P4] `MusicWebActivity` Unconditional Visibility Override & Missing `onPause()`
- **File:** `MusicWebActivity.java` (`onPageFinished`, `onPause`, `onDestroy`)
- **Severity:** Medium
- **Issue:**
  - `VISIBILITY_OVERRIDE_JS` is injected on **every** page load and `onPause()` even when `bgPlayEnabled` is `false`, breaking sites that rely on `visibilitychange` / `pagehide` to pause playback or flush state.
  - `webView.onPause()` is never called in `onPause()` when `bgPlayEnabled == false` and not in PiP.
  - `webView` is not detached from its parent before `webView.destroy()` in `onDestroy()`.
- **Fix:** Gate `VISIBILITY_OVERRIDE_JS` behind `this.bgPlayEnabled`, call `webView.onPause()` when BG play is off and not in PiP, and detach before `destroy()`.

---

## 5. `hub.html` / `offline.html` & Dead Code Bugs

### [U1] Undefined `.card` CSS Class on Music Tracks & Jellyfin Episodes
- **File:** `assets/hub.html` (`renderLocalAudio`, `jellyfinEpisodes`)
- **Severity:** Medium
- **Issue:** Both renderers use `class="card"`, which is **not defined anywhere in `<style>`** (only `.panel`, `.list-item`, `.vcard`, `.disc-poster-card` exist), leaving Music tracks and Jellyfin episodes without card background, border, or rounded corners.
- **Fix:** Use `.list-item` or define `.card` in `<style>`.

### [U2] Version Number Mismatch Across APK, Bridge & UI
- **Files:** `AndroidManifest.xml`, `MainActivity.java`, `assets/hub.html`
- **Severity:** Low
- **Issue:**
  - APK manifest (`versionName`): **`1.6`** (`versionCode: 7`)
  - `AndroidBridge.getAppVersion()` & `getHubSnapshot()`: **`"3.1"`**
  - `hub.html` Telegram panel & Settings modal: **`v1.4`**
- **Fix:** Read `PackageInfo.versionName` dynamically from `PackageManager` and display it in `hub.html`.

### [U3] Dead Free TV Feature References Missing DOM Elements & Undefined Function
- **Files:** `assets/hub.html`, `NativeSourcesHelper.java`, `MainActivity.java`
- **Severity:** Medium
- **Issue:**
  - The `freeTvData` handler in `hub.html` references `#ftv-meta`, `#ftv-list`, and `renderFreeTvList()` — **none of which exist** in `hub.html` (throws `TypeError` / `ReferenceError` if triggered).
  - Dead DOM ID references: `header-dot`, `header-status-text`, `qc-links-sub`, `qc-iptv-sub`, `qc-local-sub`, `qc-tg-sub`.
  - Dead Java method: `MainActivity.openMusicPanel()` (never called).
  - Uncalled bridge methods: `getAppVersion`, `getFreeTvCategories`, `getIptvSources`, `getServerUrl`, `hasAudioPermission`, `openExternalUrl`, `openHub`, `playNative`, `playNativeQueue`, `playNativeWithContext`, `queryFreeTv`, `retryConnection` (some intended for the Telegram web backend, `getFreeTvCategories`/`queryFreeTv` leftover).
- **Fix:** Either restore the Free TV tab cleanly or remove the dead handler/refs and `openMusicPanel()`.

### [U4] UI Race Conditions, Stale Fav List & Missing Double-Tap Guards
- **File:** `assets/hub.html`
- **Severity:** Medium
- **Issue:**
  - Switching IPTV categories, Archive categories, or Jellyfin search quickly has no request sequence token — slower older responses overwrite newer results.
  - Un-starring an IPTV channel while in `★ Favs` mode calls `renderIptvChannelList(window.__iptvItems, ...)` instead of refreshing from `state.iptvFavorites`, leaving the removed item visible until tab switch.
  - `openArchiveMovie()` doesn't lock against multiple taps, so tapping twice launches two `PlayerActivity` instances.
  - `groups.slice(0, 80)` silently hides IPTV categories beyond 80.
  - `iptvSourceAdded` toast accesses `payload.source.name` without null-checking `payload.source`.
  - `renderArchiveGrid()`, `renderJfResume()`, and `renderJfGrid()` lack poster `onerror` fallback.
  - `localVideos` non-permission branch doesn't ensure `local-perm-box` is hidden and `local-workspace` is visible.
  - `view-links` is missing from bottom navigation (only reachable via Home shortcuts).
  - Both `hub.html` and `offline.html` hardcode `cd ~/projects/streamx/backend && pnpm start`.
  - 11 IPTV helper calls invoke `window.AndroidBridge.*` without checking `hasBridge()`.

---

## Summary Table

| ID | Category | Area | Severity |
|---|---|---|---|
| S1 | Security | `AndroidBridge` exposed to server URL + prefix bypass | Critical |
| S2 | Security | `MusicWebActivity` unvalidated URL (`file://` API 24–29) | High |
| S3 | Security | Plaintext Xtream/Jellyfin creds & `api_key` query leak | High |
| S4 | Security | DOM XSS in `setSeriesSeason` / `selectJfLib` `onclick` | High |
| S5 | Security | Unscoped `PROTECTED_MEDIA_ID` grant | Low |
| C1 | Crash | `openTelegramExtrasPicker` null `getErrorStream()` NPE | High |
| C2 | Bug | `downloadAndAttachTelegramSubtitle` no auth / status check | High |
| C3 | Platform | Missing `mediaPlayback` ForegroundService | High |
| C4 | Platform | `POST_NOTIFICATIONS` never requested (API 33+) | High |
| C5 | Bug | Inverted/racey double-tap play/pause HUD | Medium |
| C6 | Platform | Missing `READ_MEDIA_VISUAL_USER_SELECTED` (API 34) | Medium |
| C7 | Stability | `installCrashCapture()` clobbers handler & `exit(1)` | Medium |
| C8 | Bug | `MediaSession` actions, `onNewIntent`, `resumeTimeMs`, dialog hide | Medium |
| N1 | Bug | Unencoded Xtream username/password in URL paths | High |
| N2 | Reliability | Missing `finally` cleanup & silent 40 MB truncation | Medium |
| N3 | Bug | Hardcoded shared Jellyfin `DeviceId` | Medium |
| N4 | Bug | `saveStreamItem()` wipes saved headers on `""` | Medium |
| P1 | Perf | N+1 `SharedPreferences` JSON parse in `scanVideos()` | High |
| P2 | Perf | `36+` unmanaged raw threads in `MainActivity` | Medium |
| P3 | Compat | Deprecated `_data` column in `scanAudio()` | Low |
| P4 | Bug | `MusicWebActivity` unconditional visibility JS & `onPause` | Medium |
| U1 | UI | Undefined `.card` CSS class (Music / Jellyfin episodes) | Medium |
| U2 | UI | Version mismatch (`1.6` vs `3.1` vs `v1.4`) | Low |
| U3 | Cleanup | Dead Free TV handler, missing DOM IDs, dead `openMusicPanel()` | Medium |
| U4 | UX | Async races, stale Favs list, double-tap launch, 80-group cap | Medium |

*(Also noted: `arm64-v8a` native libs only — 32-bit `armeabi-v7a` devices cannot install this build; `ACTION_VIEW` intent filter in `AndroidManifest.xml` accepts `video/*` only, not `audio/*`.)*

---

## v1.7 Resolution Summary

All 25 findings above have been addressed in `app/src/main/` and built into `StreamX-v1.7-hardened.apk` (`versionCode 8`, `versionName 1.7`), with two intentional compatibility notes:
- **`[S3]` partial note:** Xtream passwords and Jellyfin `accessToken` at rest are now Android Keystore AES-256-GCM sealed (`enc1:`), and Xtream passwords are redacted from WebView JS. Jellyfin `api_key` remains in playback/poster URLs so LibVLC and WebView `<img>` tags can fetch them without custom headers.
- **`[S3]` cleartext note:** `res/xml/network_security_config.xml` enforces HTTPS for major OTT domains and `archive.org`, while keeping HTTP allowed globally for user-configured LAN Jellyfin, Telegram backend, and HTTP IPTV/Xtream providers.
- **`[U3]` note:** `getFreeTvCategories()` / `queryFreeTv()` remain in `NativeSourcesHelper` and `AndroidBridge` (gated to trusted hub context) in case the Free TV tab is re-enabled later, while the broken `freeTvData` JS handler and dead DOM refs/methods were removed.
- **Native ABI:** Still `arm64-v8a` only (inherits bundled `libvlc.so` from `orig/streamx.apk`).

---

## Post-`v1.7` Status Note (through `v2.3`)

- **Current build:** `StreamX-v2.3-hardened.apk` (`versionCode 20`, `versionName 2.3`).
- **Major updates since `v1.7`:** Added Music/Audio Discover lineup with offline logos (pruned to 9 Video + 21 Music/Audio WebView-friendly platforms in `v2.1`), fixed LibVLC `EventListener` crash & switched player to `SurfaceView` + OpenGL ES2 with persistent HW/SW toggle (`v1.9.1`–`v1.9.4`), fixed Back navigation state sync for local permissions & picker (`v2.1.1`), fixed PiP pause and enabled background audio by default (`v2.1.2`), replaced Hinglish with an English / Hindi language switcher (`v2.2`, `Lang.java`), and in `v2.3` added on-device 3-layer WebView ad blocking (`AdBlocker.java` + `🛡` toggle in `MusicWebActivity`), unified Home Favorites / Watch History / `Manage →` syncing, added VLC-style Local `⋮` file menu (`Share`, `Delete` via `MediaStore.createDeleteRequest()`, `Details`, external player), and moved Player transport buttons above the bottom seek bar.
- **Note on `setAcceptThirdPartyCookies`:** Kept enabled in `MusicWebActivity.java` for WebView platform logins; `AdBlocker.java` handles ad/tracker/popup domain interception and cosmetic/YouTube ad handling independently.
