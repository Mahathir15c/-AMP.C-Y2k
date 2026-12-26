# AMP.C 15.8 (OG63)

## Fixed
- **Reverb crackle ("jhir jhir") in Hall, Cathedral and the other long presets.** Measured with a host test: the wet signal was 1.7x louder than the dry signal at the Hall preset and up to 5x at long decays, so loud tracks went over full scale and the audio device clipped them. The wet level is now normalised for decay, room size and damping (flat within about +1.7 / -0.9 dB over the whole range).
- Reverb tank reads use 4-point Hermite interpolation (less treble loss and modulation noise than linear) and the pre-delay is fractional and smoothed (no click when the slider moves).

## New / tuned
- **Automatic safety limiter** (all float, non-bit-perfect playback). When any effect has altered the signal, a look-ahead true-peak limiter (ceiling -0.3 dBFS, 1.5 ms, 90 ms release) stays in the path for the rest of the stream. It runs after the DSP guard, so a runaway or NaN filter is still detected and reset instead of being hidden by the limiter. Bit-exact while the signal is under the ceiling; the user's own limiter replaces it when switched on; skipped in bit-perfect mode. Host test: reverb mix 0.5, decay 6 s on a loud track peaks at 0.966 instead of 1.6.
- **Audio thread**: flush-to-zero for denormals (arm64 and x86_64) so decaying filter / reverb tails never slow the callback, and the decoder-to-output ring is 500 ms (was 200 ms). The start-up / recovery thresholds (30 ms / 80 ms) are unchanged: a longer start-up queue was tried and reverted because it breaks the native underflow tests.
- **Bit-perfect (USB DAC)**: Android's request is retried (a new stream used to be refused while the old one was closing) and the app waits until Android reports the new mixer before opening the stream. A message appears on screen: "BIT-PERFECT ON - 24-bit - 96 kHz", or why it is not possible, including the rates at which the DAC does offer bit-perfect (for example "offers bit-perfect at: 48 / 96 / 192 kHz"). Bit-perfect still needs a USB DAC that offers Android's bit-perfect mixer at the file's rate; Android does not resample in that mode.

## Not changed
- Stage and 8D engines (they are covered by the safety limiter).

## Build
- Version 15.8, versionCode 91, source og63.
