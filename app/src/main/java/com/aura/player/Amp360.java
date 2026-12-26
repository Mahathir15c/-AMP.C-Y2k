package com.aura.player;

import android.content.SharedPreferences;

/**
 * 18.6 AMP360: AMP.C's own spatial engine (cpp/aura/aura_amp360.h). Object / bed rendering for ADM and multichannel files,
 * stereo-to-360 upmix for everything else; both go through the same HRTF back end. Not a Dolby product or decoder.
 * {@link #render} and {@link #stereo} run on the decode thread only.
 */
final class Amp360 {
    private Amp360() {
    }

    static volatile boolean on;
    static volatile int preset = 1; // 0 Natural, 1 Cinema-like, 2 Wide
    static final String[] PRESETS = {"Natural", "Immersive", "Wide"};
    private static final float[][] P = {{0.5f, 0.2f, 0f}, {0.72f, 0.35f, 1f}, {1f, 0.55f, 1.5f}}; // immersion, room, bass dB

    /** What the last processed audio was, for the Home card. */
    static volatile String source = "";
    /** Why object decoding was not used for the current file (diagnostics), or "". */
    static volatile String note = "";
    /** RMS level of each 7.1.4 speaker feed while objects are playing, for the card; null otherwise. */
    static volatile float[] levels;
    /** A user's SOFA HRTF, or null for the built-in KEMAR set. */
    static volatile String sofa;
    static volatile String hrtfState = "Built-in MIT KEMAR";
    static volatile int distance = 1, room;          // near/mid/far; room off/studio/hall
    static volatile boolean headTrack, fullObjects;  // fullObjects: render every object from its own OAMD position
    static final String[] DISTANCES = {"Near", "Mid", "Far"}, ROOMS = {"Off", "Studio", "Hall"};
    private static final float[][] ROOM = {{0f, 0.5f, 0.5f}, {0.25f, 0.2f, 0.65f}, {0.4f, 0.85f, 0.35f}}; // wet, size, absorption
    private static final java.util.ArrayDeque<String> LOG = new java.util.ArrayDeque<>();

    static void log(String s) {
        synchronized (LOG) {
            LOG.addLast(s);
            while (LOG.size() > 6) LOG.removeFirst();
        }
    }

    static String logText() {
        synchronized (LOG) {
            StringBuilder b = new StringBuilder();
            for (String s : LOG) b.append('\n').append(s);
            return b.toString();
        }
    }

    static void options(int dist, int rm, boolean head, boolean full) {
        distance = dist;
        room = rm;
        headTrack = head;
        fullObjects = full;
        Main m = Main.I;
        if (m != null) {
            m.sp.edit().putInt("a360_dist", dist).putInt("a360_room", rm).putBoolean("a360_head_auto", head).putBoolean("a360_full", full).apply();
        }
    }

    private static volatile boolean resetPending;
    private static long h;
    private static int hRate, hCh, hMask;

    static void load(SharedPreferences sp) {
        on = sp.getBoolean("a360_on", false);
        preset = Math.max(0, Math.min(2, sp.getInt("a360_preset", 1)));
        sofa = sp.getString("a360_sofa", null);
        distance = Math.max(0, Math.min(2, sp.getInt("a360_dist", 1)));
        room = Math.max(0, Math.min(2, sp.getInt("a360_room", 0)));
        headTrack = sp.getBoolean("a360_head_auto", true);
        fullObjects = sp.getBoolean("a360_full", false);
        if (Main.I != null) HeadTracker.watch(Main.I);
        hrtfState = sofa == null ? "Built-in MIT KEMAR" : "Custom SOFA";
    }

    static void set(boolean enabled, int which) {
        on = enabled;
        preset = which;
        resetPending = true;
        Main m = Main.I;
        if (m != null) {
            m.sp.edit().putBoolean("a360_on", on).putInt("a360_preset", preset).apply();
        }
    }

    static void setSofa(String path) {
        sofa = path;
        hrtfState = path == null ? "Built-in MIT KEMAR" : "Custom SOFA";
        reopen = true;
        Main m = Main.I;
        if (m != null) m.sp.edit().putString("a360_sofa", path).apply();
    }

