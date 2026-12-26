# AMP.C OG52 — 14.6
OG52 adds a built-in, always-on "YouTube (quick)" source that talks to YouTube Music's InnerTube API directly and streams the resolved address progressively (no download-to-file step), and licenses the project under GPL-3.0 (see LICENSE). It is based on OG51, an extension-bridge and Stream UI update (see CHANGELOG_OG51.md), which was based on OG50, a streaming reliability update based on OG49. It keeps the offline playback engine unchanged, reports stream resolving/buffering states in the streaming player, adds a queue shortcut and a visible cover-art fallback, verifies downloaded audio by file signature (rather than trusting HTTP 200 or file size), and hardens private downloads against credential leakage on cross-origin redirects.

**Compatibility boundary:** the private `file.download()` bridge is partial upstream compatibility, not universal extension support. Progress callbacks, resumable/range downloads, FFmpeg post-processing, signed-session gateway APIs and advanced retry/quality fallback remain unsupported. Python-runtime packages are unsupported. A successful HTTP 200 response does not prove the payload is audio.

See `CHANGELOG_OG52.md`, `CHANGELOG_OG51.md`, `CHANGELOG_OG50.md`, `CHANGELOG_OG49.md`, `CHANGELOG_OG48_FILE_BRIDGE.md`, and `TEST_REPORT_OG52.md` for scope and verification status.
See `CHANGELOG_OG48.md` and `TEST_REPORT_OG48.md` for the exact scope and verification status.

---

# AMP.C 14.0

Android music player (`com.aura.player`) with an offline player, EQ/DSP, playlists, and a Stream tab that plays music from add-ons.

## What 14.0 adds: JavaScript extensions

AMP.C embeds QuickJS (MIT, vendored in `app/src/main/cpp/quickjs`, core engine only) behind a small JNI bridge (`libampcjs`). Extensions run in the phone, sandboxed, with a manifest, versions, a mandatory script checksum, declared hosts, optional storage and settings. They install, update, enable, disable and uninstall from Stream > Add-ons, run offline from the saved copy, and are listed in a store-style screen with a source selector and a search bar. The Add-on API v1, Subsonic and the offline player/EQ are unchanged. Streams now have a queue, previous/next, background playback with a notification and MediaSession (lock screen), and lyrics only when the extension supplies them. No EQ/DSP on streams.

Developer docs: `addon-sdk/JS_EXTENSIONS.md` (API, limits, compatibility matrix). Test results: `TEST_REPORT_14_0.md`. Changes: `CHANGELOG_14_0.md`.

## Architecture

    Stream > Add-ons UI (OpenSourceUi) -> AddonHub -> AdapterRegistry -> AmpcHttpAdapter | JsAdapter | SubsonicAdapter
    JsAdapter -> JsPackage (validate, sha256) -> JsRuntime (lifecycle, timeouts) -> JsEngine (JNI) -> QuickJS
                                                       JsHost: the only door out (permission-checked HTTP, storage, config, log)
    JsStore: saved script copy, settings, sealed secrets, logs      StreamPlayer + StreamService: queue, notification, MediaSession

## Build

Requirements: JDK 17, Android SDK platform 36, NDK 27.2.12479018, CMake 3.22.1.

    ./gradlew assembleDebug        # app/build/outputs/apk/debug
    ./gradlew assembleRelease      # signed only if keystore.properties exists (see below)

Or use `tools/colab/AMP_C_Build_og52.ipynb` in Google Colab (installs the SDK, runs native, JavaScript and audio-download validation tests, builds, verifies the APK, and writes the synchronized source ZIP). `tools/build-without-gradle.sh` is the older gradle-less path and was not updated for the native QuickJS library.

Signing: copy `keystore.properties.example` to `keystore.properties`. Future updates must use the same key as the installed app. Without it the release APK is unsigned.

## Tests that run without Android

    sh tools/desktop-tests/run_js_tests.sh      # builds the QuickJS bridge with gcc; 16 runtime tests + Subsonic
    python3 addon-sdk/ampc_pack.py addon-sdk/examples/internet-archive --check

Needs gcc, JDK 17+, `libandroid-json-org-java` and any `android.jar` (compile only).

---

# Earlier notes (kept from the previous README)


