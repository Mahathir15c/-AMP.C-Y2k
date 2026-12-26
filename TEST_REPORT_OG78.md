# AMP.C 18.9 (OG78) PASS / FAIL report, 2026-12-26

## Android
| Check | Result | Detail |
|---|---|---|
| Android release build (assembleRelease) | NOT RUN | Blocked here: dl.google.com, maven.google.com, services.gradle.org, static.rust-lang.org all return "CONNECT tunnel failed, response 403" |
| arm64-v8a libraries in a real APK | NOT RUN | tools/verify_apk.py is ready and tested on stand-in ELF files only |
| Colab notebook OG78 | NOT RUN | cells parse; not executed in Colab |
| GitHub Actions workflow | NOT RUN | YAML parses; never executed |
| Install, start, Atmos playback on a phone | NOT TESTED | needs a device |

## Requested fixes
| Item | State |
|---|---|
| Rust + Android targets installed before oadec (CI and Colab) | Changed, not executed |
| Same pinned Rust 1.99.1 and NDK 27.2.12479018 (tools/versions.env) | Changed; consistency checked by a test |
| SOFA test links vendored libmysofa | PASS on host |
| ObjStreamTest with fixtures | PASS on host, using a prebuilt oadec made with Rust 1.97, not the pinned 1.99.1 |
| Native library packaging check | Script PASS on stand-ins; real APK NOT RUN |
| No silent decoder skip | CMake now fails without librempeg; AMP_NO_OADEC removed |

## Found in review and fixed
- Skipping tracks while full objects were prepared could delete the next track's temporary file (by code reading; not reproduced).
- NDK could silently become a different version in Colab.
- slider_gesture_test.py was already failing in OG74.1 (missing test stub).
Review was by the same author and targeted (build files, object decode, JNI), not a full second-person audit.

## Host tests (PC, x86_64 Linux; NOT Android)

android.jar: /usr/lib/android-sdk/platforms/android-23/android.jar
PASS=45 FAIL=0 SKIP=6 INFO=1

| Test | Result | Detail |
|---|---|---|
| one source of pinned versions | PASS | RUST 1.99.1, NDK 27.2.12479018 |
| verify_apk.py | PASS | VERIFY_APK TESTS PASSED |
| test_core | PASS | ALL NATIVE CORE TESTS PASSED |
| test_amp360 | PASS | ALL AMP360 TESTS PASSED |
| test_space | PASS | ALL SPACE TESTS PASSED |
| test_dsp | PASS | ALL DSP TESTS PASSED |
| test_fx | PASS | ALL FX TESTS PASSED (71 checks) |
| test_lab | PASS | ALL LAB TESTS PASSED (24 checks) |
| test_reverb8d | PASS | rate 44100 finite=1 slope RT60~1.71s (e0=-43.2 e1=-79.9 e2=-113.3)\nrate 96000 finite=1 slope RT60~1.70s (e0=-49.5 e1=-86.4 e2=-120.1)\nrate 192000 finite=1 slo |
| test_stage | PASS | ALL OK |
| test_uac | PASS | ALL UAC TESTS PASSED |
| test_usb_ring | PASS | ring OK 111 blocks |
| test_usb_dsp | PASS | ALL OFFLINE RENDER TESTS PASSED |
| test_dsp +ASan/UBSan | PASS | ALL DSP TESTS PASSED |
| test_fx +ASan/UBSan | PASS | ALL FX TESTS PASSED (71 checks) |
| test_lab +ASan/UBSan | PASS | ALL LAB TESTS PASSED (24 checks) |
| test_sofa | PASS | ALL SOFA TESTS PASSED |
| render_amp360 + compare_renders | PASS | plot: /tmp/ampc-tests-a0vg71id/cmp.png |
| test_ffdec | PASS | ALL FFDEC TESTS PASSED |
| AC-4 decoding | SKIP | no AC-4 test stream exists here: UNTESTED |
| oadec host binary | INFO | prebuilt /home/claude/work/research/oadec/target/release/oadec |
| ObjStreamTest | PASS | ALL OBJECT STREAM TESTS PASSED |
| AdmTest | PASS | ALL ADM TESTS PASSED |
| AdvTest | PASS | ALL ADV TESTS PASSED (23 checks) |
| AiPlanTest | PASS | ok empty proposal changes nothing |
| AudioFileProbeTest | PASS | ALL AUDIO FILE PROBE TESTS PASSED (6) |
| BtTest | PASS | ALL BLUETOOTH LOGIC TESTS PASSED (18 checks) |
| LyrTest | PASS | LYRICS ALL OK |
| Og67Test | PASS | ALL OG67 TESTS PASSED (831236 checks) |
| Og68Test | PASS | ALL OG68 TESTS PASSED |
| ShufTest | PASS | ALL SHUFFLE TESTS PASSED |
| TidalJsonTest | PASS | TIDAL JSON TESTS PASSED |
| TidalTest | PASS | TIDAL PKCE TESTS PASSED |
| Upd104Test | PASS | ALL OK |
| UpdTest | PASS | ALL UPDATER TESTS PASSED (93 checks) |
| UsbDescPickTest | PASS | ALL USB PICK TESTS PASSED |
| UsbDescTest | PASS | ALL USB DESCRIPTOR TESTS PASSED (19 checks) |
| UsbProfileTest | PASS | ok 20000 malformed inputs, no crash |
| BpvTest | SKIP | needs android.jar API 34+ (only API 23 found); runs in Colab / CI |
| DriftTest | SKIP | needs android.jar API 34+ (only API 23 found); runs in Colab / CI |
| IntegTest | SKIP | needs android.jar API 34+ (only API 23 found); runs in Colab / CI |
| SrcTest | SKIP | needs android.jar API 34+ (only API 23 found); runs in Colab / CI |
| AddonTest | PASS | ADD-ON TESTS PASSED (26 checks) |
| WavTest | PASS | decoded samples equal libsndfile |
| TagTest | PASS | audio intact after three tag rewrites |
| DsdTest | PASS | signed ints in 24-bit range: True True |
| run_js_tests.sh (JsTest, SubsonicTest) | PASS | SUBSONIC TESTS PASSED |
| RealSflxTest | SKIP | needs real third-party .sflx packages, which are not in the repository |
| prelude.js syntax | PASS |  |
| og48_bridge_smoke.js | PASS | OG48 JS download bridge smoke test PASS |
| og48_bridge_smoke_v2.js | PASS | OG48 FILE DOWNLOAD BRIDGE SMOKE TEST PASSED |
| slider_gesture_test.py | PASS | ALL SLIDER GESTURE TESTS PASSED |
