# Test report 10.1 (in-app updater)

## Performed (desktop, this environment)
`tools/desktop-tests/UpdTest.java` - **93 checks passed** against `UpdLogic` + `UpdNet` and a real local HTTP server:
- JSON reader (valid / malformed), release parsing, notes cleaning, APK asset choice
- version comparison: newer, same, installed newer, draft, pre-release, versionCode beats a misleading tag, name fallback
- checksum sources (sidecar, sums file, GitHub digest, notes line, none, garbage), URL allow-list (http, look-alike hosts, userinfo, ports)
- rate limit (403 + reset, 429 Retry-After, past reset, cap), check interval, APK acceptance (other package, downgrade, different/absent certificate)
- HTTP: ETag -> 304, 403 rate limit, 404, redirect follow / loop / foreign-host block, refused connection
- download: full + SHA-256, tampered byte detected, interruption then Range resume (byte-identical), cancel then resume, server without Range, bad Content-Range, oversized body, HTML instead of APK

## NOT performed (no Android SDK / device here)
- Gradle build and APK; `Upd.java` was only checked for syntax and project-internal symbols (all remaining javac errors are unresolved Android classes)
- Real GitHub API call, PackageInstaller session, install-cancel path, "unknown apps" screen, dialog look in the 4 themes, in-place upgrade 10.0 -> 10.1 with data kept
Run these on a phone after building; the checklist is in GITHUB_RELEASE_GUIDE.md step 7.
