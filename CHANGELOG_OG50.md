# AMP.C OG50 — 14.4 (versionCode 76)

## Implemented in this source update
- Preserve the existing offline Engine, library player, EQ/DSP, navigation and settings; no offline-engine source files are changed.
- Streaming player now treats the selected queue item as present while an add-on resolves or prepares it, instead of showing an empty player state.
- Streaming player exposes explicit resolving/buffering/playing/paused status, adds a queue shortcut, and uses the same album-art fallback icon behavior as the offline app when no artwork is available.
- SpotiFLAC private downloads are checked against actual audio container/frame signatures before playback. HTML and JSON error pages returned with HTTP 200 are rejected with a useful diagnostic.
- Add-on download redirects no longer forward Authorization, Cookie or Proxy-Authorization headers to a different origin; incomplete `.part` files are cleaned up on failure.
- Added desktop regression tests for FLAC, WAV, MP3, Ogg, and rejection of HTML/JSON error payloads.

## Not solved by this update
- Deezer's `Invalid CSRF token` is an upstream/provider authentication failure. AMP.C cannot manufacture or bypass a provider's valid session token. The specific extension implementation and its current version must be inspected and updated to fix its CSRF/session flow.
- Qobuz provider authentication, regional restrictions, subscription entitlements, API changes, and DRM restrictions remain provider-specific; they cannot be guaranteed by a generic player-side patch.
- Some third-party extensions use unsupported Python runtimes, unsupported JS modules, private APIs, or require features outside the current compatibility layer. They will still need individual compatibility work or must be marked unsupported.
- Streaming still uses Android `MediaPlayer` and does not share the offline native Oboe/DSP engine. No stream EQ/DSP is claimed.
- This source update has not yet been built as an APK or tested on a physical Android device. OG50 is a source milestone, not a verified release.
