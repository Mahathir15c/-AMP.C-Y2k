# AMP.C 15.4 (OG59)

## New: Stage (3D spatial audio) in Audio Lab > DSP Studio
- Native engine (aura_stage.h, runs in the Oboe audio callback, after the stereo DSP): the sound is split into six sources - Left / Right (side signal), Center, Vocal (250 Hz - 4 kHz), Subwoofer (< 120 Hz) and Ambience (room reverb) - and each is placed in a virtual 8 x 8 x 3 m room around you.
- Binaural rendering: inter-aural time difference, head shadow (level + low-pass on the far ear), distance gain, rear / elevation high-frequency cue, plus a 4-comb + 2-allpass room reverb (size, damping, mix).
- Drag the sources and the listener in a 3D room (rotate with one finger, pinch to zoom). Sliders for exact position, height, level; listener facing.
- Presets: Studio, Concert, Club, Intimate. "3D amount" blends with the original stereo.
- Retro display skin (default): phosphor-green CRT wireframe, scanlines, vignette, text read-out, pixel sources, drifting dust and a particle stream from every source to your head. Modern skin: soft glowing spheres.
- Skipped in bit-perfect mode. Host test: tools/native-tests/test_stage.cpp.

## Includes og58
- YouTube songs are downloaded to the app cache first, then played from the file (fixes "BUFFERING STREAM" forever).
- 12 second start timeout with fallbacks, clear stream errors, readable Stream queue text, YouTube quality selector.

## Version
15.4, versionCode 87, source og59.
