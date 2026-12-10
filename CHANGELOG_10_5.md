# AMP.C 10.5 (versionCode 49, source og26) - lyrics from metadata

## New
- **Lyrics panel on the Player screen** (under the shuffle / repeat / EQ row). It appears only when the playing file has lyrics in its metadata and is hidden otherwise.
- Read from the file itself (no internet, nothing bundled): **MP3** (ID3v2.2 / 2.3 / 2.4: USLT, ULT, SYLT), **FLAC** (Vorbis comment LYRICS,
  UNSYNCEDLYRICS, SYNCEDLYRICS; also FLAC with an ID3 tag in front), **M4A / MP4** (the (c)lyr atom).
- **Bangla, Hindi, English, Urdu**: decoded as real Unicode (UTF-8, UTF-16 LE/BE, ISO-8859-1 with a UTF-8 check, because many taggers write UTF-8 into a
  field marked ISO-8859-1). Lines are centred and each line chooses its own direction, so Urdu reads right-to-left. The system font is used (it has the
  Bangla, Devanagari and Arabic glyphs) with full line padding so Bangla / Hindi marks are not clipped.
- **Synced lyrics**: LRC time tags inside the lyrics tag ([mm:ss.xx]) or an ID3 SYLT frame. The current line is highlighted and scrolls with the music
  (it stops auto-scrolling for 3 s while you touch the lyrics); tap a line to jump to it. Unsynced lyrics are shown as plain text.

## Not included
- OGG / Opus / WMA / WAV tags, and separate `.lrc` files next to the song (Android does not let the app read them through the media library). Say if you need them.
- No lyrics are downloaded or stored by the app.
