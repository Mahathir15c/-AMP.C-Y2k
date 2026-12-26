# NOTES - reconstruction notes

## How this source was produced

The original Java/Kotlin source was **not available**. What existed was an Apktool-decoded project (smali) of
AMP.C 6.2, which was patched at smali level to 6.3 / 6.4 / 6.5. This Java was produced by:

1. decompiling the 6.5 APK with jadx 1.5.1,
2. fixing everything that did not compile (see below) by comparing against the smali,
3. removing decompiler comments, converting simple anonymous classes to lambdas, re-indenting and adding comments.

Consequences: logic follows the smali, but **names of locals/parameters are decompiler-generated** and the
code is not as readable as hand-written source.

## Class map

| Class | Role |
|---|---|
| `Main` | The only Activity. Builds the UI in code, owns preferences, library scan/index, playlists, queue persistence, navigation stack, song menus, permission handling |
| `Pl` | Screen builders: song lists, albums/artists/folders, playlists, search, queue, Now Playing, Home |
| `Scr` | Settings screens (EQ, Output, DSP, Playback, Analysis, Library, Appearance & performance, Diagnostics, About) and the Analysis screen |
| `Ui` | Custom widgets: `Panel`, `Tog`, `VSlider`, `SpecView`, `Viz` |
| `Y` | Programmatic UI toolkit (colours, text, buttons, rows, dialogs, panel backgrounds) |
| `Th` | Theme engine (4 themes), picker, decoration drawing |
| `Px` | Parametric EQ + soft limiter (6.5) |
| `Engine` | Playback engine singleton (decode loop, EQ/DSP, AudioTrack, queue, sleep timer, USB/bit-perfect) with nested `T` (track), `Out` (output), `Dec` (decoder) |
| `Dsp` | Offline analysis DSP (FFT, LUFS, true peak, band energy, fidelity classification) |
| `Spec` | Runs a full decode + `Dsp.Acc` for the Analysis screen |
| `PlayerService` | Foreground service, MediaSession, notification |
| `Crash` | Uncaught-exception log written to `crash.txt` and shown on next launch |

Nested classes kept as named nested classes (not extracted to their own files): `Dsp.Result/DL/Acc`, `Engine.T/Out/Dec`,
`Main.Scan/ScanDone`, `Pl.H/PlaylistMenuClick/InputMethodManagerShow`, `Px.In/Nav/Pk/Sw`, `Scr.AnalysisTask/SoftVolumeCb`,
`Spec.CB/Out`, `Ui.Panel/Tog/VSlider/SpecView/Viz`, `Y.BoolCb/IntCb/StrCb`, `Th.Cb/D`.
So the project is **12 top-level files, not "one class per file"**. `PlaylistMenuClick`, `AnalysisTask` and `SoftVolumeCb`
were `Pl$13`, `Scr$6` and `Scr$23` in the APK; I gave them readable names. Other anonymous classes (listeners, callbacks) are still anonymous.

## Public `Engine` methods the UI calls

`usb()`, `stop()`, `toggle()`, `setPaused(boolean)`, `cached(Uri,int)`, `art(Uri,int)`, `snap(float[])`, `seek(long)`, `cur()`, `rate()`,
`underruns()`, `setQueue(List,int)`, `playNow(T)`, `playNext(T)`, `addQueue(T)`, `removeAt(int)`, `move(int,int)`, `clearUpcoming()`,
`shuffleUpcoming()`, `next()`, `prev()`, `restart()`, `setVol(float)`, `play(int)`, `proc()`, `sleepIn(int)`.

Public fields the UI reads or writes: `I`, `list`, `idx`, `paused`, `posMs`, `durMs`, `path`, `bp`, `bpNote`, `bitPerfectActive`, `vol`, `eq[]`, `eqOn`,
`eqVer`, `pre`, `bal`, `width`, `mono`, `swap`, `inv`, `xfeed`, `shuffle`, `repeat`, `sleepAt`, `live`, `dspMs`, `onChange`, `svc`.

## Bugs / oddities found (NOT fixed - behaviour kept as in the APK)

1. `Main.showWhatsNew62()` is named for 6.2 but shows the current version's text (naming only).
2. `Engine.decode`: if `open()` throws after the previous `Out` was already drained and closed, the error path closes that `Out` a second time.
3. `Spec.declBits` swallows every exception and returns 0 (bit depth "unknown").
4. `Main.addFolder`: the `Cursor` is closed only on the normal path; an exception during iteration leaks it. Recursion is capped at depth 32.
5. `Engine.I` and `Main.I` are static singletons that keep references to a Context/Activity (design, not verified to leak in practice).

