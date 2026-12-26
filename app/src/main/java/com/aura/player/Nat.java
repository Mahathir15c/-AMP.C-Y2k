package com.aura.player;

/**
 * 9.0: JNI declarations for the native output engine (libaura_native.so = Oboe + Aura core, see app/src/main/cpp).
 * If the library cannot be loaded (for example an APK built without the NDK), {@link #ok} stays false and Aura keeps using
 * the classic AudioTrack output, so nothing else changes.
 */
final class Nat {
    private Nat() {
    }

    static volatile boolean ok;
    static volatile String loadError = "";

    static {
        try {
            System.loadLibrary("aura_native");
            ok = true;
        } catch (Throwable t) {
            ok = false;
            loadError = String.valueOf(t);
        }
    }

    // sample formats (aura::Fmt)
    static final int F32 = 0, I16 = 1, I24 = 2, I32 = 3;

    // 18.6 AMP360 renderer (aura_a360_jni.cpp)
    static native long nA360New(int rate, int ch, int mask);
    static native void nA360Free(long h);
    static native void nA360Reset(long h);
    static native void nA360Params(long h, float immersion, float room, float bassDb);
    static native void nA360Sources(long h, float[] p);
    static native void nA360Process(long h, float[] in, float[] out, int frames);
    static native boolean nA360Sofa(long h, String path);
    static native void nA360Space(long h, int distance, float reverb, float size, float absorption, float yaw);
    static native void nA360Levels(long h, float[] out12);

    static native long nCreate();
    static native void nDestroy(long h);
    static native int nOpen(long h, int rate, int ch, int fmt, int dev, int perf, int sharing, int ringMs, boolean strict);
    static native int nStart(long h);
    static native int nPause(long h, boolean fade);
    static native void nFlush(long h);
    static native void nEof(long h, boolean e);
    static native void nClose(long h);
    static native int nRecover(long h);
    static native boolean nDisconnected(long h);
    static native int nWriteFloats(long h, float[] a, int off, int count);
    static native int nWriteBytes(long h, byte[] a, int off, int len);
    static native long nPlayed(long h);
    static native long nWritten(long h);
    static native int nBuffered(long h);
    static native int nUnderflows(long h);
    static native int nXruns(long h);
    static native void nVolume(long h, float v);
    static native void nPeq(long h, int n, int[] ty, float[] fr, float[] gn, float[] qq, float preLin, boolean on, boolean lim, boolean reset);
    static native boolean nViz(long h, float[] dst);
    // 9.5
    static native void nBitPerfect(long h, boolean on);
    static native void nNormGain(long h, float db);
    static native void nLimiter(long h, boolean on, float ceilDb, float relMs);
    static native void nStereo(long h, float preDb, float bal, float width, float xfeed, boolean mono, boolean swap, boolean invL, boolean invR);
    /** 15.4 Stage: [on, room, size, damp, spatial, listener x, y, z, yaw] + (x, y, z, gain, on) for six sources. */
    static native void nStage(long h, float[] p);
    /** 15.6 Reverb: [on, mix, preMs, decay, size, damp, lowRt, diff, mod, early, width, lowCut, highCut]. */
    static native void nReverb(long h, float[] p);
    /** 15.6 8D: [on, mode, period, radius, elev, amount, spread, dir, bassKeep]. */
    static native void nEight(long h, float[] p);
    static native void nVizInt(long h, boolean on);
    static native void nSpecCfg(long h, int fft, int bands);
    static native boolean nSpectrum(long h, float dt, float[] bars, float[] peaks);
    static native boolean nSpecAxis(long h, float[] hz);
    static native String nConvLoad(long h, byte[] wav, boolean normalize, float gainDb);
    static native void nConvEnable(long h, boolean on);
    static native void nConvClear(long h);
    static native float[] nLoudness(float[] pcm, int frames, int ch, int rate);
    // 10.0: graphic EQ (mode 10 / 15 / 31), compressor, saturation, dynamic EQ (9 floats per band: on, f, q, thr, ratio, range, att, rel, mode)
    static native void nGeq(long h, int mode, float[] gainsDb, float preDb, boolean on);
    static native void nComp(long h, boolean on, float thrDb, float ratio, float kneeDb, float attMs, float relMs, float makeupDb, boolean autoMakeup);
    static native void nSat(long h, boolean on, float driveDb, float mix);
    static native void nDynEq(long h, boolean on, int n, float[] bands);
    static native float[] nFxStats(long h);
    static native String nInfo(long h);
    static native String nErrText(int code);
    static native String nVersion();

