# Changelog 9.6 (OG20) → 9.7 (OG20.1)
versionCode 42 → 43.
## Added
- `Pl.SmoothSeek`: Now Playing slider and time labels animate every frame (YouTube style), glide after a seek, and show live times while scrubbing.
## Fixed
- Lock screen / notification slider did not move back after seeking back (PlaybackState was not republished on seek). `Engine.seek` now triggers an immediate position update, `PlayerService` uses the pending seek target.
- Mini-player progress strip uses the pending seek target too.
## Notebook
- `AMP.C_Build_og20.1.ipynb`: titles and file names updated; output names are AMP.C-9_7.apk and AMP.C-source_og20.1.zip.
