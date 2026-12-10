package com.aura.player;

/** Release notes: shown once after an install or update (What's new) and listed in Settings -> About. Newest first. */
final class Changelog {
    private Changelog() {
    }

    static final class Rel {
        final int code;
        final String ver;
        final String[] added;
        final String[] fixed;

        Rel(int code, String ver, String[] added, String[] fixed) {
            this.code = code;
            this.ver = ver;
            this.added = added;
            this.fixed = fixed;
        }
    }

    static final String[] NONE = {};

    static final Rel[] ALL = {
        new Rel(53, "10.9",
            new String[]{"Audio Lab (Settings > Audio Lab): bit-perfect verification, USB DAC descriptor analyzer, clock drift monitor, live signal path inspector, audio integrity analyzer, DSP reset and recovery, DAC output diagnostics",
                "Bit-perfect verification compares, sample by sample, what Aura hands to the audio device with what it received, shows hashes and a plain verdict; the engine self-test proves the check can fail",
                "Advanced track spectrum analysis (Analyze > Spectrum): whole-file spectrum, spectrogram with zoom / pan / readout, level timeline, octave distribution, stereo goniometer, correlation and coherence",
                "DSP chain recovery: bad blocks (NaN, runaway level, DC) are replaced by the clean signal and every DSP stage is reset automatically; manual reset and restore-defaults in DSP Studio",
                "Home-screen Equalizer has a Reset button and now stays in step with the Presets screen"},
            new String[]{"Changing, resetting or loading a preset in the Equalizer / Presets screen did not update the Home equalizer (sliders, switch and preset name); both screens now follow one shared state"}),
        new Rel(49, "10.5",
            new String[]{"Lyrics on the Player screen, read from the song's own metadata (nothing is downloaded): MP3 (ID3 USLT / SYLT), FLAC (LYRICS / UNSYNCEDLYRICS / SYNCEDLYRICS) and M4A. Shown only when the file has lyrics",
                "Bangla, Hindi (Devanagari), Urdu and English: real Unicode text, centred, each line picks its own direction (Urdu right-to-left); UTF-8 text mislabelled as ISO-8859-1 by some taggers is detected",
                "Time-synced lyrics (LRC tags like [00:12.50] inside the tag, or ID3 SYLT): the current line is highlighted and scrolls with the music; tap a line to jump to it"},
            new String[]{}),
        new Rel(48, "10.4",
            new String[]{"Quality badge in the top-right corner of the cover while a track plays: CD 16/44.1, 24-BIT, HI-RES 24/96, DXD, DSD64, or MP3 / AAC / OGG / OPUS LOSSY; a lossless file whose bit depth cannot be read is tagged plain LOSSLESS",
                "Smooth haptic feedback: a soft tick on taps, a stronger confirm on play / pause, switch on / off clicks, fine ticks while dragging sliders and the seek bar (Settings > Appearance & performance > Haptic feedback)",
                "Update check on every launch (and when you return after 10+ minutes): if GitHub has a newer release the Update dialog opens by itself; Remind me later only lasts until the next launch"},
            new String[]{"Tapping a song could leave the player paused near 0:01 or freeze the whole app: the UI thread waited for the audio output to close / flush; that now happens on the playback thread and the native close no longer holds the lock the UI uses",
                "A short sound from another app (notification) no longer pauses the music",
                "Updater: GitHub / phones rename AMP.C-10.4.apk to AMP_C-10_4.apk and the checksum file to AMP_C-10_4_apk.sha256; the updater now finds the checksum under both names (before, the update was refused with no checksum published)"}),
        new Rel(47, "10.3",
            new String[]{"New motion engine for all four themes (Green, Noir, Aqua, Egypt): tabs slide in the direction of the tab order, screens slide over with a parallax, the Back gesture drags the screen with your finger (predictive back)",
                "Sliding glass pill in the bottom navigation and in every segmented control (leading edge first, liquid stretch); the selected nav icon pops",
                "Switches slide with a spring, every button / row dips a little when pressed and springs back, dialogs and toasts ease in, the mini player rises in, track titles fade in, cover art grows when playing and shrinks when paused",
                "Each theme has its own glass: Noir dense enamel with a neon inner glow, Aqua clear glass with bottom light, Egypt solid bronze with a gold hairline; durations get a small per-theme feel (Noir snappier, Aqua / Egypt softer)",
                "Theme and 3D changes now fade the new look in instead of snapping"},
            new String[]{"Aqua secondary text was a little too faint on light panels and is now darker",
                "Reduce motion now turns off every animation (including the new ones); the 3D switch still gives the flat 2D look in every theme"}),
        new Rel(46, "10.2",
            new String[]{"Settings is shorter: Equalizer, Parametric EQ and DSP were removed from the list because they already exist elsewhere (DSP Studio has the Parametric EQ and the stereo DSP)",
                "The home-screen Equalizer is now a separate classic 10-band EQ with its own switch and presets; the DSP Studio Graphic EQ is a separate effect and both can run at the same time",
                "DSP Studio: the \"Presets\" row was removed (it opened the Graphic EQ again; presets are still inside the Graphic EQ screen)",
                "Graphic EQ BANDS (dB): swipe left / right to reach every band (10, 15 or 31); slider size is unchanged"},
            new String[]{"The Back button / gesture no longer closes the app: it closes the open screen, then returns to Home, and on Home asks for a second press before minimising (music keeps playing)",
                "BANDS (dB) sliders could not be swiped sideways because each slider took every touch; a sideways swipe now scrolls, a vertical drag on a handle sets the gain, a tap on the track jumps"}),
        new Rel(45, "10.1",
            new String[]{"In-app updates from GitHub Releases: automatic check (delayed after start, at most twice a day), manual check in Settings > About > App Updates, Wi-Fi-only and auto-check switches",
                "Update dialog in every theme: current / latest version, release date, notes, size, Update now / Later / Remind me later",
                "Download with progress, pause / resume (HTTP Range), SHA-256 check, package + version + signing-certificate check, then the official Android installer - never a silent install"},
            new String[]{"Updater downloads only from GitHub over HTTPS and refuses any file whose checksum, package name or signing certificate does not match"}),
        new Rel(44, "10.0",
            new String[]{"DSP Studio tab: master switch, live signal-chain picture and one entry per processing block",
                "Parametric EQ now has 32 filters and 7 types (peaking, low / high shelf, low-pass, high-pass, notch, all-pass), per-filter ON/OFF and RESET, undo / redo, differently shaped graph nodes, graph on top; AutoEQ text with LP / HP / NO / AP lines is understood",
                "Graphic EQ with 10, 15 or 31 bands (independent settings per layout), pre-amp, response graph, built-in and saved presets, text export / import; the classic 10-band Equalizer is skipped while it is on",
                "Compressor (threshold, ratio, soft knee, attack, release, make-up, auto make-up), 4-band Dynamic EQ, optional saturation, true-peak limiter controls, live gain-reduction readout",
                "FIR convolution: load a mono or stereo WAV impulse response, gain, normalise, impulse-response details",
                "Native engine: documented processing order, thread-safe parameter updates, 71 new desktop tests (filters, dynamics, bypass, bit-perfect separation, thread safety, CPU)"},
            new String[]{"Mini-player progress strip and lock-screen position follow seeks (9.7)"}),
        new Rel(43, "9.7",
            new String[]{"Now Playing: the progress slider and both time labels now move smoothly every frame, like YouTube, and glide to the new position after a seek",
                "While you drag the slider, the elapsed and remaining times follow your finger"},
            new String[]{"Lock screen / notification slider did not follow a seek: after seeking back the audio jumped but the slider kept its old position. The position is now republished immediately after every seek"}),
        new Rel(42, "9.6",
            new String[]{"DAC Control Center (Settings → DAC Control Center, also linked from Audio output): signal-path picture that follows the active theme, live DAC connection state, capabilities Android reports, requested versus actually granted output, resampling status, bit-perfect evidence, buffer / latency / xrun counters, event log",
                "Real controls: bit-perfect request, exclusive-mode request, latency mode, Android media volume with dB readout, re-negotiate now, reset the DAC bit-perfect route, re-negotiate automatically when a DAC is plugged in",
                "Reads the DAC's USB descriptors (after Android's USB permission prompt) to list its hardware playback formats; copy a full DAC report to the clipboard",
                "Every line is tagged VERIFIED, REQUESTED, AVAILABLE or UNKNOWN. Android has no API to change a DAC's filters, gain or clock, so Aura offers no such controls"},
            NONE),
        new Rel(41, "9.5",
            new String[]{"Diagnostics: audio callback timing (average, worst case, late callbacks), queue fill range and a count of how many blocks the native core modified, in Settings → Output and Diagnostics",
                "Native analyser tap now also follows 16/24/32-bit PCM streams, not only the float path",
                "Native C++ DSP library (true-peak limiter, EBU R128 / ITU-R BS.1770 loudness meter, FFT spectrum analyser, FIR convolver with WAV impulse responses, stereo DSP, normalisation gain) with desktop unit tests; these blocks are not yet wired into the screens"},
            NONE),
        new Rel(40, "9.0",
            new String[]{"Native audio engine: Google Oboe (AAudio) with a C++ queue and audio callback, built with the Android NDK, CMake and JNI",
                "The 16-filter Parametric EQ and the soft limiter now run inside the native audio callback; changes take effect at once",
                "Low-latency, standard or power-saving stream modes and an optional exclusive-mode request in Settings → Output, with the granted mode, buffer size and latency shown",
                "USB DAC streams are opened on the DAC itself and verified: the exact rate, channel count and device must be granted, otherwise Aura says so and falls back to AudioTrack",
                "Native diagnostics (API, hardware rate, buffer, underflows, callback load) in Settings → Output and Diagnostics"},
            new String[]{"Bit-perfect and DoP streams are never processed or converted by Oboe; EQ, volume and DSP stay bypassed there as before"}),
        new Rel(39, "8.0",
            new String[]{"DSD playback: DSF and uncompressed DSDIFF (DFF), DSD64 up to DSD512",
                "DoP output (DSD over PCM) when a USB DAC grants the bit-perfect mixer; otherwise high-quality DSD to PCM conversion",
                "DSD output mode in Settings → Output (Auto or PCM only)",
                "DSD files in the library (.dsf, .dff) with ID3 / DSDIFF tags, track information and audio analysis",
                "In bit-perfect mode and for DoP, EQ, software volume and all DSP are bypassed"},
            NONE),
        new Rel(38, "7.9",
            new String[]{"Maximum output rate: Auto now uses the highest rate your USB DAC reports (at least 192 kHz), and 384 kHz was added as a choice"},
            new String[]{"High-resolution files were always down-sampled to 192 kHz even when the DAC accepts more", "If the output rejects a rate, playback steps down one stage at a time instead of failing"}),
        new Rel(37, "7.8",
            new String[]{"What's new dialog after installing or updating, listing what was added and fixed", "Settings → About now lists the features added in each version and the technical features"},
            NONE),
        new Rel(36, "7.7.1", NONE,
            new String[]{"Crash when opening Settings → DXD & large WAV"}),
        new Rel(35, "7.7",
            new String[]{"DXD support (352.8 kHz – 1.536 MHz): native playback of RIFF above 192 kHz, RF64, BW64 and Wave64 masters, 8/16/24/32-bit PCM and 32/64-bit float, files over 4 GB",
                "Automatic high-quality down-sampling when the output cannot take the file's rate, with a cap setting (192 / 96 / 48 kHz)",
                "WAV tag editor (title, artist, album, year, genre, track, comment) that never rewrites the audio",
                "Full DXD audio analysis at the file's native rate, with DXD-specific notes",
                "DXD labels in Now Playing and Signal Path, plus a customizable DXD badge (text, colour, style, rate)",
                "Library accepts .wav, .rf64, .bw64 and .w64 files and reads their tags"},
            NONE),
        new Rel(34, "7.6",
            new String[]{"Now-playing bar on the Search screen with play/pause, next and a progress line"},
            new String[]{"Mini player progress line never moved"}),
        new Rel(33, "7.5", NONE,
            new String[]{"Parametric EQ sliders changed while scrolling the filter list; they now react only when dragged by the thumb"}),
        new Rel(32, "7.4", NONE,
            new String[]{"Start-up crash on Android 14+ (NoSuchMethodError LambdaMetafactory) caused by lambda bytecode"}),
        new Rel(31, "7.3",
            new String[]{"Translucent Y2K glass surfaces with no animated shine", "Album and display metadata in the Android media session"},
            NONE),
        new Rel(23, "6.5",
            new String[]{"Parametric EQ engine (peaking, low-shelf, high-shelf)"}, NONE),
        new Rel(20, "6.3",
            new String[]{"Four selectable themes: Aura Green, Cyber Noir Lime, Aqua Splash, Eternal Egypt"}, NONE),
    };

