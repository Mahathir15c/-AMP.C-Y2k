# AMP.C 17.1 (OG70)

## Added to Direct USB Exclusive
- With bit-perfect off, the native DSP Studio chain (graphic / parametric EQ, convolver, compressor, stereo, Stage, 8D, reverb, limiter) now runs on the USB path.
- Unplug: playback pauses at its position. Replug: USB permission is asked again, then Play continues.
- After one minute of pause the DAC is handed back to Android.
- Starting the Stream player releases the DAC first (the Stream player still uses Android output).

## Status
- Offline render with effects off is bit-identical (host test, tools/native-tests/test_usb_dsp.cpp).
- Java checked against android-35 (only the NewPipe / ONNX errors that also occur without these changes).
- Native files syntax-checked; NDK build and APK not done here. Not tested on any DAC.

## Still not done
Native DSD (DoP only), UAC3, implicit feedback, per-DAC quirk profiles, Stream / TIDAL through USB exclusive, exact 32-bit decode.
The DAC compatibility table in CHANGELOG_OG69.md is unchanged: all playback unverified.
