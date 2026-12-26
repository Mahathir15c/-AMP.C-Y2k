# OG48 — SpotiFLAC file-download bridge update

This OG48 source update adds a first-pass native file-download bridge for SpotiFLAC `.sflx` download providers.

## Added
- `permissions.file` is parsed and displayed before an extension is installed.
- SpotiFLAC `download_provider` manifests map to AMP.C's stream/download capability.
- QuickJS exposes `file.download(url, outputPath, options)` to extensions.
- Downloads are written to an app-private per-extension directory, staged as `.part`, bounded to 512 MiB, and published only after a complete response.
- Redirects are rechecked against declared network permissions.
- The adapter can invoke `download(trackID, quality, outputPath, ...)` and hand the completed local file to AMP.C's existing MediaPlayer / background StreamService.
- Search metadata providers can route a selected track to installed SpotiFLAC download providers.

## Important compatibility limits
- This is not the full upstream SpotiFLAC runtime contract. Progress callbacks, resumable downloads, chunked/range downloads, FFmpeg post-processing, signed-session gateway features, provider-specific retry modes, and advanced quality fallback are not implemented here.
- A provider must expose the documented `download(trackID, quality, outputPath, onProgress, options)` method and use `file.download()` for the output file.
- A metadata provider and download provider must use compatible track IDs for cross-provider routing.
- DRM, paywall, account, regional or other access controls are not bypassed. Playback works only when the provider returns an authorized downloadable audio URL.
- This source update has not been built into an APK or tested on a physical Android device. The Java/Android build still needs to run in Colab.

## Smoke test
`tools/desktop-tests/og48_bridge_smoke.js` checks that the QuickJS-compatible prelude routes a SpotiFLAC `download()` call through the new `file.download` host API.
