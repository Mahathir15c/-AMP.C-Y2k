# AMP.C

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
