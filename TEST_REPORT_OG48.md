# AMP.C OG48 test report

## Static checks performed
- Inspected the OG46 source, Add-on SDK, and the published SpotiFLAC Mobile extension contract.
- Confirmed the requested registries use a top-level `extensions` array and package entries with `.sflx` download URLs and SHA-256 digests.
- Confirmed `.sflx` packages are ZIP archives with root `manifest.json` and `index.js` and a `registerExtension(...)` JavaScript entry point.
- Added desktop tests for the synthetic `.sflx` fixture and registry parsing.

## Not run / not verified
- Desktop Java/QuickJS suite: NOT RUN here because this environment has no Android SDK `android.jar` and no `org.json` Java library.
- Full Gradle/AGP/NDK build: NOT RUN; this environment has no Android SDK/NDK toolchain and network access to download them is unavailable.
- APK installation, runtime UI, real phone playback, background playback, and MediaSession: NOT TESTED.
- Live repository refresh and live service queries: NOT TESTED from the build environment.
- `file.download()` support was added in a later OG48 file-bridge patch; the original report predates that patch. See `CHANGELOG_OG48_FILE_BRIDGE.md`.

Run `tools/desktop-tests/run_js_tests.sh` in the supplied Colab notebook. The notebook must stop if the JS test suite fails; do not treat a successful APK build as proof of device playback.


**Superseded:** This report describes the initial OG48 hand-off, before the file-bridge patch and OG49 Add-on Test fix. See `TEST_REPORT_OG49.md` for current scope.
