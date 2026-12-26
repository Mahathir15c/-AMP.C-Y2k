# AMP.C OG48 — 14.2 (versionCode 74)

## Added
- Parse SpotiFLAC/Mornye registry v1 (`extensions`) alongside AMP.C registries and MusicFree subscription lists.
- Seed the two requested repositories on first launch: Mornye Extension and the Zarzet SpotiFLAC community registry.
- Preserve repository package SHA-256 values and verify `.sflx`/`.spotiflac-ext` archives before installation.
- Read ZIP packages with root `manifest.json` and `index.js`; reject duplicate/traversal paths, oversized expanded content, missing files, and checksum mismatches.
- Translate SpotiFLAC manifest metadata and declared network/storage permissions into AMP.C's permission-reviewed add-on model.
- Add a QuickJS compatibility layer for SpotiFLAC-style `registerExtension`, metadata `searchTracks`, synchronous `fetch`/`arrayBuffer`, `http.get/post/request`, `storage`, `log`, random User-Agent, sleep, and HMAC-SHA1.
- Add desktop regression coverage for registry parsing, `.sflx` package validation, metadata search mapping, HMAC helper, and checksum rejection.

## Explicit limitations at initial OG48 hand-off
- The first OG48 hand-off omitted the file bridge. A subsequent OG48 file-bridge patch added restricted `file.download(...)` support; see `CHANGELOG_OG48_FILE_BRIDGE.md`.
- The bridge remains partial upstream compatibility. Python-runtime packages and unsupported JS modules / host APIs remain unsupported.
- The external registries and live services require online/device testing. No APK was built in the original OG48 environment.


## OG49 / 14.3
- Correct the stale SpotiFLAC compatibility messaging: OG48 does include a private file-download bridge, but only partial upstream compatibility.
- Make the Add-on Test action understand managed `file://` downloads instead of incorrectly passing them to the HTTP(S)-only stream URL validator.
- Test cross-provider SpotiFLAC metadata-to-download routing through the same resolver used by playback, and report file size/format when the private download succeeds.
- Keep direct HTTP(S) stream checks unchanged.
