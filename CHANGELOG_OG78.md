# OG78 — AMP.C 18.9
- Build: one pinned version file (tools/versions.env); CI installs Rust and Android targets; missing decoders now stop the build.
- Tests: tools/run_host_tests.py runs everything and writes a report; Atmos fixtures for ObjStreamTest; SOFA test links libmysofa.
- tools/verify_apk.py checks arm64 libraries in the built APK.
- Fix: skipping tracks during full-object preparation could delete the next track's temporary file.
- Not verified on Android.
