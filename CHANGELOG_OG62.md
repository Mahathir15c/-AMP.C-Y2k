# AMP.C 15.7 (OG62)

## Fixed
- **8D audio / Reverb screen glitch**: every button (presets, mode, direction) rebuilt the screen with pop() + push(), which replayed two slide animations and, with quick taps, stacked half-finished screens (the double-screen picture in the report). The screen is now swapped in place with no animation and keeps its scroll position (`Main.replaceTop`). The Stream queue had the same pattern and uses it too.
- **Frozen app after leaving and coming back** (no button worked, music did not start): a slide-out animation that was interrupted left an invisible, clickable layer over the whole app. `Mo.popOut` now always removes its screen (timer safety net) and `Main.onResume` sweeps any orphan layer, restarts the UI tick and puts every screen back at rest. The orbit preview also stops drawing while the app is in the background.
- **YouTube Music "buffering / did not start within 12 seconds (blocked)"**: YouTube now answers the old hand-written InnerTube calls (ANDROID_MUSIC / VR / IOS clients) with addresses that stall or return 403. Search and playback now go through **NewPipeExtractor** (open source, GPL-3.0, https://github.com/TeamNewPipe/NewPipeExtractor): it deciphers protected streams, removes the throttling parameter and picks a working client. Each candidate address is probed with a 1 KB ranged request before it is used, then downloaded to the cache and played from the file (existing og58 path). The previous resolver is kept as a fallback, and the final error now includes the reason.

## Build
- New dependency `com.github.TeamNewPipe:NewPipeExtractor:v0.27.1` from JitPack (needs internet in the Colab build). To update when YouTube changes again, change the tag in `app/build.gradle`.
- Version 15.7, versionCode 90, source og62.
