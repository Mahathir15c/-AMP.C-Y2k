# AMP.C 15.2 (OG57)

- Fixed: a YouTube stream stuck on "BUFFERING STREAM..." forever. After 12 seconds the player now treats it as a failure and runs the fallbacks (AAC, then direct address without the proxy), then shows the reason.
