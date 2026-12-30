# StreamX (`com.antigem.streamx`) — Recovered & Hardened Project

- **Original APK:** `orig/streamx.apk` (`v1.6`, `versionCode 7`, `arm64-v8a`, local-only/gitignored)
- **Hardened APK:** `StreamX-v1.7-hardened.apk` (`v1.7`, `versionCode 8`, v2+v3 signed, aligned)
- **Full Audit Report:** [AUDIT_REPORT.md](AUDIT_REPORT.md)

## Security, Crash & Playback Fixes Applied in `v1.7`

### Security Hardening
- **`SecurityStore.java` (new)**: Android Keystore AES-256-GCM (`streamx_local_master_v1`) sealing/unsealing for Xtream passwords and Jellyfin access tokens (with transparent legacy plaintext migration), strict `isSameOrigin()` (`scheme + host + effective port`), `isHttpOrHttps()`, `isAllowedMediaScheme()`, and `encodePathSeg()`.
- **`MainActivity.java`**: Isolated `AndroidBridge` — sensitive hub methods are gated behind `isTrustedHubContext()` so the configured Telegram server URL cannot read IPTV/Jellyfin state, local media, or clipboard; replaced `startsWith()` origin check with `SecurityStore.isSameOrigin()`; disabled `setAllowFileAccess`, `setAllowContentAccess`, `setAllowFileAccessFromFileURLs`, and `setAllowUniversalAccessFromFileURLs`; redacted Xtream passwords in `getHubSnapshot()` and `getIptvSources()`.
- **`MusicWebActivity.java`**: Validated incoming `"url"` extra and `intent://` fallback URLs (`http`/`https` only), disabled `setAllowFileAccess(false)` / `setAllowContentAccess(false)` (closing API 24–29 `file://` exposure), and restricted `PROTECTED_MEDIA_ID` grants to HTTPS origins.
- **`assets/hub.html`**: Fixed inline `onclick` DOM XSS in `setSeriesSeason`, `selectJfLib`, `selectIptvGroup`, and `setLocalFolder` using `data-*` attributes and `addEventListener`.
- **`res/xml/network_security_config.xml`**: Enforces HTTPS for major OTT domains & `archive.org` while keeping HTTP enabled for user-configured LAN Jellyfin, Telegram backend, and IPTV/Xtream providers.

### Crash, Playback & Platform Fixes
- **`MediaPlaybackService.java` (new)**: Declared `<service android:foregroundServiceType="mediaPlayback"/>` and wired `startForeground()`/`stopServiceSafe()` for reliable background audio on Android 12–14.
- **`StreamXApp.java` (new)**: Single global `UncaughtExceptionHandler` chaining to the previous handler across all activities (removed per-activity `Process.killProcess()`/`System.exit(1)` override).
- **`PlayerActivity.java`**:
  - Null-checked `getErrorStream()` with `try/finally` stream/connection cleanup in `openTelegramExtrasPicker()`.
  - Added `x-access-token` header, HTTP `200..299` check, 10 MB size cap, and cleanup in `downloadAndAttachTelegramSubtitle()`.
  - Requested `POST_NOTIFICATIONS` once on Android 13+ so media controls / notification pill display properly.
  - Made `togglePlayPause()` return deterministic target playing state for the double-tap play/pause HUD.
  - Added `ACTION_SKIP_TO_PREVIOUS`, `ACTION_SEEK_TO`, and `ACTION_STOP` to `MediaSession` callbacks.
  - Added `launchMode="singleTop"` + `onNewIntent()`, guarded `resumeTimeMs > 0` in `onStop()`, removed dead `wasPlayingBeforePause`, and added `onCancelListener` auto-hide scheduling on dialogs.
- **`AndroidManifest.xml`**: Added `READ_MEDIA_VISUAL_USER_SELECTED` (Android 14 partial media access) and `audio/*` `ACTION_VIEW` intent filter.

