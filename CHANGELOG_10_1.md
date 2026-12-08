# AMP.C 10.1 (versionCode 45, source og22) - automatic in-app updates

New: update check (startup after 10 s, at most every 12 h, only while the app is open; ETag/304 and rate-limit back-off),
manual check and settings in Settings > About > App Updates, themed update dialog (logo, versions, date, notes, size,
Update now / Later / Remind me later), download with progress, pause/resume, SHA-256 + package + version + certificate
verification, install through the Android installer (never silent), explanation + shortcut for "Install unknown apps".
All 12 states are shown (checking, up to date, update available, downloading, paused, completed, verified, install pending,
install cancelled, failed, no internet).

Manifest: + INTERNET, ACCESS_NETWORK_STATE, REQUEST_INSTALL_PACKAGES. Audio engine, DSP, DAC and themes are untouched.
Not included: true background download (the download runs while the app process lives), checks while the app is closed.