Items 2-4 are read from the code; none was reproduced on a device.

## Parts I am not 100% sure about

- **`Engine.decode(int,int)`** was rewritten by hand from the smali because jadx failed on it. I followed the exception paths
  (what is closed/stopped in each catch) carefully, but it has not been run.
- **`Spec.declBits`, `Dsp` static initialiser, `Px.parse`, `Px.soft`, `Ui.SpecView.at`, `Y.seg/list/input/msg`, `Th`/`Px` nested class
  `static`-ness** were fixed after jadx produced code that did not compile. Each was compared with the smali by reading (the `Dsp` table loop
  and `Px.soft`/`parse` line by line), not by running.
- **Lambdas**: about 100 `View.OnClickListener` / `Runnable` anonymous classes were converted to lambdas by a script. javac accepts all of
  them; two self-referencing `Runnable`s (`Main.tick`, the sleep fade in `Engine`) were kept anonymous. Equivalence is by construction, not by test.
- **Comments** were written from the method names and a quick read of the bodies; some may be imprecise.
- **Formatting** is automatic (brace-depth re-indent); long lines remain.
- The Gradle setup (AGP 8.12.0, Gradle 8.14.2, compileSdk 36, JDK 17) has **not been built**. The wrapper properties come from the Gradle
  v8.14.3 tag and point at Gradle 8.14.2. If sync complains, adjust the AGP version in the root `build.gradle`.

## What may differ from the original APK

- Bytecode differs (javac + D8 instead of the patched smali): anonymous class numbering, lambdas, synthetic methods, ordering.
- `Main.releaseQuietly(MediaMetadataRetriever)` is one added helper (the SDK stub used for compile checks declares `release()` as `throws IOException`; the helper catches it).
  Net effect at runtime should be the same.
- Resources are recompiled by aapt2: `resources.arsc` and resource IDs differ; the code looks drawables up by name (`getIdentifier`), so this should not matter.
- `AndroidManifest.xml` is cleaned (no `compileSdkVersion` / `platformBuildVersion*` attributes, no `package`; `namespace`, SDK levels and version are in `app/build.gradle`).
- Apktool metadata (`apktool.yml`, `res/values/public.xml`) is not included.
- The APK signature differs unless you sign with the same key as the APK you compare against.
- `ProGuard/R8` is off for release (`minifyEnabled false`), like the original, which had no minification.

## Verification that was done

- `javac` against the API 36 `android.jar`: 0 errors (with a compile-only stub for the generated `R`, which the code does not use directly).
- Method count of every top-level class compared with the smali (equal, except the one helper above).
- Every string literal in the Java compared with the smali `const-string` set: all present (concatenations folded by the compiler aside).
- Not done: Gradle build, instrumented or manual testing, bytecode-level equivalence.

## 9.0 changes (native engine, Oboe)

- New: `Nat.java` (JNI + safe `System.loadLibrary("aura_native")`), `Sink.java` (`Sink.Track` = the old AudioTrack path, `Sink.Oboe` = native), `app/src/main/cpp/**` (Oboe 1.11.2 vendored + Aura core), `tools/native-tests`, `tools/colab`.
- `Engine`: `Out.at` is now a `Sink`; `build()` tries Oboe first (Settings -> Output: Oboe auto / AudioTrack) and falls back to `buildTrack()` (the unchanged 8.0 AudioTrack code). `writeF` skips Java `Px.run` when `out.nativePeq`. `writeF/writeDop` hand byte[] to `Sink.writeBytes`. `drain()` waits on `Sink.drained()`. `snap()` reads the native visualiser tap for float native streams. Seeks and `play()` use `pauseNow()` + `flush()`. Bit-perfect streams: strict Oboe open (no fallback, no MMAP, exact rate/channels/format/device or refusal).
- `Px`: `push()` after `parse`, `apply` and the switches; `Sink.Oboe.syncPeq` also compares Px state on every write (the visual editor sets `Px.on/lim` directly).
- `Scr`: Output screen gets the native box (engine, latency mode, exclusive request, live details); Diagnostics shows the native details. `Changelog`: 9.0 entry. `build.gradle`: versionCode 40 / 9.0, NDK + CMake, ABIs arm64-v8a and x86_64, lint disabled for release.
- Prefs added: `native_engine` (0 auto, 1 AudioTrack), `native_perf` (0 low latency, 1 standard, 2 power saving), `native_excl`.
- Position (`posMs`) is still the decoder position, as before; with the 200 ms native queue it runs about that far ahead of the sound, similar to the old AudioTrack buffer.
- Pause/resume on float native streams skips about 8 ms of audio (fade-out consumes it).
- Not built or run on a device by the author. See README-NATIVE.md "What was verified".

