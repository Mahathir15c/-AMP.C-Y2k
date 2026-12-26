# OG51 test report (desktop only)
- Full source compiles against android-34.jar (javac, 0 errors).
- `run_js_tests.sh`: 18 passed, 0 failed (new test 18: real download contract with a local server — success, returned file_path, not_found surfacing, HTML-200 rejection).
- `RealSflxTest` with the 14 real packages: 8 load and describe; 6 flagged unsupported by `requiredRuntimeFeatures`.
- `AudioFileProbeTest` 6 passed; `og48_bridge_smoke_v2.js` passed; `prelude.js` passes `node --check`.
- NOT verified: APK build, on-device UI (repository screens, stream section, stream player), real network calls to Spotify/SoundCloud/etc., audio output.
