# AMP.C 19.0 (OG79) report, 2026-12-26

Nothing is "completed": no APK was built and nothing ran on a phone.

## Changed
- AMP360 card is now directly below the Equalizer card (which includes Parametric EQ) and opens/closes; closed by default.
- Head tracking: phone-rotation fallback removed. Uses only a dynamic head-tracker sensor, with Bluetooth media routing.
  Head / Recentre buttons appear only after that sensor has delivered data. On by default. Listener stops about 3 s after audio stops asking.

## Head tracking limit
Android documents this sensor, but many phones give it only to the system, not to apps like AMP.C. On those phones the
buttons stay hidden even if the earbuds have a sensor. The system Spatializer would use it, but not with AMP.C's renderer.
Yaw only (no pitch or roll). Latency and battery are not measured. With exclusive USB output while earbuds are also
connected, the Bluetooth route check may be wrong.

## Checks on this PC
| Check | Result |
|---|---|
| App sources compile against an android-36 jar (public GitHub mirror) | No errors except NpYt.java and StemEngine.java, whose third-party libraries are absent |
| HeadMathTest, test_amp360, test_sofa, test_ffdec, render comparison, slider gesture | PASS |
| BpvTest, DriftTest, IntegTest, SrcTest | FAIL: compile errors (third-party libraries absent) |
| ObjStreamTest (Atmos objects) | NOT RUN: no Rust here. Object code unchanged since OG78 |
| verify_apk.py test | SKIP |
| APK build, notebook in Colab, GitHub Actions | NOT RUN |
| Phone playback, Bluetooth head tracking, USB DAC, commercial Atmos samples | NOT TESTED |

## Format status (unchanged from OG78)
| Format | Status |
|---|---|
| E-AC-3 JOC, TrueHD Atmos | Object decoding by oadec (open source, not Dolby); tested on a PC with test files only |
| ADM BWF | Objects; PC tested |
| 5.1 / 7.1 / stereo | PC tested |
| AC-4 | Experimental, untested, no objects |
| IMF IAB, DAMF | Unsupported |

No Dolby licence or SDK is included and no patent rights are granted. AMP360 is not a Dolby product.

## To test on a phone
1. Build with the notebook. Open Home: AMP360 should be under the Equalizer.
2. Connect head-tracking earbuds, open AMP360, play music. If Head / Recentre never appear, run
   `adb shell dumpsys sensorservice | grep -i head` and send the output.
3. If they appear: turn your head left; a centre voice should move toward your right ear.
