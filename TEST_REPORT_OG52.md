# OG52 test report (desktop only)
- Full source compiles against android-34.jar (javac, full tree, 0 errors), including the new `YtQuickAdapter.java` and its `AdapterRegistry`/`AddonHub` wiring.
- `run_js_tests.sh`: 18 passed, 0 failed (unchanged — `YtQuickAdapter` is now included in the compiled file list but is plain Java, so it doesn't add or change a QuickJS runtime test).
- `AudioFileProbeTest` 6 passed; `prelude.js` passes `node --check` (unchanged from OG51).
- NOT verified: APK build, on-device UI, and — specifically for this release — real network calls to YouTube Music's InnerTube API (search results, stream resolution, actual audio playback). This sandbox can only reach npm/pip/GitHub, not youtube.com, so the adapter's HTTP calls are untested against the live service; they need a real build + phone test to confirm they work.
- NOT bypassed: the 6 Mornye-locked extensions remain unsupported; nothing about this release changes that.