### Networking, Performance & UI Fixes
- **`IptvHelper.java`**: URL-encoded Xtream `username`/`password`/ID path segments, added `try/finally` cleanup, rejected `https -> http` downgrade redirects, and raised explicit error instead of silent 40 MB truncation.
- **`NativeSourcesHelper.java`**: Generated persistent per-install random UUID Jellyfin `DeviceId`, sealed `accessToken` via `SecurityStore`, added `try/finally` cleanup & 20 MB response cap, and echoed `parentId`/`query` to prevent stale UI overwrites.
- **`LocalMediaScanner.java`**: Eliminated N+1 JSON parsing by loading `PlaybackStore.getContinueWatchingMap()` once per video scan; migrated audio folder lookup to `bucket_display_name` / `relative_path` on Android 10+.
- **`PlaybackStore.java`**: Prevented empty `userAgent`/`referer` strings from wiping previously saved custom stream headers.
- **`MainActivity.java`**: Replaced `36+` raw `new Thread()` spawns with a bounded 4-thread `ExecutorService` shut down in `onDestroy()`, dynamically read `versionName` (`1.7`), and removed dead `openMusicPanel()`.
- **`MusicWebActivity.java`**: Gated `VISIBILITY_OVERRIDE_JS` behind `bgPlayEnabled`, called `webView.onPause()` when background audio is off, and detached `webView` before `destroy()`.
- **`assets/hub.html` & `assets/offline.html`**: Defined `.card` CSS style for Music tracks & Jellyfin episodes, synced version label dynamically from `snap.version`, removed dead `freeTvData` / `#header-dot` / `#qc-*` references, fixed stale Favs list on un-star, added double-tap guard on Archive resolve, lifted 80-group cap, added poster `onerror` fallbacks, and added `hasBridge()` guards.

## Compiling into a New APK
1. Place an official Android SDK `android.jar` (API 34/35) at `sdk/android.jar` (or set `ANDROID_JAR`).
2. Place the original base `streamx.apk` v1.6 at `orig/streamx.apk` (used by `build.sh` to extract LibVLC native libs `libvlc.so`, upstream `org.videolan.*` classes, and VLC `lua/`/`hrtfs/` assets — gitignored).
3. Provide your own signing keystore at `streamx-dev.jks` (alias `streamx`, or override `KEYSTORE` / `KS_ALIAS`).
4. Run:
   ```bash
   KS_PASS='<your-password>' bash build.sh
   ```
   Produces `StreamX-v1.7-hardened.apk` (v2+v3 signed, MultiDex `classes.dex` + `classes2.dex`, exact `public.xml` IDs preserved).

> **Install Note:** `StreamX-v1.7-hardened.apk` is signed with a new dev key, so uninstall the original `v1.6` APK before installing.
> Prebuilt APK is available on the [GitHub Releases](../../releases) page.

## Repository Structure
- `app/src/main/java/com/antigem/streamx/` — 12 clean Android Java files (`SecurityStore`, `StreamXApp`, `MediaPlaybackService`, `MainActivity`, `PlayerActivity`, `MusicWebActivity`, `IptvHelper`, `NativeSourcesHelper`, `LocalMediaScanner`, `PlaybackStore`, `PlaybackQueue`, `R`)
- `app/src/main/assets/` — Hardened `hub.html`, `offline.html`, and OTT logo icons
- `app/src/main/res/` & `app/src/main/AndroidManifest.xml` — Vector drawables, layouts, pinned `public.xml`, `network_security_config.xml`, manifest
- `stubs/` — Minimal compile-only `org.videolan.libvlc` API stubs (exact runtime DEX signatures; excluded from `classes2.dex`)
- `build.sh` — Pure CLI build script (`apktool` + `javac` + `d8` + Python alignment + `apksigner`)
- `AUDIT_REPORT.md` — Full 25-finding smali-verified audit & v1.7 resolution notes
