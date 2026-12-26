# AMP.C 15.9 (OG64)

Includes everything from 15.8 (OG63): reverb level fix, automatic safety limiter, bit-perfect messages, audio-thread tuning.

## New: Retro Pixel theme (theme 9)
Select it in Settings > Appearance & performance > Theme > Retro Pixel. Aura Green and the other eight themes are untouched (every change is guarded by `Th.t == 9`).

- **Look** (from the supplied emerald Winamp-style skin): dark emerald / teal bodies, aqua LCD text, amber buttons and knobs, black pixel slots, dotted title strips, LCD grid. Pixel fonts: VT323 (text) and Silkscreen Bold (labels), both SIL OFL, bundled in `assets/fonts/`.
- **Every surface** (panels, bars, buttons, dialogs, LCD plates, segmented controls, nav pill) is drawn by the new `Pix` drawable: hard-edged "art pixels" (about 1.5 dp, same size on every screen and refresh rate), stair-stepped corners, no anti-aliasing, no rounded corners.
- **3D switch OFF** = flat 2D pixel art: one fill colour per surface and a 1-pixel outline.
- **3D switch ON** = dimensional pixel art: hard colour bands instead of a smooth gradient, light top/left and dark bottom/right bevel (reversed for pressed buttons and sunken screens), glint pixels, dithered lower edge, amber rivets on panels, scanlines on LCD plates, banded ambient light on the background.
- The same layout and behaviour in both modes; only the drawing changes.
- Custom controls: toggle switch (square slot, knob steps in whole pixels), 10-band EQ slider (black slot, teal level bar, amber square knob), seek bars (black slot, amber fill, amber knob), buttons (amber with dark icons / text).
- Colours use a hand-made palette per colour role (Th.PXS / Th.PXI) so every screen (player, library, equalizer, playlist, settings, dialogs) follows the theme automatically; the Spectrum screen draws with the same palette and is otherwise untouched.
- Performance: only plain rectangles and a few cached tiles, no per-frame bitmaps or blur.

## Known limits
- The layout of the reference skin (Winamp-style stacked player / EQ / playlist windows) is not rebuilt: the theme restyles the existing screens.
- Some headings set their own font in code and keep the default font.

## Build
- Version 15.9, versionCode 92, source og64. New files: `Pix.java`, `assets/fonts/*`.
