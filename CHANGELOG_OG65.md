# AMP.C 15.10 (OG65)

Includes everything from 15.9 (OG64) and 15.8 (OG63).

## New themes
- **Digital Touch** (theme 10): silver bevelled panels, grey-green LCD plates, dark ink, brown trim, light silver buttons and selected tabs, teal-dark toggles.
- **Retrofunk** (theme 11): brown frame, cream panels, amber trim, dark navy-teal buttons with cream icons, amber selected tabs, knobs and fills.
- Both are drawn by the same `Pix` pixel renderer as Retro Pixel (now three colour skins: `Pix.EMERALD`, `Pix.DIGITAL`, `Pix.RETRO`) and follow the 3D switch: OFF = flat 2D pixel art, ON = dimensional pixel art (bevels, banded shading, glints, rivets, scanlines).
- The colours were read from the two Winamp skins you supplied (Digital Touch 2 by The-Walker, Retrogliceron / Retrofunk) and from their playlist colour files. **No bitmap from either skin is used or bundled**; the surfaces are drawn by code, so no third-party artwork is copied into the app or the repository.
- Colour roles: every colour token of the app has a hand-made surface colour and ink colour per theme (`Th.DTS/DTI`, `Th.RGS/RGI`), so all screens (player, library, equalizer, playlist, settings, dialogs) follow automatically. On these two light themes all text is dark ink.

## Text
- Pixel themes (Retro Pixel, Digital Touch, Retrofunk): the VT323 text font is drawn slightly bold (`setFakeBoldText`) for readability; labels stay Silkscreen Bold.

## Not changed
- Aura Green and all earlier themes.
- The layout of the original Winamp windows is not rebuilt; the themes restyle the existing screens.

## Build
- Version 15.10, versionCode 93, source og65.
