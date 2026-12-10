# 10.5 test report

Run here (desktop JVM 21, android.jar API 34):
- Whole Java source tree compiles against android.jar with 0 errors (the 10.3 source compiled the same way as baseline).
- `tools/desktop-tests/UpdTest` : ALL UPDATER TESTS PASSED (93 checks, unchanged tests).
- `tools/desktop-tests/Upd104Test` : renamed APK / checksum names from the real 10.3 upload, original names, unrelated multi-line sums still refused,
  version comparison, and 12 quality-badge rules (CD, 24-bit, hi-res, 16/192, MP3, AAC, OGG, OPUS, ALAC unknown depth, DXD, DSD64/128, no rate).

NOT run here (no Android SDK / NDK / device available): the Gradle + NDK build, the APK itself, and on-device behaviour. The stuck-playback fix is based on
reading the code paths (see CHANGELOG_10_4.md); please confirm on the phone with a 96 kHz FLAC, fast next / previous taps and a notification sound.

Added in 10.5: `tools/desktop-tests/LyrTest` builds real MP3 (ID3 v2.3 / v2.4, UTF-16 / UTF-8 / mislabelled UTF-8 / UTF-16BE), FLAC (plain, synced, ID3-prefixed) and M4A
containers with Bangla, Hindi, Urdu and English lyrics, plus SYLT and LRC-in-tag cases and damaged / truncated / no-lyrics files: 22 checks, all pass. Whole source tree still compiles
against android.jar API 34. The panel itself (layout, scrolling, Urdu right-to-left rendering) has NOT been run on a device.