## 8.0 changes (DSD)

- New `Dsd.java` (pure Java, no Android classes, tested on a desktop JVM): DSF + uncompressed DSDIFF parsing (rate, channels, ID3 / DIIN tags), `Dsd.Reader`
  (MSB-first bytes per channel, DSF LSB-first and block layout handled, DFF byte-interleaved), `Dsd.dop` (DoP packer, markers 0x05 / 0xFA, idle 0x69),
  `Dsd.Dec` (DSD to PCM, 16:1, byte look-up Kaiser FIR, about 100 dB stop-band, flat to 40 kHz, stop-band from rate/16 - 40 kHz, 1 dB headroom).
- `Engine.decodeDsd`: Auto (pref `dsd_mode` 0) tries DoP first: opens the DAC at rate/16 with `forceBp` set (bit-perfect mixer requested even if the user switch is off) and
  accepts it only if the mixer was granted with a 32-bit or 24-bit format (`writeDop` writes the words untouched). Otherwise (no DAC, mixer refused, rate above the
  maximum output rate, or `dsd_mode` 1 = PCM only) it converts to PCM and goes through the normal `writeF` DSP chain, plus 2:1 stages when the rate is capped.
  Silence is sent before and after a DoP stream so the DAC can lock/unlock. Pause/seek still break DoP for a moment (DAC may click).
- `Dxd.probeDsd` / `applyDsdInfo`; library: MediaStore query and folder scan accept .dsf / .dff; `Spec.runDsd` analyses the converted PCM (at most 352.8 kHz).
- Not supported: DST-compressed DFF, native DSD (ASIO-style) output, more than two channels (the first two are played), DSD gapless without closing the output.
- Desktop checks (synthetic 2nd-order delta-sigma DSD64 files): DSF (LSB first, block layout) and DFF give identical bytes; DoP payload and markers are bit-exact;
  PCM conversion keeps the tone amplitude and gives about 72 dB SNR in 0-20 kHz (the modulator's own limit). Not tested on a phone or a DAC.
- Version 8.0 (versionCode 39).

## 7.9 changes

- Output ceiling (`Dxd.cap()`): Auto no longer fixed at 192 kHz. It is now the highest rate the connected USB DAC reports through `AudioDeviceInfo.getSampleRates()`
  (never below 192 kHz; 192 kHz with no DAC). Public API only (no hidden constants, see 7.7.1). A fixed choice is no longer clamped to 192 kHz; 384 kHz was added.
- If the output rejects a rate, `Engine.decodeNative` already retries one 2:1 stage lower, so a too-optimistic cap degrades instead of failing.
- The cap pref moved to `dxd_cap2` (list changed to Auto/384/192/96/48); the old `dxd_cap` index is migrated once in `Dxd.capIndex()`.
- Only the native reader (RIFF > 192 kHz, RF64, BW64, Wave64) uses the cap; MediaCodec files are unchanged.
- Version 7.9 (versionCode 38). Not tested on a device.

## 7.8 changes

- What's new dialog (`Main.showWhatsNew62`, text in `Changelog.java`): shown once after a first install (latest release only) or an update (every release newer than the last one seen,
  so skipped versions are included). Seen version code is stored in prefs `changelog_seen`.
- Settings -> About now shows only the version, the per-version list of added/fixed features and the technical feature list (all from `Changelog`). Add an entry to
  `Changelog.ALL` (newest first, versionCode must match build.gradle) for every release.
- Version 7.8 (versionCode 37).

## 7.7.1 hotfix

- Opening Settings -> DXD & large WAV crashed with `NoSuchFieldError: AudioFormat.SAMPLE_RATE_HZ_MAX`. That constant is a hidden API: it exists in the build `android.jar`
  (a hidden-API-inclusive stub) but not on real devices. Replaced by a fixed 192 kHz limit (`Dxd.HW_MAX`); the engine still falls back to a lower rate if the output rejects one.
  **Rule:** the build jar contains hidden APIs, so a successful compile does not prove an API is public; use only documented SDK members.
- Version 7.7.1 (versionCode 36).

## 7.7 changes - DXD / large WAV masters

- **Native reader** (`Wav.java`, pure java.nio, desktop-testable): RIFF, RF64, BW64 and Wave64 containers; 8/16/24/32-bit PCM and 32/64-bit float; WAVE_FORMAT_EXTENSIBLE;
  any sample rate; files over 4 GB; ds64 size tables; streamed (size 0xFFFFFFFF) and cut-off data chunks are detected. Android's MediaExtractor cannot open most of these.
