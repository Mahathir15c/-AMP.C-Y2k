# AMP.C 14.0 (versionCode 72)

## Added
- JavaScript extension runtime: QuickJS-ng 0.18.0 (MIT) vendored as a core engine only, behind a JNI bridge (`libampcjs`). One host function answers all I/O after permission checks.
- Extension format `ampc-js` (manifest + `main.js`, mandatory SHA-256, declared hosts, storage, settings, capabilities incl. `lyrics`).
- MusicFree-format single-file plugins as a partial-compatibility format (axios and qs only).
- Lifecycle: install, update (with new-permission prompt), enable, disable, uninstall (wipes script, storage, settings), offline use from the saved, re-verified copy, per-extension logs with secret redaction, secrets sealed with the existing vault.
- Stream > Add-ons: search bar with source selector, extension settings, update check, logs, bundled Internet Archive sample (CC / public-domain items only).
- Stream player: queue, previous/next, background playback service, media notification, MediaSession (lock screen), provider lyrics (LRCLIB fallback kept).
- SDK: `JS_EXTENSIONS.md`, `ampc_pack.py`, `examples/internet-archive`; SDK files refreshed from the 13.6 SDK (ADAPTER_GUIDE, REGISTRY, registry example).
- Repositories accept `ampc-js` entries and MusicFree subscription lists, with version and author.
- Tests: `tools/desktop-tests/run_js_tests.sh` (16 runtime tests + Subsonic). Notebook `AMP_C_Build_og46.ipynb`.

## Changed
- Add-on host: `lyrics` capability; `*` host allowed only for MusicFree-format plugins; `AddonNet.bytes`.
- Version 13.6 (71) -> 14.0 (72). Package, Add-on API v1, Subsonic, offline player, EQ/DSP, Java 17 / Gradle config unchanged.

## Known limits
See `addon-sdk/JS_EXTENSIONS.md` (in-process engine, DNS-rebinding window, UTF-8-only binary responses, MusicFree userVariables/env unsupported).
