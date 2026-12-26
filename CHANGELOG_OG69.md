# AMP.C 17.0 (OG69): Direct USB Exclusive playback

Switch: DAC Control Center > Direct USB Exclusive.

## Added
- Native isochronous USB engine (UAC1 / UAC2), explicit feedback endpoint, 16/24/32-bit slots, any rate the DAC clock confirms.
- Descriptor-driven setup: no brand or chipset lists. Hardware volume (USB DAC level slider; volume keys while the app is open).
- Software check that bytes placed in USB packets equal the bytes written by the decoder side.
- Fallback to Android output with the reason shown.

## Status
| Item | Status |
|---|---|
| Descriptor parser UAC1/UAC2, malformed input | tested with synthetic descriptors |
| Ring buffer and byte verification | tested on host |
| Packet timing / feedback arithmetic | tested on host (test_uac) |
| Java compile | checked against android-35; files needing NewPipe / ONNX were not compilable here (same errors before and after) |
| Native USB file | syntax-checked on Linux; NDK build not done |
| APK | not built here; build with the notebook |
| Playback on real hardware | NOT tested. CX31993: only the earlier 48 kHz test tone |

## DAC compatibility
| DAC | Status |
|---|---|
| CX31993 | test tone heard on 16.x; OG69 playback unverified |
| JCALLY JM98MAX, JM20MAX, other JCALLY | unverified |
| EPZ TP35 Pro, TRN, iBasso DC | unverified |
| ESS ES9218/9281/9038, CS43131/43198, XMOS, Realtek, FiiO | unverified |

## Limits
- Not included: native DSD (DoP only), UAC3, implicit feedback, per-DAC quirk profiles, reconnect auto-resume.
- Stream / TIDAL players still use Android output.
- 32-bit sources pass through the float decoder, so they keep about 24 bits.
- With bit-perfect off, Java EQ and DSP apply; DSP Studio native blocks (compressor, convolver etc.) do not run on the USB path.
- With bit-perfect on and no hardware volume, output is full scale.
- The DAC stays claimed while paused.