- **Routing** (`Engine.decode` -> `decodeNative` / `decodeCodec`): every non-RIFF container and every RIFF above 192 kHz uses the native reader; ordinary WAV <= 192 kHz and
  all other formats keep using MediaCodec. Gapless hand-over is kept codec -> codec; a switch between the two decoders chains into the next track without closing the app.
- **Output rate**: the track is opened at its own rate if Android's `AudioTrack` accepts it (limit = `AudioFormat.SAMPLE_RATE_HZ_MAX`, 192 kHz on current Android). Otherwise it is
  down-sampled by 2^k with `Dxd.Chain` (cascaded linear-phase Kaiser FIR half-band stages, ~100 dB stop-band, passband 40 kHz or 30% of the output rate) to the highest rate
  that fits. Settings -> DXD & large WAV can lower the cap (192 / 96 / 48 kHz). Down-sampling is flagged as "Not bit-perfect" in the signal path and the bit-perfect note.
- **Labels**: 352.8 kHz - 1.536 MHz counts as DXD. Now Playing shows the badge plus a container/format line (any WAV-family file); the signal path starts with
  `[DXD 352.8k] RF64 · 24-bit PCM · 352.8 kHz · stereo`, then the reader, the SRC stage (if any) and the output.
- **Badge**: Settings -> DXD & large WAV: on/off, text (<=10 chars), colour (6), style (solid / outline / LCD), show rate.
- **Tags**: song menu -> *Edit WAV tags* for RIFF/RF64/BW64/Wave64. Title, artist, album, year, genre, track, comment are written as a RIFF INFO chunk appended at the end of the
  file; an older INFO chunk in the middle becomes JUNK; RIFF / ds64 / Wave64 size fields are updated; **audio bytes are never moved or rewritten**. Refuses files whose data
  size is unreliable and RIFF files that would pass 4 GB. Write access: MediaStore files ask Android (`createWriteRequest`); music folders now request write access when added
  (folders added before 7.7 are read-only until they are added again). The library reads INFO tags of WAV-family files on scan.
- **Analysis**: `Spec.runNative` feeds the whole file through the same `Dsp.Acc` at its native rate (no resampling) and adds DXD notes (bandwidth used, ultrasonic content).
  The spectrogram frequency axis now picks a sensible tick step for very high Nyquist frequencies.
- **Library**: `.rf64`, `.bw64`, `.w64`, `.wav` files are accepted in music folders and in the file picker even when typed as application/octet-stream.
- **Tested here (desktop JVM vs libsndfile)**: header parsing and sample conversion of RIFF/RF64/Wave64 at 44.1 kHz - 1.536 MHz (16/24/32-bit, float32/64) match libsndfile;
  tag round-trips keep the audio identical and the size fields consistent (RIFF/RF64 tags also read back correctly in libsndfile). **Not tested on a device**: AudioTrack output at
  the chosen rates, USB DAC behaviour, write-permission prompts, Wave64 tag layout in third-party tools (libsndfile does not read W64 tags).
- Not covered: FLAC/other formats above 192 kHz, RIFX (big-endian), compressed WAV tags (A-law, ADPCM), ID3 chunks in WAV, `bext` / iXML editing.
- Version 7.7 (versionCode 35).

## 7.6 changes

- **Search: no visible confirmation that a tapped song is playing.** Pushed screens are drawn in the overlay above the whole shell, so the mini player and
  tab bar are hidden behind them. `Pl.nowBar()` is a compact now-playing bar (art, title, artist, play/pause, next, progress strip; tap opens the player)
  added at the bottom of the Search screen. It follows the engine through `bind()` (refresh + tick) and hides itself when nothing is loaded.
- The shell mini player's progress strip (`Main.miniProg`) was created but never updated; `Main.tick` now drives it from `Engine.posMs/durMs`.
- Version 7.6 (versionCode 34). Not tested on a device.

## 7.5 changes

- **Parametric EQ: sliders moved while scrolling.** `Ui.VSlider` took every touch and set the value to the finger position, so a swipe that began on a gain slider
  changed it (and blocked scrolling). New flag `VSlider.thumbOnly` (set for the Parametric EQ gain sliders in `Peq`): the slider only reacts when the touch starts
  on its thumb (about 22 dp above/below, 30 dp either side), drags relative to the grab point (no jump) and returns `false` for any other touch so the page scrolls.
  The 10-band graphic EQ sliders keep the old tap-anywhere behaviour. The response graph already ignored touches that miss a node.
- Version 7.5 (versionCode 33). Not tested on a device.

## 7.4 changes

