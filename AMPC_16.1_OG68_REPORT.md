# AMP.C 16.1 (OG68): STEM Lab architecture report and benchmark

## Where the cost was (measured on the real network)
| Finding | Effect | Fix |
|---|---|---|
| ONNX Runtime buffer-reuse planning with a fixed input shape | about 1.5 GB of extra peak RAM (2004 -> 545 MB with reuse switched off) | dynamic segment length |
| Full attention score matrices (8 x 2688 x 2688, 220 MB each) | large peak | blocks of 336 query rows, same arithmetic |
| STFT / iSTFT stored as dense matrices (about 134 MB of constants) | time and RAM | radix-2 FFT in Java (StemFft) |
| Denormal attention weights (likely cause; measured effect of the flush) | one run 15.4 -> 10.8 s | session.set_denormal_as_zero |
| Per-chunk Java allocations, resampler calling sin/cos per tap | GC, slow decode | reused buffers, kernel table |

## Benchmark
Host: x86_64 Linux VM, 1 core, 3 GB, ONNX Runtime 1.23.2 (Python). **Not a phone.** Medians of 3 alternating rounds, synthetic audio.
Baseline: hi-ogawa fp32 full export run with OG67's session settings. It is the same network with matrix STFT, but NOT the exact
StemSplitio fp16weights file OG67 shipped (not downloadable here). Model time is ONNX Runtime; DSP for Balanced is the Java FFT
(73 + 202 ms), for Low the numpy reference (about 0.1 s). Peak RSS includes the test process (about 60 MB).

| | OG67 settings | OG68 | change |
|---|---|---|---|
| Balanced: first 7.8 s chunk | 11.42 s | 6.27 s | 45% less time |
| Balanced: processing per audio second (25% overlap) | 1.95 | 1.07 | 45% less |
| Balanced: peak RSS | 2836 MB (1 chunk; 2 chunks did not fit in 3 GB) | 813 MB (2 chunks) | 71% less |
| Low: processing per audio second | 1.73 (7.8 s window) | 0.93 (3.9 s window) | 46% less |
| Low: peak RSS | 2603 MB | 784 MB | 70% less |
| Model load | 1.12 s | 1.23 s | no gain |
| Model asset (OG67 file 166 MB) | 166 MB | 85 MB | 49% smaller |

## Quality
- Balanced / High network: output against the unmodified graph, error 63 to 112 dB below each stem (max sample difference 2.2e-4),
  also through the Java FFT. fp16 weight storage does not change these figures.
- Low (3.9 s): differs a lot from the 7.8 s output on the synthetic signal (-2.5, 30.8, -2.4, -0.8 dB for drums, bass, other, vocals).
  Whether it is worse on music is NOT measured: no ground-truth stems were available. Treat it as a quality trade-off.
- Resampler: at most 3e-5 sample difference from OG67, 6 to 20 times faster on the desktop JVM.
- INT8 (dynamic, MatMul + Gemm): about 20% faster in one run, but 46.7 / 46.4 / 29.1 / 24.3 dB from the original. Not shipped.

## Investigated, not done
- XNNPACK / QNN / GPU: not enabled. The desktop runtime used here cannot measure them; STEM Lab runs on CPU only and says so.
- Distilled / student model: not built. It needs a licensed multitrack training set, GPU training and SDR evaluation.
  Suggested path if the phone is still too slow: first measure OG68 on the phone; then compare smaller existing separators
  (size, licence, SDR on MUSDB18-HQ test) before training anything. Distil HTDemucs only if none is good enough.

## Not verified
APK build; the Gradle model step (needs python3, onnx 1.24.0, numpy); anything on Android or ARM: speed, PSS, Java / native heap,
CPU load, heat, long songs, crash / OOM rate, listening tests. Java compiles against android-35 (project targets 36) and the real
ONNX Runtime 1.23.2 Java sources, with a NewPipe stub. The Java engine loop itself was not executed against ONNX Runtime.
OG67 and OG68 desktop tests pass. RAM gates (700 MB Low, 900 MB otherwise) are estimates from desktop figures.

## Fallback
OG68 packs only the new model. Keep the OG67 APK and source zip until OG68 has passed on the phone.

## Phone test
Same song in OG67 and OG68, Balanced: time taken, `adb shell dumpsys meminfo com.aura.player` at its peak, then listen to all four stems.
Then repeat in Low and compare by ear.
