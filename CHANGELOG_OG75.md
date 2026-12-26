# AMP.C 18.6 (OG75) - AMP360

- New: AMP360 spatial engine, switch and three styles (Natural / Immersive / Wide) on the Home screen. For headphones / IEMs.
- Dolby Atmos ADM BWF masters (.wav): bed and moving objects are placed from the file's own metadata.
- E-AC-3 / AC-3 / TrueHD (.ec3 .ac3 .thd, also in .m4a/.mp4/.mkv) now decode through a bundled FFmpeg. For Atmos streams only the
  5.1 / 7.1 bed is decoded; the objects (JOC) are not.
- Stereo files: direct / ambience split upmixed to a virtual 7.0.4 layout, same renderer.
- Fixed: files with more than two channels played only the first two (centre and surrounds were lost).
- While AMP360 is on, DSD plays as PCM. Bit-perfect playback bypasses AMP360. Stream player is not processed.
- Tested on a computer only (renderer, ADM reader, decoder, Java compile against API 23 stubs). No Android build or phone test yet.
- AMP360 is not a Dolby product and is not certified by or equivalent to the Dolby Atmos renderer.
