# AMP.C 11 (source og28, versionCode 54)

## Lyrics
- Exact sync: highlight follows what is audible (decoder position minus output latency), 70 ms refresh, binary-search line lookup.
- SYNC - / + control (100 ms steps, saved; tap the value to reset) for tracks whose tags are slightly early or late.
- Scroll up and down freely; NOW button / 4 s idle returns to the playing line.
- Tap a line to select it (jumps there if synced); hold to copy it. Works for plain lyrics too.
- LRC `[offset:]` tag supported.

## Update dialog
- Opens automatically at app start when a newer release exists. If the check finishes while the app is in the background, or the first check fails (no network), the dialog is shown / the check retried when you return to the app.
- UpdLogic / UpdNet (core update logic) not changed.

## Unchanged
All 10.9 features (Audio Lab, spectrum, DSP recovery, EQ sync) and the 10.3-10.5 fixes.
- Fixed: Bpv/Rec self-test lists printed unused array slots as 'FAIL case 7..20' (display only; the native result was PASS 7 of 7).

# 11.1 (source og29, versionCode 55)
- Fix: lyrics could not be scrolled when the finger started on a line (the page behind stole the drag). The lyrics box now claims the gesture in dispatchTouchEvent.
