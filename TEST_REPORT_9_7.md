# Test report 9.7
## Run
- `Pl.java`, `PlayerService.java`, `Engine.java` parsed with javac (no Android SDK available here): no syntax errors; the only remaining errors are unresolved Android symbols.
- Notebook JSON validity and cell 5 naming logic checked.
## Not run
- Gradle build and any on-device behaviour (smoothness at 60/120 Hz, scrubbing, lock-screen seek on your Android version). Needs your phone.
## Please check on the phone
Play a song: slider and times should move continuously. Drag the slider: times follow the finger. Lock the phone, drag the slider back on the lock screen / notification: audio and slider should both jump back and then keep moving. Try pause + seek, and next/prev.
