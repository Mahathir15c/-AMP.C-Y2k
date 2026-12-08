# Test report 10.0
## Run (desktop, g++ / javac on Linux x86-64)
- test_core: pass. test_dsp: pass. test_fx: pass, 71 checks (filters of all 7 types incl. -3 dB points, notch depth, all-pass flatness and phase, Q ordering, 32 cascaded filters vs analytic sum, bypass bit-exact, pre-amp, graphic layouts, compressor curve / knee / make-up / attack / stereo link, saturation odd harmonics, dynamic EQ selectivity, bit-perfect bypass of every new stage, limiter ceiling, GEQ + PEQ independence, underflow counter, parameter changes from another thread while rendering, CPU at 192 kHz).
- test_fx under ASan + UBSan: pass. Under ThreadSanitizer: no data-race report.
- aura_jni.cpp / aura_engine.cpp: parse against JNI headers (clang -fsyntax-only): no errors.
- Java: javac parsing only (no Android SDK here): no syntax errors; unresolved Android symbols are expected. Method / field references between project classes show no unresolved project symbols, but type checking against Android APIs did NOT run.
## NOT run
- Gradle release build, APK, signature, ABI (arm64 / x86-64) and 16 KB page-size checks, dependency / licence check: need the Colab notebook.
- Every on-device test: UI in the four themes, DSP Studio screens, graph dragging, undo / redo, impulse-response loading (loaded while holding the stream lock, may glitch with very long IRs), background / screen-off playback, DAC events, memory.
## Known limitations
- Convolution is stereo only. Saturation is not oversampled. The Java AudioTrack fallback runs only the PEQ and classic DSP.
- No bundled headphone database (no licensed dataset available offline here, and none is invented).
