# AMP.C JavaScript extensions (runtime 1)

An extension is a folder with `manifest.json` and `main.js`. AMP.C runs `main.js` inside a QuickJS engine in the app. There is no server and no companion app.

Tools: `python3 ampc_pack.py <folder>` validates the folder and writes the SHA-256 of `main.js` into the manifest (`--check` only checks). Start from `examples/internet-archive`.

## manifest.json

| Field | Required | Notes |
|---|---|---|
| `protocol` | yes | `"ampc-js"` |
| `runtime` | yes | `1` |
| `id`, `name`, `version` | yes | version is `1.2.3`; a higher number counts as an update |
| `main` | yes | script path, default `main.js`, no `..` |
| `sha256` | yes | SHA-256 of `main.js`. A mismatch refuses the install and refuses a tampered saved copy |
| `capabilities` | yes | any of `search`, `stream`, `artwork`, `lyrics`, `playlists`, `metadata` |
| `permissions.hosts` | for network | hosts the script may call. `*.example.com` allowed. `*` is rejected for this format |
| `permissions.storage` | no | `true` gives a private key/value store (200 keys, 64 KB each) |
| `config` | no | settings the user fills in: `{key, label, secret?}`. Secrets are encrypted at rest |
| `qualities`, `formats` | no | list only what the source really offers |

Each declared capability needs its export, and the check runs at install.

## main.js

CommonJS. Export any of (all may be async):

    exports.init = async () => {}
    exports.search = async (query, page) => [{id, title, artists, album, duration, artwork, extra}]
    exports.getStream = async (track, quality) => ({url, headers?, format?})
    exports.getLyrics = async (track) => ({synced: "[00:01.00] ...", plain: "..."})   // only if the provider has them
    exports.getPlaylists = async () => [...]
    exports.getPlaylistTracks = async (id) => [...]
    exports.getTrack = async (track) => track

Globals: `fetch`, `axios` (via `require('axios')`, subset), `qs`, `setTimeout`, `console`, `btoa`/`atob`, and `ampc.storage.get/set/remove`, `ampc.config.get(key)`, `ampc.sleep(ms)`. No other module can be required.

## Sandbox and limits

- No file system, process, Java or native access. The engine has no `std`/`os` modules.
- Network goes through one host function that checks: declared host, HTTPS (plain HTTP only to a private network), every redirect hop, private-network blocking for public-origin extensions, 4 MB response cap, sanitized headers.
- Memory 64 MB, stack 256 KB, 10 s to load, 25 s per call. After a timeout or out-of-memory the engine is rebuilt.
- Logs (200 lines, Add-ons > extension > Logs) redact tokens, keys and credential-like query values.
- Updates that add hosts or storage prompt again.

## MusicFree-format plugins (partial)

A single `.js` file with `module.exports = {platform, version, search(query, page, type), getMediaSource(item, quality), getLyric(item)}` is accepted. AMP.C writes a manifest for it with host `*`, and the permission prompt says it can reach ANY website. Written from the public type definitions; no MusicFree code is used.

## Compatibility matrix

| Format | Status |
|---|---|
| AMP.C Add-on API v1 (HTTP) | Fully supported |
| Subsonic / OpenSubsonic | Fully supported |
| AMP.C JavaScript extension (`ampc-js`) | Fully supported |
| MusicFree-format single-file plugins | Partial: search, stream (headers, UA), lyrics. `axios` and `qs` only (cheerio, crypto-js, dayjs, he, big-integer, webdav are rejected with a clear message). `userVariables`/`env` unsupported. One quality ("standard"). Binary responses read as UTF-8 text |
| Python / Kodi / Mopidy / Jellyfin plugins | Unsupported |
| Kotlin/APK extension systems (Echo, Cloudstream, Tachiyomi) | Unsupported |
| DRM / licensed-only services | Unsupported by design: AMP.C does not bypass authentication or DRM |
| Video sources (Stremio) | Unsupported (audio player) |

## Known limits

- The engine runs inside the app process. A native fault in QuickJS would crash the app (a separate process would be needed to isolate that).
- DNS rebinding between the host check and the connection is not closed (marked `shortcut:` in `JsHost`).
- Timers use a virtual clock; sleeps are capped.
- No EQ/DSP is applied to streamed audio.

## SpotiFLAC / Mornye `.sflx` compatibility (OG48)

AMP.C can read the SpotiFLAC Mobile ZIP package layout (`manifest.json` + `index.js` at the archive root), verify the registry SHA-256, and run compatible JavaScript metadata/lyrics providers through QuickJS. It maps the documented `registerExtension({ searchTracks })` contract to AMP.C search results and exposes permission-checked HTTP, logging, storage and (for explicitly permitted download providers) private file-download shims.

SpotiFLAC `download_provider` extensions can use the restricted host `file.download(...)` bridge to write into their own private app storage. AMP.C verifies that the resulting file exists in that extension's private directory before passing it to the stream player. The Add-on Test action reports a completed private download separately from a direct stream URL. This is partial compatibility, not full upstream runtime parity: progress callbacks, resumable/range downloads, FFmpeg post-processing, signed-session gateway APIs and provider-specific retry/quality fallback remain unsupported. Python-runtime packages (for example entries from `registry-python.json`) are not supported. A provider must return an authorized audio file; HTTP 200 alone is not proof that the response is audio.
