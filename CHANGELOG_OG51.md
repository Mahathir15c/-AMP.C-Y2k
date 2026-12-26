# AMP.C OG51 — 14.5 (versionCode 77)

## 1. Extensions and repositories
Audited against the 14 real extensions published in `mornyeapp/Mornye-Extension` and `zarzet/spotiflac-extension` (identical lists; SHA-256 verified). In OG50, 7 of 14 failed to load at all.
- Bridge follows the real SpotiFLAC contract: `download()` result `{success,file_path,error_message,error_type}`, real `file.download` return, JSON-valued `storage`, `initialize(config)` with saved settings, `customSearch` fallback, `checkAvailability` + `prepared_context` for cross-extension routing, `credentials.*`, `gobackend.*`, `utils.*`, `URL`/`URLSearchParams`/`TextEncoder`, `http.clearCookies`, `file.downloadSegments` (HLS) with stream-copy `ffmpeg`.
- Downloads are no longer cut by the 25 s call limit (20 min for `download`), are cancellable, confined to a private per-extension folder and verified by file signature (now also fragmented MP4 and MPEG-TS).
- Manifest: up to 40 hosts, `"*"` host for SpotiFLAC packages, typed settings (string/select/boolean, defaults, required, secret), `allowHttp` becomes an explicit, reviewed local-network grant.
- **Not supported (honest limit):** amazon, apple-music, beatport, deezer, qobuz-web, tidal-web require Mornye's server-side signed sessions (`signedSession`/`sessionGrant`). AMP.C does not fake this; they are marked "Not supported" and cannot be installed. The other 8 load and run.
- Repository screens rebuilt like Mornye: Repositories (name, address, count, Remove, Add Repository, Browse all), Extension Repo (search, category chips, icon, description, origin, Install / ✓ Installed / Update / Not supported, version). Duplicates across repos are merged.

## 2. Stream section
- Compact now-playing bar updated in place (no more full-screen rebuild on every player state change, so scroll and typed search survive).
- Result rows with artwork, add-on and length; tap plays, long-press shows details. Tidier add-on list with state; fade between screens.

## 3. Stream player = offline player
Quality badge on the cover, shuffle/repeat (incl. repeat one), software volume, technical panel. No EQ/DSP/visualizer for streams (MediaPlayer, not the library engine).

## Status
Compiled against android-34 and tested on desktop only (see TEST_REPORT_OG51.md). Not built as an APK, not tested on a device or against live services.

## Update (after first phone test)
- Results from metadata add-ons (Spotify Web, Bugs, Melon, Genie) now play when any installed download add-on (SoundCloud, YouTube Music, JioSaavn) is on: tap routes the song there. Previously the Play button said "This add-on cannot stream".
- Song lookup retries with only the first credited artist when the full artist list finds nothing.

## Update 2 (crash fix)
- Fixed a crash on every stream play: `StreamPlayer` requests a wake lock (`MediaPlayer.setWakeMode`) but the manifest never declared `android.permission.WAKE_LOCK`, so Android threw `SecurityException` in `onPrepared` right as a stream started. Added the permission to `AndroidManifest.xml`.

## Update 3 (flaky test fix, not a code bug)
- `test_lab.cpp`'s CPU-overhead check used the same 5%-of-a-core budget for the plain build and the ASan/UBSan build. ASan/UBSan instrument every memory access, so they inflate render time on their own and occasionally pushed that specific check over budget on a shared Colab machine (seen as `+5.81%` in one run). The sanitizer run's job is correctness (verified by the thread-stress check right above it), not real CPU cost, so it now gets a looser 20%-of-a-core ceiling; the plain, non-sanitized build keeps the strict 5% budget unchanged. No engine code changed.

## Update 4 (lyrics flicker, Stream polish, safer repo delete)
- **Lyrics flicker fixed.** Playing a stream track used to show LRCLIB lyrics immediately, hide them the instant the add-on's own lyrics lookup started, then show again once that finished — the "comes back, then falls away" you saw. Lyrics now wait until the song is confirmed playable before anything is looked up, so there's one clean reveal (now with a smooth fade-in) instead of a pop-in/pop-out/pop-in cycle.
- Softened the all-caps bold "Not supported" / "✓ Installed" state text in the Extension Repo list to normal weight so it reads calmer next to the song and add-on names; the repo and result lists now fade in when they refresh instead of snapping.
- **Removing a repository now asks first** ("Remove mornyeapp/Mornye-Extension? Extensions you already installed from it keep working...") so a stray tap can't wipe it out; installed extensions are never affected either way.
- Re-confirmed: the 6 extensions needing Mornye's own signed-session service (Amazon, Apple Music, Beatport, Deezer, Qobuz Web, Tidal Web) are not something AMP.C can switch on — that would mean forging another service's sign-in, which this project won't do, independent of effort. The 8 that don't need it (SoundCloud, JioSaavn, YT Music, Jellyfin, Spotify Web, Bugs, Melon, Genie) are the ones being pushed for quality/reliability; a Subsonic server (Navidrome etc.) remains the fully-working path for your own lossless library.

## Update 5 (why YouTube/add-on play is slow, and a real fix for the "feels frozen" part)
- Diagnosed against github.com/shteeeb/Dial (a YouTube Music client): Dial is fast because it talks to YouTube's own InnerTube API directly and streams the CDN URL progressively — nothing is downloaded to disk first. AMP.C's add-ons (Mornye/SpotiFlac format) are built the opposite way: every one of them, including the YouTube Music extension, fully downloads the audio file (sometimes via third-party relay services like Cobalt/yt1d baked into the extension itself) before AMP.C will play it. That round trip is the real reason it can take a long time, and it's the extension's own design, not something AMP.C's bridge can skip without forging a different, direct-URL contract those extensions don't offer.
- What's fixed now: a download's real, live byte progress (previously discarded) is wired through to the UI. Instead of a frozen "RESOLVING AUDIO SOURCE…", the player and the Stream mini-bar now show "Downloading 41% (3.2 MB)…" (or just the bytes received when the server doesn't report a size), updating live. It won't finish faster, but it won't look stuck either, and you can see whether it's actually moving.
- Genuinely matching Dial's instant playback would mean building a separate, native YouTube Music path in AMP.C that talks to InnerTube directly (like Dial does) instead of going through the Mornye extension — a real, scoped project of its own, not a quick patch, and it raises a licensing question for the repo (it's currently unlicensed/all-rights-reserved). Flagged to the user rather than started silently.
