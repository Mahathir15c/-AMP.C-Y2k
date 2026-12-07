# AMP.C 9.0 — native audio engine (Oboe)

Version 9.0 (versionCode 40). Everything from 8.0 is kept (UI, library, DSD/DoP, DXD/large WAV, analysis, graphic EQ, DSP, theme engine).
The only audio-output change is that the output can now be a native Oboe stream instead of `AudioTrack`.

## Rebuilding (phone only, free)

1. Open `tools/colab/AMP.C_Build_og20.1.ipynb` in Google Colab (upload it to colab.research.google.com, free tier is enough).
2. Run cell 1 (installs JDK 17, Android SDK 36, build-tools, CMake 3.22.1, NDK 27 — about 5 minutes).
3. Run cell 2 and pick `AMP.C-source_og20.1.zip` plus your `og-signing-PRIVATE.zip` (so the APK is signed with your key and installs over the old one).
4. Run cells 3, 4, 5. Cell 5 downloads `AMP.C-9_7.apk` and a clean `AMP.C-source_og20.1.zip`.

Cell 4 retries up to 3 times and fixes the common causes by itself (licences, NDK/CMake version, network hiccups). If a build still fails it prints the error lines; send those to Claude.
You can also build on any computer with `./gradlew assembleRelease` (needs JDK 17, Android SDK 36, NDK `27.2.12479018` or `-PauraNdk=<installed version>`, CMake 3.22.1).

## What is new

| Area | What 9.0 does |
|---|---|
| Output | Oboe 1.11.2 (AAudio on Android 8.1+, OpenSL ES only if AAudio fails) with `Usage::Media`, `ContentType::Music` |
| Queue | Lock-free single-producer / single-consumer PCM ring (200 ms) between the Java decoders and the audio callback; the callback never allocates, locks or calls Java |
| Parametric EQ | The existing 16-band peaking / low-shelf / high-shelf EQ and the tanh soft limiter (class `Px`, AutoEQ text and the visual editor `Peq`) run **inside the audio callback** in double precision. Changes reach the callback immediately, not after the queue drains |
| Latency | Low latency / Standard / Power saving (Settings → Output). Oboe's `LatencyTuner` grows the device buffer only when xruns happen. Real figures (buffer, burst, device latency, MMAP) are read back from Android and displayed |
| USB DAC | Stream is opened on the DAC's device id. The result is verified: format, channel count, rate and device must be exactly what was requested, otherwise the open is refused and Aura falls back to AudioTrack (and tells you why in the signal path) |
| Sample rate | The exact file rate is requested. Oboe's own resampler is disabled (`SampleRateConversionQuality::None`, no format/channel conversion), so nothing is converted behind your back. If Android reports a hardware rate different from the stream rate, the signal path says Android's mixer resamples and that it is not bit-exact. The existing 2:1 down-sampling steps for rates the output refuses (DXD / DSD→PCM) still apply |
| Bit-perfect / DoP | Same Android bit-perfect-mixer logic as 8.0. Native streams for them are *strict* (no fallbacks), use the standard performance path and carry raw 16/24/32-bit words with **no processing at all** (verified bit-exact in the desktop test). EQ, volume, DSP stay bypassed, as in 8.0 |
| Exclusive mode | Only a request (Settings → Output). The granted mode is read back. Exclusive is shown only if Android grants it; otherwise the screen says "requested, not granted" |
| Pause / seek | Float streams fade out/in over ~8 ms on pause/resume (no click). Seek flushes the native queue and also the device buffer |
| Unplugged DAC | Float streams move to the system default route and say so; raw/DoP/bit-perfect streams stop with an error instead of playing DoP words on another device |
| Visualiser | Reads the signal after EQ / limiter from the native callback |
| Fallback | If `libaura_native.so` is missing or a stream cannot be opened as requested, Aura uses `AudioTrack` exactly like 8.0. "AudioTrack" can also be chosen in Settings |

## Source layout

```
app/src/main/cpp/
  CMakeLists.txt            builds Oboe (static) + libaura_native.so, 16 KB page alignment
  oboe/                     Oboe 1.11.2, unmodified (Apache 2.0)
  aura/aura_core.h          ring buffer, 16-band EQ, soft limiter
  aura/aura_render.h        audio-callback render path (prime, underflow, fades, volume, visualiser tap)
  aura/aura_engine.*        Oboe stream wrapper (open ladder, verification, recovery, info)
  aura/aura_jni.cpp         JNI bridge for com.aura.player.Nat
app/src/main/java/com/aura/player/
  Nat.java                  JNI declarations + safe library loading
  Sink.java                 Sink.Track (old AudioTrack path) and Sink.Oboe (native)
  Engine.java Px.java Scr.java Changelog.java   small edits (see NOTES.md, "9.0")
tools/native-tests/         desktop tests of the native core (g++), run automatically in the notebook
tools/colab/                the Colab build notebook
```

## What was verified, and what was not

Verified in the authoring environment (no Android device, no NDK there):
* Java compiles against the API 36 `android.jar` (javac, 0 errors); a Java-only APK was assembled and signed with your key (it has no native library and therefore runs on the AudioTrack fallback).
* All C++ (including the Oboe headers) passes `g++` and `clang++ -fsyntax-only -Wall -Wextra` with no warnings.
* Desktop tests of the native core (`tools/native-tests`): EQ gain at centre / far / shelf / above-0.45·fs bypass, bit-exact I32 (DoP-pattern) and I24 pass-through that ignores EQ and volume, transparent float path, underflow accounting, flush, pause fade, limiter ceiling, volume, visualiser.
* The native 16-band EQ + limiter matches the Java `Px` output on a 16-filter profile at 44.1 and 96 kHz within float rounding (max difference 4e-5 / 1e-4 on a signal of rms 0.1, i.e. below −65 dB; the Java code uses float state, the native code double).

**Not verified (cannot be tested without a phone and, for some items, a DAC):**
* The NDK/CMake/Gradle build itself (this is what the Colab notebook does; it has not been run by the author).
* Actual Oboe/AAudio streams: low-latency figures, MMAP, exclusive grants, device buffer tuning.
* USB DAC behaviour: sample-rate acceptance, whether Android's bit-perfect mixer engages for an Oboe stream (Android exposes no confirmation API; Aura reports only what was requested and what was granted), DoP lock on a real DAC, unplug recovery.
* Listening tests, battery use, long-run stability.

## Honest limits

* Bit-perfect means "Android granted its bit-perfect mixer for this exact format and the stream matched it". It is never claimed otherwise. With EQ/DSP/volume active the path is not bit-perfect and is labelled so.
* Android decides about exclusive/MMAP; many phones do not grant it for USB. Aura shows the truth.
* Native DSD output (ASIO-style) and DST-compressed DFF are still not supported (as in 8.0).
* The 10-band graphic EQ, balance/width/crossfeed DSP and the DSD/DXD resamplers still run in Java before the native queue; only the Parametric EQ + limiter, volume and fades are native.
