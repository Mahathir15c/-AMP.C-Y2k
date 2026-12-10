# AMP.C 10.3 (versionCode 47, source og24) - smooth motion + theme polish

Scope: UI only. Audio engine, native code, DSP, DAC / bit-perfect, library, updater and every setting are untouched. No option, button or
screen was removed or moved; all saved settings keep their keys and values.

Motion (new class `Mo`, used by every theme; Settings > Appearance & performance > Reduce motion turns all of it off)
- Tabs (Home / Library / Analyze / DSP / Settings): the old page slides out and the new one slides in, in the direction of the tab order.
- Screens (Player, Queue, Settings sub-screens, EQ ...): iOS-style slide over with the screen below moving back (parallax); closing slides out.
- Back gesture: predictive back - the top screen follows the finger, the one below slides back in; cancel springs back. The 10.2 Back logic
  (close screen -> Home -> "press back again" -> minimise) is unchanged.
- Bottom navigation + every segmented control (including the theme picker): a glossy pill slides to the tapped item, leading edge first.
  The selected nav icon pops; label colours cross-fade.
- Switches: knob slides with a small spring and the track colour cross-fades.
- Every tappable view (buttons, rows, nav items, mini player, dialog buttons): small press dip and spring release. Observed only; touches are
  never consumed, so scrolling, sliders and clicks behave exactly as before.
- Dialogs ease in; toasts ("PRESS BACK AGAIN ...") rise in and float away; the mini player rises in when a track starts; mini-player and
  Now Playing titles fade in on a track change; Now Playing cover art is full size while playing and 88 % while paused (springs back on play).
- Changing theme or the 3D switch fades the rebuilt UI in.

Themes
- Glass is now tuned per theme (opacity, reflection tint/strength, bottom shade, chrome edge): Noir = dense enamel with a faint neon inner glow;
  Aqua = clear glass with light collecting at the bottom; Egypt = solid bronze with an engraved gold hairline; Green = unchanged look.
- Durations have a per-theme factor: Noir 0.88x, Green 1x, Aqua 1.08x, Egypt 1.12x.
- Aqua secondary text colour darkened (contrast on the light panels 4.1:1 -> 5.4:1). All other text / background pairs were checked in all four
  themes (lowest 4.8:1 on the main surfaces).
- 3D switch: unchanged behaviour - off = flat 2D in every theme.

Not changed: palettes of the other themes, decoration drawings (Noir grid, Egypt hieroglyphs, Aqua bubbles), layouts, list rows.