- **Start-up crash fixed** (`java.lang.NoSuchMethodError: No static method metafactory(...) in class LambdaMetafactory`, thrown from `Engine.<init>`, `Engine.java:87`).
  Cause: the 7.3 APK was built with `javac --release 8` + `dx`. `dx` does not desugar lambdas, so every lambda stayed an `invokedynamic` call site
  that ART on Android cannot resolve. The app crashed as soon as `Engine` was created. 7.1/7.2 did not have this problem; it came from the 7.3 build chain.
- Fix at source level, independent of the build tool: all 122 lambdas were rewritten as plain anonymous classes (`Runnable`, `View.OnClickListener`,
  `Y.*Cb`, ...). Bare `this` inside a converted body was qualified as `Outer.this`, so behaviour is unchanged. The compiled classes contain **zero**
  `invokedynamic` instructions (checked with `javap -c`), so the result no longer depends on D8/desugaring. Do not reintroduce lambdas or method references
  unless the build goes through D8/R8 (Gradle/AGP does this automatically; the hand-built path in `tools/build-without-gradle.sh` does not).
- Version 7.4 (versionCode 32). Not tested on a device.

## 7.3 changes

- Parametric EQ -> Preset menu: preset / saved-profile names were drawn in the pale LCD colour on a light panel (unreadable in Aqua).
  Rows now use the panel ink colour (same as the "PRESET MENU" title), bold, 13 sp, on a faint outlined plate; the selected row
  picks white or ink depending on the plate brightness. Applies to all four themes.
- `Gloss`: removed the moving shine / sweep animation (and its self-rescheduling timer). The static glass reflection stays.
- `Gloss`: 3D mode is now translucent Y2K glass in every theme. Raised surfaces are drawn at 74 % opacity and recessed LCD faces at
  70 % (`GLASS_RAISED`, `GLASS_WELL`); the cast shadow is clipped out of the body so the glass is not darkened. 2D mode (3D effects
  off) is unchanged: flat and opaque.
- `Gloss.fill()` now honours the drawable alpha.
- Parametric EQ band editor: filters used to sit in one sideways-scrolling row, so with more than 5 the rest were off-screen. They now wrap into rows of 5 (`STRIP_COLS`), so all filters up to 16 are visible; hint text updated.
- Version 7.3 (versionCode 31). Built outside Gradle for this release (see build note in the hand-off); not tested on a device.

## 7.2 changes

- Removed the "Parametric EQ & limiter" card from Settings -> DSP (`Px.panel()` is no longer shown). Everything it offered is in Settings -> Parametric EQ
  (enable, soft limiter, auto pre-amp, filters, presets, AutoEQ import). Saved settings are untouched.
- Version 7.2 (versionCode 30).

## 7.1 changes

- **Analyzer / graphic-EQ visualizer (`Ui.Viz`)**: (1) it skipped drawing on frames throttled by the analyser fps cap, which blanked the bars on those
  frames (flicker/glitch, worst on 90/120 Hz screens); it now always paints the last computed state and only recomputes at the fps cap.
  (2) its redraw loop ended for good when no audio data was ready on the first frame, leaving the Home screen box empty; it now idles at ~7 fps while
  attached and speeds up as soon as audio arrives.
- **Alignment**: player seek row centred vertically with fixed-width time boxes; seek / volume tracks and thumbs are now visible on dark themes (`Y.styleSeek`);
  `Y.rowSlider` title/value centred, long titles shrink instead of wrapping oddly; "EQ" button on the player is the same height as the icon buttons;
  Home EQ card shows ON/OFF to match the switch and its header row is centred; the 10-band EQ header row is centred.
- Version 7.1 (versionCode 29). Not tested on a device.

## 7.0 changes

- **Visual Parametric EQ** (`Peq.java`, Settings -> Parametric EQ): per-band filter type / frequency / gain (0.1 dB) / Q columns with themed vertical sliders,
  a log-frequency response graph (20 Hz-20 kHz) with draggable numbered nodes, enable / soft limiter / auto pre-amp / pre-amp controls and a preset menu
  (built-ins, user presets stored as AutoEQ text in `px_presets`, import/copy of AutoEQ text). It drives the existing 6.5 `Px` engine through the new `Px.apply()`;
  the model is persisted as AutoEQ text in `px_prof`. Response maths (RBJ biquads) was checked against the engine's own coefficients (max error 0.007 dB).
- **3D effects switch** (Settings -> Appearance & performance -> "3D glossy effects", pref `flat`, `Th.flat`): off = flat 2D surfaces in all four themes.
  Implemented in `Gloss` (flat fill + thin outline, no bevel/shadow/shine animation), `Y.g`, the toggle/slider gradients (`Th.gs`) and the panel screws.
  Theme backdrops and per-theme decorations are kept (they are themes, not 3D).
