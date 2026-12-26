# AMP.C 16.0 (OG67): implementation and testing report

## Done
- Graph readability: Analyze graph text, circles, grid lines and markers are contrast-corrected per theme (same hue, brightness changed only when needed). Spectrogram colours unchanged.
- Typography: graph labels are now bold and slightly larger. Other screens keep their existing theme typography.
- Spectrum / Spectrum 3D tabs. 3D = OpenGL ES 3 waterfall fed by the playback tap; Low, Balanced, High, Ultra (FFT 2048 to 16384); drops to 24 fps when the phone runs hot.
- STEM Lab (Analyze and DSP): bundled htdemucs fp16 (166 MB) on ONNX Runtime 1.23.2, 7.8 s chunks with cross-fade, mute / solo / volume, synchronized playback, WAV export to Music/AMP.C Stems, progress and cancel.

## Verified here
- All Java compiles against android-36 (ONNX Runtime and NewPipeExtractor replaced by stubs).
- Desktop tests pass: native suites, updater, analyzer, USB, shuffle, audio probe, bridge smoke, and new tests for contrast, 3D FFT, overlap-add, resampler, mute / solo.
- 3D shaders pass glslangValidator. The model download / checksum Gradle task was run with a local stand-in file.

## NOT verified (no Android SDK, device or model access here)
- APK build, installed size (estimated about 200 MB), 16 KB alignment.
- The model itself: loading, separation quality, speed and memory use on a phone. SHA-256 and shapes come from the publisher's pages.
- How any screen looks in any theme, different screen sizes, animations.
- JavaScript runtime tests (run in cell 3).
- A separate code review was started but stopped at a usage limit; the code got a self-review only.

## Limits
- STEM Lab: arm64 only, CPU multithreading only (no NNAPI / GPU). Needs about 1.3 GB free RAM and roughly 500 MB free storage for a 5 minute song. Keep the app open while it runs (no foreground service). Not for DSD or online streams.
- Spectrum 3D: local playback only.
- Stems are 32-bit float at 44.1 kHz; hi-res input is resampled to the model rate.

## Please test on the phone
1. Each theme: Analyze > Spectrum (stereo circle, spectrogram axes) and Spectrum 3D.
2. STEM Lab with a short song in Low memory mode first; then solo, mute, export.
