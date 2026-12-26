# AMP.C 15.3 (OG58)

- Fixed: YouTube songs that never start. The song is now fetched to the app cache first (1 MB pieces, which YouTube always serves) and played from the local file, so Android MediaPlayer no longer streams live from googlevideo. If the download fails it falls back to the old proxy, then to the direct address.
- Cache keeps the newest 12 songs.
