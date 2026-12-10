# AMP.C 10.9 (versionCode 53, source og27) - Audio Lab, spectrum analysis, DSP recovery

## Fixed
- **Home-screen Equalizer**: it now has a **Reset** button (sets all bands flat and shows the preset name). Changing, resetting, loading, saving, renaming or deleting a preset in the
  Equalizer / Presets screen now updates the Home equalizer (sliders, ON/OFF switch, preset name) and the other way round. Both screens read and write one shared state
  (`Scr.eqApply / eqReset / eqChanged`); the screens refresh while visible and detach their listeners when closed.

## New: Audio Lab (Settings > Audio Lab, also linked from DAC Control Center and DSP Studio)
1. **Bit-perfect verification**: the native audio callback hashes the bytes it takes from the ring and compares them with the bytes it gives to the device (sample by sample,
   count of modified frames / samples, largest difference). It also hashes what the decoder wrote (transport check), scans the float to integer conversion for values that
   are not on the output word grid (24-bit file in a 16-bit stream, lossy decode), and checks Android's reported hardware rate and bit-perfect mixer mode. The verdict
   says VERIFIED only when Aura's side is proven and Android agrees; otherwise it says what is missing. A built-in self-test runs positive controls (volume and EQ must be flagged).
2. **USB DAC capability analyzer**: structured UAC1 / UAC2 descriptor parser (clock sources / selectors, terminals, feature units, every streaming alternate setting, endpoint sync type,
   feedback endpoint, packet size and bandwidth ceiling, native-DSD flag, hardware volume) with a cross-check against what Android reports. Read-only: no class request is sent.
3. **Clock drift monitor**: audio-stream timestamps (Oboe or AudioTrack) against the system clock every 250 ms; 60 s and whole-session least-squares drift in ppm, timestamp jitter,
   accumulated offset, 5-minute history graphs, hold and reset. Survives theme changes (static).
4. **Live signal path inspector**: file, decoder, sample-rate stage, Aura DSP (each active effect named), measured sample change, output format, engine, Android route, DAC, each marked
   transparent / changes the sound. Tap the path picture in the DAC Control Center to open it.
5. **Audio integrity analyzer**: live probe (clipped samples, hard jumps, dropouts, DC, NaN, underrun silence) and a whole-file check. For FLAC the decoded PCM is hashed with MD5 and
   compared with the MD5 the encoder stored in the file.
6. **Advanced track spectrum analysis** (Analyze > Spectrum): decodes the WHOLE file offline (same pass as Fidelity / Mastering). Welch spectrum (8192-pt, L / R / Mid / Side, average and peak hold),
   spectrogram (log or linear, zoom, pan, tap readout, three dynamic ranges), level timeline, octave and third-octave distribution, centroid / roll-off / flatness / bandwidth / noise floor,
   level percentiles, goniometer, L/R correlation over time, coherence vs frequency, balance per octave, mono fold-down.
7. **DSP chain reset and automatic recovery**: every audio block is checked for NaN / Inf, runaway level and DC runaway. With recovery on, a bad block is replaced by the unprocessed signal and
   every DSP stage forgets its memory; three faults in 5 s bypass the chain until you reset. Java filters are guarded the same way. Manual "Reset DSP memory", "Restore all DSP defaults"
   (two-tap), event log, and a recovery self-test that injects real faults into a real native chain.
8. **DAC output diagnostics**: format matrix (rate x sample format, strict, exclusive then shared), left / right channel test, 10 / 30 / 60 s stability soak with underrun / xrun counts, volume path.
   Tests refuse to run while a track is playing.

## Not changed
Updater, themes, lyrics, haptics, motion engine, quality badge, Back handling and everything fixed in 10.3 - 10.5 are untouched (the updater files are byte-identical to og26).
Bit-perfect mode still bypasses all DSP. The native probe costs about 0.4 % of one core at 192 kHz stereo float.

## Limits (stated in the app too)
An Android app cannot see the HAL or the USB wire, and cannot measure the DAC's electrical jitter. Verification therefore ends at what Aura hands to Android plus what Android reports.