AMP.C is an Android audiophile music player with a Y2K Winamp-style green/chrome look. The whole UI is
drawn programmatically (no XML layouts). Playback uses `MediaExtractor` + `MediaCodec` + the app's own DSP +
`AudioTrack` or, since 9.0, a native Oboe stream (see [README-NATIVE.md](README-NATIVE.md)). The only third-party code is Oboe (vendored, Apache 2.0); no FFmpeg.

- Package: `com.aura.player`
- Version: 9.0 (versionCode 40)
- minSdk 34, targetSdk / compileSdk 36

> This source was **reconstructed from the compiled app** (decompiled Java checked against the smali).
> Local variable names are decompiler-generated (`i2`, `str`, ...). See [NOTES.md](NOTES.md) before relying on it.

## Features (only what exists in the code)

- Library from selected folders (Storage Access Framework) with Songs, Albums, Artists, Folders, Playlists, Recents, search
- Queue editing (play next, add, move, remove, shuffle upcoming), queue restore on launch
- Gapless-style hand-off to the next track without reopening the AudioTrack when rate/channels match
- Foreground media service with MediaSession and notification controls
- 10-band graphic EQ with user presets
- DSP: pre-gain, balance, width, mono, swap, invert, crossfeed (Settings -> DSP)
- Parametric EQ (up to 16 peaking/shelf filters, AutoEQ text import, presets) and soft limiter (added in 6.5)
- USB DAC detection and a bit-perfect mixer request (DSP/EQ/software volume are bypassed while active)
- Sleep timer with fade-out
- File analysis (spectrum, loudness/LUFS, true peak, band energy, bit-depth and fidelity checks, PNG/text export)
- Four selectable UI themes: Aura Green (default), Cyber Noir Lime, Aqua Splash, Eternal Egypt (Settings -> Appearance & performance)
- Display refresh-rate / animation options, diagnostics screen, crash log shown on next start, "What's new" dialog

## Layout

```
AuraPlayer/
  README.md  NOTES.md  LICENSE  .gitignore
  settings.gradle  build.gradle  gradle.properties
  gradlew  gradlew.bat  gradle/wrapper/
  keystore.properties.example
  app/
    build.gradle  proguard-rules.pro
    src/main/
      AndroidManifest.xml
      java/com/aura/player/   Main, Pl, Scr, Ui, Y, Th, Px, Engine, Dsp, Spec, PlayerService, Crash
      res/                    drawable (vector icons), mipmap (launcher icons)
```

## Requirements

- JDK 17 or newer (Android Studio's bundled JDK is fine)
- Android SDK with platform **android-36** and build-tools (Android Studio installs them)
- Android Studio recent enough for Android Gradle Plugin 8.12 (Narwhal or newer), or just the Gradle wrapper
- A device or emulator on Android 14 (API 34) or newer

## Open in Android Studio

1. File -> Open -> select the `AuraPlayer` folder.
2. Let Gradle sync (it downloads Gradle 8.14.2 and the Android Gradle Plugin).
3. If asked, install SDK platform 36.

## Build a debug APK

```
./gradlew assembleDebug
```
Output: `app/build/outputs/apk/debug/app-debug.apk`. On Windows use `gradlew.bat`.

## Sign a release APK with your own keystore

Never commit a keystore or passwords. `keystore.properties`, `*.jks`, `*.keystore`, `*.p12` and `*.pem` are in `.gitignore`.

1. Create a keystore (once): `keytool -genkeypair -v -keystore my-release-key.jks -alias myalias -keyalg RSA -keysize 3072 -validity 36500`
2. Put it next to `settings.gradle`, copy `keystore.properties.example` to `keystore.properties` and fill in `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.
3. `./gradlew assembleRelease`
4. Verify: `apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk`

Without `keystore.properties` the release build still works but the APK is unsigned.

## Status

| Item | State |
|---|---|
| Java compiles against the Android API 36 `android.jar` with `javac` | Checked |
| Method counts per top-level class match the original smali | Checked |
| All string literals match the original smali constants | Checked |
| Gradle / Android Gradle Plugin build of this project | **Not run** (no AGP/SDK available where this was prepared) |
| Behaviour identical to the original APK | **Not tested** |
| Run on a real device or emulator | **Not tested** |

Nothing in this reconstruction has been run on a device. The earlier APK releases (6.3 - 6.5) were built without any device or emulator available, so device testing of those builds is also still open.
