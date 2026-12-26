# AMP.C OG49 — 14.3 (versionCode 75)

## Focus: OG48 streaming/add-on correctness
- Fixed stale SpotiFLAC compatibility messaging that contradicted the OG48 private file-download bridge.
- Fixed Add-on Test so a valid managed `file://` download is checked as a private audio file rather than rejected by the HTTP(S)-only URL validator.
- The SpotiFLAC test now uses the same cross-provider resolver as playback, so a metadata extension can be tested with a separate compatible download provider.
- Test output distinguishes a completed private download (format and size) from a direct stream URL.

## Compatibility boundaries
This does not make every upstream extension compatible. Providers still need the supported JavaScript contract, matching track IDs, declared network/file permissions, and an authorized audio URL. Progress callbacks, resume/range, FFmpeg post-processing, signed-session gateway APIs and advanced retry/quality fallback remain unsupported. A successful HTTP response is not proof of audio. DRM, paywalls, account and regional restrictions are not bypassed.

## Verification status
Source-level changes only. No Android APK build, device install, real provider login, service download or playback test is claimed by this package.
