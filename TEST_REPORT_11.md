# AMP.C 11.1 test report

Sandbox only (no Android SDK/NDK: no APK build, no device run):
- Java tree compiled against android.jar 34: 552 classes, 0 errors, lambda guard clean.
- Desktop tests PASS: LyrTest (incl. [offset:] tag), UpdTest 93, Upd104Test; earlier Adv/UsbDesc/Drift/Bpv/Integ unchanged and passing.
- Native sources unchanged since 10.9.

NOT tested: lyrics scrolling/tapping on a real phone (the 11.1 fix targets the touch path), update-dialog timing, the four themes visually.