    /** Reads "key=value;" fields from the native info string. */
    static String field(String info, String key) {
        if (info == null) {
            return "";
        }
        String k = key + "=";
        int i = 0;
        while (i < info.length()) {
            int e = info.indexOf(';', i);
            if (e < 0) {
                e = info.length();
            }
            if (info.startsWith(k, i)) {
                return info.substring(i + k.length(), e);
            }
            i = e + 1;
        }
        return "";
    }

    static int intField(String info, String key, int def) {
        try {
            return Integer.parseInt(field(info, key));
        } catch (Exception e) {
            return def;
        }
    }

    // ---- 10.9 Audio Lab (native probes) ----
    // nProbe(h): long[24], per verification epoch (restarts on seek / track change / nProbeReset)
    static final int P_FRAMES = 0;   // frames read from the ring (real audio, zero-fill excluded)
    static final int P_SAME = 1;     // frames whose delivered bytes equal the ring bytes
    static final int P_MODF = 2;     // frames with at least one modified sample
    static final int P_MODS = 3;     // modified samples
    static final int P_FIRST = 4;    // index of the first modified frame, -1 none
    static final int P_HIN = 5;      // FNV-1a 64 of the bytes read from the ring (before any processing)
    static final int P_HOUT = 6;     // FNV-1a 64 of the bytes handed to the audio device
    static final int P_MAXD = 7;     // max |out-in|: float streams 1e-9 units, integer streams LSBs
    static final int P_ZFILL = 8;    // frames of zero fill because the ring ran dry
    static final int P_NONF = 9;     // non-finite samples in the delivered float output
    static final int P_CLIP = 10;    // samples at / over full scale in the decoded stream
    static final int P_PEAK = 11;    // decoded-stream peak x 1e6
    static final int P_JUMPS = 12;   // hard discontinuities (step > 1.2) in the decoded stream
    static final int P_ZRUNS = 13;   // runs of >= 5 ms exact digital zero after the first sound
    static final int P_HWR = 14;     // FNV-1a 64 of the bytes the Java side wrote
    static final int P_FWR = 15;     // frames the Java side wrote this epoch
    static final int P_EPOCH = 16;
    static final int P_SKIP = 17;    // blocks too large to compare
    static final int P_DCL = 18;     // mean of L x 1e6
    static final int P_DCR = 19;     // mean of R x 1e6
    static final int P_BLOCKS = 20;
    static native long[] nProbe(long h);
    static native void nProbeReset(long h);
    static native void nProbeEnable(long h, boolean on);
    // nGuard(h): long[16]
    static final int G_CHECKED = 0, G_NONF = 1, G_OVER = 2, G_DC = 3, G_AUTO_RESETS = 4, G_MAN_RESETS = 5, G_LAST_KIND = 6, G_LAST_MS = 7,
            G_BYPASSED = 8, G_AUTO = 9, G_POST_PEAK = 10, G_LATCHED = 11;
    static native long[] nGuard(long h);
    static native void nGuardConfig(long h, boolean autoRecover);
    /** Asks the audio thread to clear the memory of every DSP stage (settings are kept) and release a latched bypass. */
    static native void nResetDsp(long h);
    /** {status (0 ok, -1 unavailable, else oboe code), framePosition, CLOCK_MONOTONIC nanos, framesWritten, framesRead}. */
    static native long[] nTimestamp(long h);
    /** Device-free self-tests of the real native path: {allOk, cases, passed, per-case 1/0 ...}. */
    static native long[] nProbeSelfTest();
    static native long[] nGuardSelfTest();

    static native void nConfigure(long h, int rate, int ch);

    static native void nProcess(long h, float[] a, int count);
}
