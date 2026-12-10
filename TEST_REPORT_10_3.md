# AMP.C 10.3 - test report

Done here (desktop, no device): full compile of all Java sources against android.jar API 34 - 0 errors; no lambdas / invokedynamic in the new code
(checked with javap); contrast check of 9 text/background pairs in each of the 4 themes (lowest 4.8:1 on main surfaces; Aqua secondary text fixed 4.1 -> 5.4).

NOT done here (needs a phone): the Gradle / NDK build, installing the APK, and a visual / frame-rate check of the animations.
Please check after installing: 1) switch every tab quickly, 2) open Player > Queue > back with the Back gesture (drag slowly and cancel once),
3) toggle every switch, 4) change theme + 3D switch, 5) Reduce motion ON = no animation anywhere, 6) play / pause (cover art), 7) a long list scroll.
