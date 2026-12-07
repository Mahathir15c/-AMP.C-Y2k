# AMP.C 9.6 (OG20): DAC Control Center
Builds on 9.5 (OG19). Package, preferences and signing are unchanged; versionCode 42.

## What "true DAC control" means on Android (read this first)
Android gives apps **no API to change a DAC's digital filter, gain stage, clock or internal volume**. Raw USB control transfers to the DAC's audio interface are blocked while Android's own USB-audio driver owns it, and forcing the interface away would silence playback. So 9.6 offers every control that is real and clearly labels the rest. For EPZ TP35 Pro filters use the maker's app (WalkPlay).

## What the DAC Control Center does (Settings → DAC Control Center, or the first row of Audio output)
- **Signal-path picture** (Source → Aura → Output → Android → DAC) with status colours; drawn through the theme engine, so it follows all four themes (and flat/3D mode).
- **Tags on every line:** VERIFIED (read back from Android / the stream), REQUESTED (Aura asked, platform decides), AVAILABLE (offered), UNKNOWN (not reported).
- Connection: name, device id, address, connected time, connect / disconnect counters, event log (AudioDeviceCallback, works even when the screen is closed).
- Capabilities: formats × rates × channels from Android's audio profiles; bit-perfect modes offered.
- Requested vs actual: source rate, requested rate / bit-perfect / exclusive, granted rate / channels / format / API / share mode / MMAP, Android hardware rate, bit-perfect mixer attributes actually set.
- Resampling: Aura (source vs output rate), Oboe converter (off), Android mixer (hardware rate differs).
- DSP and bit-perfect eligibility with native-core evidence (blocks modified / total).
- Buffer, latency, queue fill, underflows, xruns, callback timing.
- **Controls (all real):** bit-perfect request, exclusive request, latency mode, Android media volume (with dB readout from Android), re-negotiate now, reset DAC bit-perfect route, auto re-negotiate when a DAC is plugged in, copy report.
- **USB descriptors:** after Android's USB permission prompt, reads the DAC's descriptors: playback alt settings, channels, slot / valid bits, UAC1 sample rates, UAC2 formats (PCM / float / raw-DSD). UAC2 rates are not in descriptors, so they are not invented.

## Not done in 9.6 (unchanged from the 9.5 list)
Aqua square-corner fix, 3D rebuild, spectrum screen, animation pass, wiring the 9.5 native DSP blocks into screens, ALAC/APE/WavPack/DST.

## Build
Open `AMP.C_Build_og20.ipynb` in Colab, run cells 1-5 as before (the cell 5 secret-scan bug is fixed). Output: `AMP.C-9_6.apk` and `AMP.C-source_og20.zip`.
