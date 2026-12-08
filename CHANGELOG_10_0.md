# Changelog 9.7 (OG20.1) → 10.0 (OG21)
versionCode 43 → 44. Base: the working 9.7 project (OG20 plus the 9.7 seek fixes).
## Added
- DSP Studio tab with master switch, live signal-chain picture and a detail screen per block.
- Parametric EQ: 32 filters, 7 types, per-filter ON/OFF and RESET, undo / redo, graph first, type-specific node shapes.
- Graphic EQ: 10 / 15 / 31 bands, independent settings per layout, pre-amp, auto pre-amp, response graph, built-in + saved presets, text export / import.
- Compressor, 4-band Dynamic EQ, saturation, true-peak limiter controls, live gain-reduction readout.
- FIR convolution screen: WAV impulse-response loader, gain, normalise, info.
- Native: `aura_fx.h`, JNI `nGeq/nComp/nSat/nDynEq/nFxStats`, documented processing order.
- `tools/native-tests/test_fx.cpp`: 71 checks.
## Changed
- Bottom navigation has five tabs. The classic 10-band Equalizer is skipped while the native Graphic EQ is on.
## Not in this release (see TEST_REPORT_10_0.md)
- Bundled headphone database / automatic AutoEQ fitting, HRTF, new formats (ALAC, APE, WavPack, AIFF, CUE, DST), library database, analysis tabs, DAC Control Center expansion, Home / Now Playing redesign.
