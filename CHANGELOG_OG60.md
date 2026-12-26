# AMP.C 15.5 (OG60)

- Build fix: the desktop test stub of Main had no getCacheDir(), so the YouTube cache code (og58) stopped the JS runtime tests from compiling in the Colab build (test 18 then failed with NoClassDefFoundError). Stub added; all 18 JS tests and the Subsonic tests pass.
- Everything from og59 (Stage 3D spatial audio) and og58 (YouTube cache playback) is included.
