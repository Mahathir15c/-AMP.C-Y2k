# AMP.C 10.4 (versionCode 48, source og25) - quality badge, haptics, always-on update prompt, stuck-playback fix

## New
- **Quality badge** in the top-right corner of the cover on the Player screen. Shown only while a track is loaded; colour by class:
  `CD 16/44.1` (green), `24-BIT 24/48` (cyan), `HI-RES 24/96` (gold, also 16-bit above 48 kHz), `DXD 24/352.8` (gold), `DSD64 / DSD128 ...` (violet),
  `MP3 / AAC / OGG / OPUS LOSSY` (amber). A lossless file whose bit depth cannot be read (e.g. ALAC) is tagged neutral `LOSSLESS 44.1k` - never "CD".
  The depth comes from the FLAC / WAV header, not from the decoder (the decoder always outputs float32).
- **Haptic feedback**: soft tick on every tap, stronger confirm on play / pause, switch on / off clicks, fine ticks while dragging sliders and the
  seek bar (one per 5 s of music). Rate-limited, uses the phone's own haptic effects, follows Android's touch-feedback setting.
  Settings > Appearance & performance > **Haptic feedback** switches it off. Works with Reduce motion on.
- **Update prompt on every launch**: the app asks GitHub a few seconds after start (cheap ETag request), again every 3 h while running and when you
  come back after 10+ minutes. A newer release opens the Update dialog by itself. An update found earlier is offered again 1.8 s after launch even
  before the network answers. "Remind me later" now lasts only until the next launch.

## Fixed
- **Song starts paused / stuck near 0:01, or the whole app freezes.** Causes found in the code:
  1. `Engine.play()` paused + flushed the old audio stream on the UI thread. That call waits for the stream lock, which the playback thread held
     while closing the previous stream (a slow native close, worst on 96 kHz FLAC resampled by Android). Now done on the playback thread.
  2. `Sink.Oboe.release()` held the same lock for the whole native close, so every UI poll (visualizer, position, underruns) blocked too. The lock
     is now released before the native close.
  3. Rapid taps queued one start per tap; stale starts are now dropped.
  4. A short sound from another app (focus "duck") paused the player and relied on a gain callback to resume. Android already lowers the volume
     itself, so this event is ignored.
- **Updater could refuse a valid release** when the files were renamed by the phone / GitHub: `AMP.C-10.4.apk` -> `AMP_C-10_4.apk`,
  `.apk.sha256` -> `_apk.sha256`. The checksum file is now matched under both names (the hash is still verified against the downloaded APK).

## Not changed
Audio decoding / DSP / bit-perfect logic, library, themes, all saved settings and their keys.
