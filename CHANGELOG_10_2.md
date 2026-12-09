# AMP.C 10.2 (versionCode 46, source og23) - EQ clean-up, scrollable Graphic EQ bands, Back button

Settings
- Removed from Settings: Equalizer, Parametric EQ, DSP (DSP Studio already has the Parametric EQ and the stereo DSP page "Spatial / crossfeed / stereo").
- Settings now lists: Audio output & USB DAC, Playback, Analysis & visualization, Library, Appearance & performance, Diagnostics, DXD & large WAV, About, DAC Control Center.

Equalizers are now separate
- Home screen: the classic 10-band Equalizer (switch, sliders, "Presets" button -> its own screen) is the only classic EQ. Its settings are unchanged (same saved values).
- DSP Studio: the Graphic EQ (10 / 15 / 31 bands, pre-amp, graph, presets inside its screen) is a different effect.
- They no longer switch each other off: before 10.2 the classic EQ was skipped while the Graphic EQ was on. Now each runs when its own switch is on (both on = both applied; both have headroom / pre-amp controls).
- DSP Studio: the extra "Presets" row was removed (it opened the Graphic EQ screen a second time).

Graphic EQ - BANDS (dB)
- The row scrolls horizontally: swipe left / right to reach every band. Slider size is unchanged (34 dp wide for 31 bands, 40 dp otherwise, 170 dp high).
- Drag a handle up / down to set a band; a sideways swipe (even one that starts on a handle) scrolls; a swipe that starts on the track scrolls; a tap on the track jumps the handle there.

Back button / gesture
- Always handled by the app: closes the top screen -> otherwise goes to Home -> on Home shows "PRESS BACK AGAIN TO MINIMISE" and the second press (within 2 s) minimises the app (playback continues). It no longer closes the app from a tab or sub-screen.

Not changed: audio engine, native DSP, DAC / bit-perfect code, themes, updater (10.1).