    static final String[] TECH = {
        "Playback: MediaCodec decoding for common formats; built-in native reader for RIFF / RF64 / BW64 / Wave64 (PCM 8–32-bit, float 32/64, any sample rate)",
        "DSD: built-in reader for DSF and uncompressed DSDIFF (DSD64–DSD512, 1–2 channels used), DoP at rate/16 on 32-bit or 24-bit bit-perfect streams, or 16:1 Kaiser FIR conversion to PCM (about 100 dB stop-band)",
        "Output: float AudioTrack, USB DAC routing, bit-perfect mode through Android mixer attributes, gapless playback, sleep timer, audio focus",
        "Sample-rate conversion: cascaded 2:1 linear-phase Kaiser FIR stages, about 100 dB stop-band, 40 kHz passband",
        "EQ and DSP: 10-band graphic EQ, parametric EQ with up to 16 filters, preamp, balance, stereo width, mono, channel swap, crossfeed, polarity",
        "Analysis: FFT spectrogram, loudness (integrated, short-term, momentary, range), true peak, dynamic range, crest factor, effective bit depth, clipping, DC offset, channel correlation, lossless-authenticity checks",
        "Tags: RIFF INFO read and write for WAV-family files, appended in place with size fields updated",
        "Library: MediaStore plus picked music folders, playlists, favourites, recently played, search",
        "Interface: programmatic UI, four themes, 3D or flat rendering, display refresh-rate profiles",
        "Build: Java, minSdk 34, targetSdk 36, no third-party libraries",
    };

    /** Text for a list of releases. */
    static String text(java.util.List<Rel> rels) {
        StringBuilder sb = new StringBuilder();
        for (Rel r : rels) {
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append("VERSION ").append(r.ver);
            if (r.added.length > 0) {
                sb.append("\nADDED");
                for (String s : r.added) {
                    sb.append("\n• ").append(s);
                }
            }
            if (r.fixed.length > 0) {
                sb.append("\nFIXED");
                for (String s : r.fixed) {
                    sb.append("\n• ").append(s);
                }
            }
        }
        return sb.toString();
    }
}
