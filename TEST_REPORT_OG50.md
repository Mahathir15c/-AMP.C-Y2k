# OG50 test report

## Checks completed in this workspace
- Source ZIP integrity: checked after packaging.
- `AudioFileProbe.java` + `AudioFileProbeTest.java`: compiled with desktop `javac`; all 6 signature/rejection tests passed.
- QuickJS prelude syntax: `node --check` passed.
- Existing OG48 private file-download bridge smoke test: passed.
- Notebook code cells: Python syntax compilation passed.
- Offline engine source files were not edited.

## Checks not completed
- Full Android Gradle build: attempted, but this workspace could not download Gradle 8.14.2 because outbound DNS/network access is unavailable; no Android SDK/NDK is installed here.
- Existing QuickJS / add-on integration suite: could not run because this workspace lacks Android `android.jar` and `org.json` test dependencies. The Colab notebook installs the SDK and runs this suite.
- Emulator / physical-device playback: not available in this workspace.
- Live Deezer/Qobuz authentication: not testable without the actual installed extension packages, provider sessions and Android runtime.

Do not treat OG50 as an installable/verified APK until the build notebook completes and the resulting APK is installed and tested.
