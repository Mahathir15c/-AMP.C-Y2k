# AMP.C 15.6 (OG61)

## New in Audio Lab > DSP Studio
- **Reverb** (native, runs at the file's full sample rate): 8-line feedback delay network (Householder matrix) with modulated delay lines, input diffusion, pre-delay (0-250 ms), early reflections, separate bass / mid / treble decay (RT60 0.2-15 s), room size, wet low-cut / high-cut, stereo width and an equal-power mix. Presets: Room, Studio, Hall, Cathedral, Plate, Dream. Tail time is identical at 44.1 ... 352.8 kHz (host test). About 3 % CPU at 192 kHz.
- **8D audio** (native): the mid signal orbits your head as one binaural source (ear delay, head shadow, distance, front / back and height colour); the side signal stays as two swaying ambience sources; bass stays centred. Modes: Circle, Pendulum, Ping-pong, Wobble, Helix; speed 1-40 s per turn, radius, height, direction, amount, side ambience, bass keep. Presets: Classic 8D, Slow dream, Fast spin, Ping-pong. Live orbit preview (retro or modern skin).
- Chain order: ... Stereo DSP -> Stage -> 8D -> Reverb -> Saturation -> Dynamic EQ -> Compressor -> True-peak limiter. All float32 inside, so 24-bit / 32-bit float FLAC keeps its precision.
- **DSD**: while Stage, 8D or Reverb is on, DSD files are converted to PCM (16:1 Kaiser FIR) instead of DoP, because DoP is bit-perfect and cannot be processed. Takes effect from the next DSD track.
- Host tests: tools/native-tests/test_reverb8d.cpp (decay time, finite output at 44.1-352.8 kHz, orbit direction, bass centring, amount 0 = untouched).

## Version
15.6, versionCode 89, source og61.
