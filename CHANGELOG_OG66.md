# AMP.C 15.11 (OG66)

Includes everything from 15.10 (OG65) and earlier.

## Fixed: shuffle (GitHub issue "shuffle does too much shuffling")
Reported: once you shuffle you cannot go to the previous song; Previous also shuffles; songs repeat even if repeat is off.

Cause: Next picked a random queue index every time with no memory, and Previous went to the song above the current one in the list.

Now (new `Shuf` class, used by the library player `Engine` and by `StreamPlayer`):
- Every song plays once before any song repeats (a song is "done" when it starts playing).
- Repeat OFF: the shuffle ends after the last song. Repeat ALL: a new round starts (never the same song twice in a row). Repeat ONE is unchanged.
- The next song is chosen once and kept, so the gapless pre-load and the real Next agree.
- Previous (after the first 3 seconds of a song it still restarts the song): goes back through the songs that were really played, one by one. With no history it restarts the song.
- Switching shuffle on starts a new round that begins with the song that is playing. Songs added to the queue join the current round.
- Without shuffle nothing changes.

Test: `tools/desktop-tests/ShufTest.java` (pure Java, 200 randomised queues: every song once, round ends with repeat off, peek equals next, repeat-all rounds, history walk-back). It is run by Cell 3 of the notebook.

## Build
- Version 15.11, versionCode 94, source og66.
- The whole project was compiled here against the Android 34 `android.jar` (NewPipe wrapper replaced by the test stub): no errors.