    /** Copies the picked file into the app (off the UI thread); libmysofa needs a real path. */
    static void importSofa(final Main m, final android.net.Uri u) {
        new Thread(() -> {
            java.io.File dst = new java.io.File(m.getFilesDir(), "amp360.sofa");
            java.io.File tmp = new java.io.File(m.getFilesDir(), "amp360.sofa.tmp");
            String msg;
            try (java.io.InputStream in = m.getContentResolver().openInputStream(u);
                 java.io.OutputStream out = new java.io.FileOutputStream(tmp)) {
                byte[] b = new byte[1 << 16];
                long total = 0;
                int n;
                while ((n = in.read(b)) > 0) {
                    total += n;
                    if (total > (64L << 20)) throw new java.io.IOException("too large");
                    out.write(b, 0, n);
                }
                out.close();
                long h = Nat.ok ? Nat.nA360New(48000, 2, 3) : 0;
                boolean good = h != 0 && Nat.nA360Sofa(h, tmp.getPath());
                if (h != 0) Nat.nA360Free(h);
                if (good && tmp.renameTo(dst)) {
                    setSofa(dst.getPath());
                    msg = "CUSTOM HRTF LOADED";
                } else {
                    msg = "NOT A USABLE SOFA HRTF FILE";
                }
            } catch (Throwable e) {
                msg = "COULD NOT READ THAT FILE";
            }
            tmp.delete();
            final String say = msg;
            m.runOnUiThread(() -> m.flash(say));
        }, "amp360-sofa").start();
    }

    private static volatile boolean reopen;

    static void reset() {
        resetPending = true;
    }

    static boolean active() {
        return on && Nat.ok;
    }

    private static void open(int rate, int ch, int mask) {
        if (h == 0 || reopen || rate != hRate || ch != hCh || mask != hMask) {
            reopen = false;
            if (h != 0) Nat.nA360Free(h);
            h = Nat.nA360New(rate, ch, mask);
            hRate = rate;
            hCh = ch;
            hMask = mask;
            resetPending = false;
            String s = sofa;
            if (s != null) hrtfState = Nat.nA360Sofa(h, s) ? "Custom SOFA" : "SOFA file rejected · using built-in KEMAR";
        } else if (resetPending) {
            resetPending = false;
            Nat.nA360Reset(h);
        }
        float[] p = P[preset];
        Nat.nA360Params(h, p[0], p[1], p[2]);
        float[] r = ROOM[room];
        Nat.nA360Space(h, distance, r[0], r[1], r[2], headTrack ? HeadTracker.yaw() : 0f);
    }

    private static void meter() {
        float[] l = new float[12];
        Nat.nA360Levels(h, l);
        levels = l;
    }

    /** Stereo in, stereo out (same length). Returns the input unchanged while AMP360 is off. */
    static synchronized float[] stereo(float[] in, int rate) {
        if (!active()) return in;
        open(rate, 2, 0x3);
        float[] out = new float[in.length];
        Nat.nA360Process(h, in, out, in.length / 2);
        meter();
        source = "STEREO → 360 UPMIX";
        return out;
    }

    /** 7.1.4 object render from {@link ObjStream} to stereo. */
    static synchronized float[] objects(float[] in, int rate, String label) {
        float[] out = render(in, ObjStream.CHANNELS, ObjStream.MASK, rate, null, 0);
        source = active() ? label : "ATMOS OBJECTS · AMP360 off: plain stereo fold-down";
        return out;
    }

    /** Multichannel in, stereo out: AMP360 binaural rendering when on, otherwise a plain fold-down. adm may be null. */
    static synchronized float[] render(float[] in, int ch, int mask, int rate, Adm adm, double seconds) {
        if (ch == 2) return stereo(in, rate);
        if (!active()) {
            if (adm == null) return Downmix.stereo(in, ch, mask);
            source = "ADM MASTER (turn AMP360 on to hear the objects placed)";
            return Downmix.stereo(in, ch, mask);
        }
        open(rate, ch, mask);
        int frames = in.length / ch;
        float[] out = new float[frames * 2];
        if (adm == null) {
            Nat.nA360Process(h, in, out, frames);
            meter();
            source = (ch == 6 ? "5.1" : ch == 8 ? "7.1" : ch + " CH") + " BED → 360";
            return out;
        }
        float[] pos = new float[ch * Adm.STRIDE];
        final int step = 512;
        for (int at = 0; at < frames; at += step) {
            int n = Math.min(step, frames - at);
            adm.at(seconds + (double) (at + n) / rate, pos);
            Nat.nA360Sources(h, pos);
            float[] part = new float[n * ch], o = new float[n * 2];
            System.arraycopy(in, at * ch, part, 0, n * ch);
            Nat.nA360Process(h, part, o, n);
            System.arraycopy(o, 0, out, at * 2, n * 2);
        }
        meter();
        source = "ADM ATMOS MASTER · " + adm.beds + " bed + " + adm.objects + " objects";
        return out;
    }
}
