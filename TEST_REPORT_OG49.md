# AMP.C OG49 test report

## Static checks performed
- Confirmed application version is 14.3 / versionCode 75.
- Confirmed OG49 Add-on Test handles a managed private `file://` download separately from an HTTP(S) stream URL.
- Confirmed SpotiFLAC metadata-provider tests use the same cross-provider resolver as playback.
- Confirmed stale docs that said the OG48 bridge did not exist have been corrected.
- OG48 JavaScript bridge smoke tests pass under Node.js.

## Not run / not verified
- Full Android Gradle/AGP/NDK APK build: NOT RUN in this environment (Android SDK/NDK and network installation access unavailable).
- Java/QuickJS desktop suite: NOT RUN (desktop `org.json` and Android compile stubs are unavailable here).
- Physical-device installation, login, live extension compatibility, download payload validation and playback: NOT TESTED.

Do not treat source-level checks or a successful HTTP 200 response as proof that a provider downloads playable audio. Build with the supplied Colab notebook, then test each provider on-device.
