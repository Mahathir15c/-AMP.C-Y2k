# 10.9 test report

## Run here (Linux, desktop JVM 21 + android.jar API 34, g++ 17)
- Whole Java tree compiles against android.jar with 0 errors (544 classes); the lambda-free rule (NOTES 7.4) is machine-checked: clean.
- Native: `test_core`, `test_dsp`, `test_fx` (71 checks) unchanged and passing; new `test_lab` (24 checks: probe self-test 7 cases, guard self-test 7 cases, probe / guard behaviour); dsp / fx / lab also
  pass under AddressSanitizer + UBSan. `aura_jni.cpp` and `aura_engine.cpp` pass a clang syntax check against the JNI and Oboe headers.
- New desktop tests (tools/desktop-tests): `AdvTest` 23 checks (tone frequency and level, L / R / M / S, coherence, anti-phase, flatness, octave shares, spectrogram merge on long files),
  `UsbDescTest` 19 checks (hand-built UAC2 and UAC1 descriptors, truncation), `DriftTest` 10 checks (known ppm and jitter), `BpvTest` 7 checks (float to integer grid),
  `IntegTest` 15 checks (real 16 and 24-bit FLAC files: header parse, MD5 match, one-sample tamper detected, dropout / jump / clipping detection).
- Old desktop tests unchanged and passing: UpdTest (93), Upd104Test, LyrTest, SrcTest.
- Probe overhead measured: +0.41 % of one core (192 kHz, stereo, float).

## NOT run here (no Android SDK / NDK / device reachable from this environment)
- The Gradle + NDK build and therefore the APK. **This delivery contains the source (og27) and the Colab notebook; the APK is built with your own key.**
- Everything that needs a phone: the Audio Lab screens, the Spectrum page and its touch handling, the Home / Presets equalizer sync, and all four themes (Green, Noir, Aqua, Egypt).
  All new drawing uses only theme tokens (Th.pc / Th.m / Th.bc) like the existing screens, but it has not been looked at on a screen.
- The USB analyzer and DAC diagnostics need a real USB DAC; format matrix, channel test and soak open real streams and could not be exercised here.
Please test on the phone: Home EQ vs Presets (change / reset / preset load both ways), each Audio Lab page in each theme, a theme switch while the drift monitor runs, bit-perfect on / off with a USB DAC.
