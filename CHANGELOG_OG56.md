# AMP.C 15.1 (OG56)

## Fixed
- **"This stream could not be played (1/-2147483648)"**: the error now says why. After Android's player fails, AMP.C asks the server what it really sends and reports it (expired or refused link, a web page or JSON instead of audio, a DASH manifest, no internet). The raw code stays in brackets.
- Failed streams get automatic retries: YouTube Opus -> AAC (as before), then the direct address without the loopback proxy; other sources get one fresh retry.
- **Queue text unreadable** in the Stream player: the Queue / Stop / Open in TIDAL rows (and "Empty") were dark ink on the dark LCD panel. They now use the light LCD colours in every theme. No theme code was touched.

## New
- **YouTube audio quality selector** (Stream > search page > AUDIO QUALITY): Best available, Best AAC (m4a), Standard (~128 kbps), Data saver. Saved across restarts, applies from the next song.

## Version
15.1, versionCode 84, source og56.
