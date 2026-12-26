# AMP.C 14.7 (OG53)
- Back: inside Stream > Add-ons, Back now goes one step up (add-on page -> list) instead of jumping to Home.
- YouTube account (Stream > Add-ons): "Sign in with Google" (Google's own page in a WebView; only the YouTube session cookie is kept, sealed with the Keystore), "Continue as guest", "Sign out".
- Guest mode: YouTube (quick) now tries several YouTube clients in turn instead of stopping at the first "Please sign in".
- YouTube add-ons (installed YouTube Music extension + built-in) can no longer be removed; only the Enabled switch remains.
- 14.8: YouTube streams prefer AAC/m4a (Opus stalled on BUFFERING in MediaPlayer) and send the matching User-Agent.
- 14.9: YouTube plays through a loopback ranged proxy (YtProxy) and uses the highest-bitrate audio (max quality); fixes endless buffering.
- 14.10 (OG54): if Android's player rejects an Opus/WebM YouTube stream, the song is re-requested as AAC (m4a) automatically. Error now shows what/extra.