- Version 7.0 (versionCode 28). Not tested on a device.

## 6.9 changes

- **Media notification not appearing**: tapping a song already in the queue (`Pl` -> `engine.play(i)`) never started `PlayerService`, so after a restart nothing
  posted a notification. `Engine.fire()` now calls `ensureService()` whenever a track is loaded, not paused and the service is not running.
  `PlayerService.upd()` now posts the notification immediately (cached art only) and refreshes it when art has loaded; art-loading failures can no longer
  prevent it. `Main.notifOk()` also detects app-level / channel-level blocking and opens the notification settings.

## 6.8 changes

- **Lock-screen / notification-shade player**: `POST_NOTIFICATIONS` was only requested together with `READ_MEDIA_AUDIO` when the audio permission was
  missing, so anyone who already had audio access (e.g. after an update) was never asked and Android hid the media notification. `Main.askNotif()` now
  requests it separately on launch and when playback starts (and opens the app's notification settings once if it was permanently denied); the media
  service is restarted when it is granted. The `aura` notification channel is now `VISIBILITY_PUBLIC`.

## 6.7 changes

- **Analyzer hang fixed (`Dsp.Acc.add`)**: the true-peak interpolation loop was decompiled as `while (true)` with no exit once its counter reached 3, so the
  analysis froze at 0% on the first sample above 0.35. Now a plain `for` loop. Same defect fixed in `Scr` (saving EQ presets, a `while (true)` with no exit).
  Tested `Dsp.Acc` + `classify` on synthetic stereo audio on a desktop JVM (completes); not yet tested on a device with real files.

## 6.6 changes

- **Analyzer fix (`Spec.run`)**: the decompiled decode loop had two defects. (1) the `try/finally` that stops and releases the
  decoder sat *inside* the `while` loop, so the codec was stopped after the first iteration; (2) after the end-of-stream buffer the
  loop variables were overwritten, so the loop never terminated. The loop is rewritten with one `try/finally` around the whole decode,
  a proper end-of-stream exit, and a fallback to the input format if the decoder sends no format-change event.
  Compiled but not run on a device.
- Built outside Gradle (javac `--release 8` + D8 (desugars lambdas) + aapt2, signed with `sign.py`); a Gradle build is still unverified.

## 9.5 changes (native DSP library, diagnostics) — see README_OG19.md / CHANGELOG_9_5.md / TEST_REPORT_9_5.md
- `cpp/aura/aura_dsp.h` (new, header-only, desktop-tested): `Fft`, `Spectrum`, `Loudness` (BS.1770-4 / R128), `normGainDb`, `TruePeakLimiter`, `StereoDsp`, `parseWavIr` + `resampleSinc`, `Convolver`.
- `aura_render.h` `Core`: bit-perfect bypass flag, native chain conv → PEQ → stereo → normalisation → true-peak limiter → tap → volume, integer-stream analyser tap, statistics (callbacks, ring min/max, modified-block counters).
- `aura_jni.cpp` / `Nat.java`: new JNI entry points (nBitPerfect, nNormGain, nLimiter, nStereo, nSpecCfg, nSpectrum, nSpecAxis, nConvLoad/Enable/Clear, nVizInt, nLoudness). Only nBitPerfect is called from Java so far; the rest are not wired into any screen yet.
- `Engine.nativeDetails`: callback time, queue fill range, modified-block count. `Changelog`: 9.5 entry. `build.gradle`: versionCode 41 / 9.5.
- Not done in 9.5 (needs a compile-capable Android environment): DAC Control Center, new analyser screen/styles, 3D effect rebuild, Aqua clipping fix, UI animation pass, ALAC/APE/WavPack/DST.

## 9.6 changes (DAC Control Center) — versionCode 42
- `Dac.java` (new): screen + helpers. Signal-path `PathView` (draws with `Th.pc` so every theme applies; inside a View subclass `Y` is android.view.View.Y, so it uses `com.aura.player.Y`), connection / capability / negotiation / resampling / bit-perfect / buffer text blocks tagged VERIFIED / REQUESTED / AVAILABLE / UNKNOWN, controls, USB descriptor reader (UsbManager + permission, UAC1 rates, UAC2 formats), event log, clipboard report.
- `Engine`: `Dac.watch` in the constructor (AudioDeviceCallback log + optional re-negotiation, pref `dac_auto`), `releaseMixer()`.
- `Scr`: Settings entry 11 "DAC Control Center", link at the top of the Output screen.
- No standard Android API changes a DAC's filter / gain / clock, so none is offered.

## 9.7 changes (smooth progress, lock-screen seek fix) — versionCode 43
- `Pl.SmoothSeek` (new, nested in `Pl`): per-frame (`postOnAnimation`) driver for the Now Playing slider and both time labels. Advances with the frame clock, eases towards `Engine.posMs`, glides (260 ms ease-out) after a seek or when the decoder position jumps by more than 1.5 s, follows the finger while scrubbing and holds its own seek target for up to 1 s until the decoder has applied it. Idle (paused) it ticks every 100 ms. The old 120 ms `Main.ticks` entry for this screen was removed.
- `Engine`: `curPos()` (pending seek target, else `posMs`); `seek()` now notifies `svcPos` immediately and 350 ms later; new hook `svcPos`.
- `PlayerService`: `publishState()` / `syncPos()` publish `PlaybackState` with `curPos()`; before, the state was only published when the track or play state changed, so the lock-screen slider kept extrapolating from the old position after a seek.
- `Main.tick`: mini-player strip uses `curPos()`.

## 10.0 changes (DSP Studio, native effects) — versionCode 44
- `aura_core.h` `Peq`: 32 slots, 7 types (peaking, low/high shelf, low-pass, high-pass, notch, all-pass). `Px.java` / `Peq.java` match (parser accepts PK/LSC/HSC/LS/HS/LP/LPQ/HP/HPQ/NO/AP, gain and Q optional).
- `aura_fx.h` (new): `Mailbox` (try-lock parameter hand-over), `GraphicLayout` (ISO 10/15/31 bands; processed by a second `Peq`, `Core::geq()`), `Compressor`, `Saturator`, `DynEq` (4 bands).
- `aura_render.h` processing order: normalisation gain, GEQ, PEQ, convolution, stereo DSP, saturation, dynamic EQ, compressor, true-peak limiter, volume. Everything is skipped (and counted as untouched) in bit-perfect mode. Note: crossfeed moved after convolution; the Java-side balance/width/mono/crossfeed still run before the native stages (linear, so order does not matter).
- JNI: `nGeq`, `nComp`, `nSat`, `nDynEq`, `nFxStats`. Java: `Fx.java` holds state, persistence (`fx_*` prefs), `Fx.send(h)` and all DSP Studio screens; `Sink.Oboe.syncFx()` hands changes to the stream (also on open / recover).
- The classic Java 10-band EQ (`Engine.eqRun`) is skipped while the native GEQ runs (`Fx.geqNative`).
- Main: five tabs (Home, Library, Analyze, DSP, Settings); `Fx.studio()` is the DSP tab. Request code 9 = impulse-response picker.
- Tests: `tools/native-tests/test_fx.cpp` (71 checks), also run under ASan/UBSan in the notebook.

## 10.1 changes (in-app updates) — versionCode 45
- `UpdLogic` (pure rules: JSON, release parsing, versionCode comparison, checksum sources, URL allow-list, rate-limit back-off, APK acceptance) and `UpdNet` (HTTP: ETag/304, redirects with per-hop host check, Range resume) have no Android imports and are desktop-tested by `tools/desktop-tests/UpdTest.java`.
- `Upd` is the Android layer: states, prefs (`upd_*`), dialog, Settings > About > App Updates, download to `getExternalFilesDir("updates")`, SHA-256 + package + versionCode + signing-certificate check, install through a `PackageInstaller` session (system confirmation screen; no FileProvider needed).
- Release contract: stable (not draft / pre-release) release, body contains `versionCode: N`, asset `AMP.C-<ver>.apk` and `AMP.C-<ver>.apk.sha256`. See GITHUB_RELEASE_GUIDE.md.
- Manifest adds INTERNET, ACCESS_NETWORK_STATE, REQUEST_INSTALL_PACKAGES. No signing material is part of the source.

## 10.2 changes (EQ clean-up, scrollable GEQ bands, Back) — versionCode 46
- `Scr.settings()` no longer lists Equalizer / Parametric EQ / DSP; it dispatches by row name (not index). `Scr.eq()` (classic 10-band EQ) is reached only from the Home screen ("Presets" button and the EQ button in Now Playing). `Scr.dspScreen()` and `Peq.screen()` are reached only from the DSP Studio tab.
- `Engine.writeF`: the classic Java EQ is no longer skipped while the native Graphic EQ is on (supersedes the 10.0 note above). `Fx.geqNative` is kept but unused.
- `Fx.studio()`: the "Presets" row (9th) was removed; presets remain in `Fx.geqScreen()` via `presetPanel`.
- `Ui.VSlider.swipeFriendly` (new, used only by the GEQ bands): handle touch is reserved for the slider for the first 4 dp, then a horizontal move calls `requestDisallowInterceptTouchEvent(false)` so the HorizontalScrollView scrolls; touches off the handle never block scrolling; a tap jumps. `thumbOnly` (Peq) and the default mode are untouched.
- `Main.registerBack()` registers one `OnBackInvokedCallback` in `build()` (was registered only while a screen was pushed); `onBackAction()`: pop -> Home tab -> double-press -> `moveTaskToBack`. Manifest: `android:enableOnBackInvokedCallback="true"`.

## 10.3 changes (motion engine + per-theme glass) - versionCode 47
New `Mo.java` (all animations, one on/off rule: `Ui.reduceMotion`). Hooks: `Main.show/push/pop/flash/refresh/build/dispatchTouchEvent/registerBack`,
`Y.seg` (now a `Mo.Pill`), `Y.base` (dialog host `Mo.Frame` + pop-in), `Ui.Tog` (animated `pos`), `Gloss` (per-theme glass), `Pl.player`
(`Mo.text`, `Mo.artPulse`), `Th.Cb` / `Scr` 3D switch (`Mo.themeFade`). Sources stay lambda-free (anonymous classes), as required by tools/build-without-gradle.sh.
Press feedback is one touch observer (`Mo.track`) - it never consumes events. View tags 0x7f7f0a01 / 0x7f7f0a02 are used by Mo for art / tint state.

## 10.9 changes (Audio Lab, spectrum analysis, DSP recovery, EQ sync) - versionCode 53 (source og27)
- Native (additive): `aura_lab.h` (probe / guard counters, FNV-1a), `Core` probe (hash + memcmp of ring input vs device output, producer hash), guard after `postFloat` (NaN / runaway / DC, auto-recover, 3-in-5 s latch),
  `resetState()` on DynEq / StereoDsp / Convolver, `Engine::timestamp`, JNI `nProbe*`, `nGuard*`, `nResetDsp`, `nTimestamp`, self-tests in `aura_labtest.h`. `tools/native-tests/test_lab.cpp` covers them. Bit-perfect still bypasses all DSP.
- Java hooks into existing code (one line each): `Engine` constructor `Drift.start()`, `Engine.writeF` `Bpv.scan` (bit-perfect integer streams) and `Rec.javaGuard` (non bit-perfect), `Sink.Oboe.open` `Nat.nGuardConfig`,
  `Dsp.Acc` creates `Adv` + `Integ.FileCheck` and feeds them in `add` / `finish`, `Spec.run` `Integ.prepare`, `Scr.analyze` third page `AdvUi.render`, `Dac.readUsb` keeps the raw descriptors, Fx overview row "Reset & recovery", DAC screen links.
- New classes: `Lab` (hub + themed helpers: Verdict, Graph, page scaffold), `Bpv`, `Drift` (static monitor), `SigPath`, `Integ`, `Rec`, `DacDx`, `UsbDesc` (pure parser) + `UsbAn` (screen), `Adv` (pure engine) + `AdvUi`.
- Inside `View` subclasses write `com.aura.player.Y` (plain `Y` resolves to `View.Y`).
- EQ sync: `Scr.EQ_SYNC` + `eqBind / eqChanged / eqApply / eqReset`; Home EQ (`Pl`) and Equalizer screen both bind; every change goes through `eqApply` or calls `eqChanged`.
- versionCode jumps 49 -> 53 (10.6 - 10.8 were not released from this line).

## 11 changes (lyrics sync/scroll/select, update dialog at launch) - versionCode 54 (source og28)
- LyrUi.Box: position = Engine.curPos() - native output latency (`lat`, refreshed every 3 s) + user SYNC offset (pref `lyr_off`, +-2000 ms, 100 ms steps) + 40 ms; binary search; tick 70 ms while playing.
- Free scrolling: finger/fling sets `browsing` (programmatic scrolls are told apart via `progUntil`); NOW button or 4 s idle returns to the playing line. Tap = select (+ seek if synced), long-press = copy line.
- LyrParse.fromText honours the LRC `[offset:]` tag. Tested in LyrTest.
- Upd: core updater logic untouched (UpdLogic/UpdNet unchanged). Added foreground tracking (Main.onPause -> Upd.onPause): the dialog is held until the app is in front and shown from onResume; a launch check that failed is retried on return (>20 s).
- Not tested on a device: lyrics touch behaviour and the dialog timing (no emulator here).

## 11.1 (source og29, versionCode 55)
- LyrUi: the ScrollView overrides dispatchTouchEvent to requestDisallowInterceptTouchEvent(true) on DOWN; the old OnTouchListener never saw DOWN when a clickable line consumed it.
- Bpv/Rec self-test lists limited to 3 + a[1] entries.
