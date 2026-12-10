Desktop JVM checks for the 7.7 DXD code (no Android needed for Wav.java; SrcTest needs the whole source tree + android.jar to compile).
- WavTest <files>  : parse + decode RIFF/RF64/Wave64 files, dumps big-endian float32 to <file>.raw (compare against libsndfile/numpy)
- TagTest <files>  : rewrite INFO tags three times (shrink/grow), then verify with libsndfile that audio and size fields are intact
- SrcTest          : tone tests of the 2:1 / 4:1 / 8:1 down-sampler (passband flatness, alias rejection, frame counts)
Generate test files with python `soundfile` (RF64 / W64 / WAV at 352.8 kHz - 1.536 MHz).
- DsdTest <files>  : (8.0) parse DSF/DFF, dump DSD bytes (.bits), PCM (.raw) and DoP words (.dop). dsd_gen.py makes t.dsf/t.dff, dsd_check.py checks them
- AdvTest / UsbDescTest (10.9): pure Java, `javac -d out Adv.java AdvTest.java` (or UsbDesc.java UsbDescTest.java), no Android needed
- DriftTest / BpvTest / IntegTest (10.9): need the compiled tree + android.jar on the class path; IntegTest takes a folder with tN.flac + tN.pcm made by python soundfile (see its header comment)
