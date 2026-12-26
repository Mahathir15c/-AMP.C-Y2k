# AMP.C 14.0 test report

Environment: Linux sandbox, JDK 21, gcc, Node 22. Google, Maven and Gradle hosts are unreachable, so there is no Android SDK/NDK/Gradle. Nothing was run on a phone or emulator.

## Automated (desktop JVM, QuickJS built natively with gcc) - `tools/desktop-tests/run_js_tests.sh`
| # | Test | Result |
|---|---|---|
| 01 | Engine: arithmetic, JSON/unicode, async/await, timers, base64 | PASS |
| 02 | Sandbox surface: no process/Java/std/os/`__host`/XHR/require | PASS |
| 03 | Limits: infinite loop timeout, memory cap, deep recursion | PASS |
| 04 | Host HTTP permissions: private net, undeclared host, redirect hop, plain http, `file:` | PASS |
| 05 | Package validation: tampered script, missing sha, bad runtime, unsupported module, missing export, `*` host, syntax error, bad path, non-JSON | PASS |
| 06 | Native extension: init, metadata, extra round trip, stream, stream permission | PASS |
| 07 | Lyrics: synced / plain / none, never invented | PASS |
| 08 | Runtime failures and recovery | PASS |
| 09 | 25 s call timeout and engine rebuild | PASS |
| 10 | Permissions inside a running extension | PASS |
| 11 | Storage permission, sealed secrets, log redaction | PASS |
| 12 | Offline run from saved copy; tampered copy refused | PASS |
| 13 | Lifecycle: update detection, uninstall wipe, added permissions | PASS |
| 14 | Internet Archive sample against a local mock of archive.org | PASS |
| 15 | MusicFree-format plugin (detect, search, stream headers, lyrics, rejected module) | PASS |
| 16 | Registry formats | PASS |
| S1 | Subsonic adapter vs mock server: detect, search, artwork, stream URL, wrong password -> AUTH | PASS |
| R1 | Add-on API v1 (`AddonTest`, reference server, keyed and unkeyed): 26 checks | PASS |
| R2 | `check_addon.py` against the SDK reference server | PASS |
| P1 | `ampc_pack.py --check` on the sample extension | PASS |

## Not verified
| Item | Result | Why |
|---|---|---|
| Gradle/AGP build of the whole app | BLOCKED | no network to Google/Maven/Gradle |
| Android NDK cross-compile of `libampcjs` (arm64, x86_64) | BLOCKED | no NDK; only the host gcc build is tested |
| Full Java compile against the real Android API 36 | BLOCKED | only API 23 stubs were available; the remaining errors are API-level symbols (also in untouched old files), but flow analysis was probably skipped |
| APK | BLOCKED | not built |
| Signed APK | BLOCKED | no APK and no signing key supplied; none was invented |
| UI (store screen, prompts), StreamService, notification, MediaSession, lock screen, background playback | BLOCKED | needs a device; code written but not run |
| Real audio playback of a streamed track | BLOCKED | needs a device |
| Live archive.org search and playback | BLOCKED | only tested against a mock; the `licenseurl` query is unverified against the real API |
| Colab notebook run | BLOCKED | not run; Python syntax of all cells checked only |
| Quality options / DRM | N/A | only real qualities shown; DRM services unsupported by design |

Run the Colab notebook (or `./gradlew assembleRelease`) to get the APK; send the log if it fails.
