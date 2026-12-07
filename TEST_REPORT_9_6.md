# Test report 9.6
## Run
- Native tests unchanged and still pass (test_core, test_dsp 99 checks) - no native code changed in 9.6.
- `Dac.java`, `Engine.java`, `Scr.java` compiled with javac against an Android API 23 stub jar: the only errors are symbols newer than API 23 (AudioMixerAttributes, AudioProfile, getAddress, getPreferredMixerAttributes, getStreamVolumeDb, FLAG_MUTABLE, RECEIVER_NOT_EXPORTED, TYPE_USB_HEADSET), all of which exist at minSdk 34. This caught and fixed one real bug (`Y` inside a View subclass resolves to android.view.View.Y).
- Notebook syntax and cell-3 dry run (9.5 version).
## Not run
- Gradle build of 9.6, any on-device behaviour: screen layout in the four themes, USB permission flow, descriptor parsing against a real TP35 Pro (parser written from the UAC1/UAC2 specs, never run on real descriptors), volume slider, auto re-negotiation, event log. Needs your phone and DAC.
## Please check on the phone
Open Settings → DAC Control Center with the DAC connected (and again with music playing): picture, tags, numbers; tap "Read DAC USB descriptors" and allow; plug/unplug the DAC and check the event log; try each theme.
