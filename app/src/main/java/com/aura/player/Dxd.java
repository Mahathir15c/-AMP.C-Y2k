package com.aura.player;

import android.app.PendingIntent;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.channels.FileChannel;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 7.7: DXD / ultra-high-rate support. Header probing for RIFF, RF64, BW64 and Wave64 masters, the anti-aliased down-sampler used when the
 * audio output cannot take the file's sample rate, the customizable DXD badge, its settings screen and the WAV tag editor.
 */
public final class Dxd {
    private Dxd() {
    }

    // ------------------------------------------------------------------------------------------ labels and preferences

    public static final String[] COLOR_NAMES = {"Amber", "Lime", "Cyan", "Magenta", "Silver", "Red"};
    static final int[] COLORS = {0xFFFFB300, 0xFFB6FF00, 0xFF00E5FF, 0xFFFF4DD2, 0xFFCFD8DC, 0xFFFF5252};
    public static final String[] STYLES = {"Solid", "Outline", "LCD"};
    public static final String[] CAPS = {"Auto", "384 kHz", "192 kHz", "96 kHz", "48 kHz"};
    static final int[] CAP_HZ = {0, 384000, 192000, 96000, 48000};
    /** Rate used by Auto when no USB DAC reports its rates (the highest rate AudioTrack reliably accepts on the built-in output). */
    static final int HW_MAX = 192000;
    /** Upper bound for a rate reported by a USB DAC. */
    static final int DAC_MAX = 1536000;

    /** 7.9: the cap setting moved to a new key because 384 kHz was inserted (old index i >= 1 became i + 1). */
    static int capIndex() {
        SharedPreferences p = sp();
        if (!p.contains("dxd_cap2")) {
            int old = p.getInt("dxd_cap", 0);
            int ni = old >= 1 ? old + 1 : 0;
            p.edit().putInt("dxd_cap2", ni).apply();
            return ni;
        }
        return p.getInt("dxd_cap2", 0);
    }

    /** Highest sample rate the connected USB DAC reports, or HW_MAX when none is connected or Android lists no rates. */
    static int deviceMax() {
        int best = 0;
        try {
            Main M = Main.I;
            android.media.AudioDeviceInfo usb = M == null || M.e == null ? null : M.e.usb();
            if (usb != null) {
                int[] rates = usb.getSampleRates();
                if (rates != null) {
                    for (int r : rates) {
                        if (r > best && r <= DAC_MAX) {
                            best = r;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return Math.max(best, HW_MAX);
    }

    static SharedPreferences sp() {
        return Main.I.sp;
    }

    /** True for 352.8 kHz up to 1.536 MHz (DXD and its multiples). */
    public static boolean isDxd(int rate) {
        return rate >= 352800 && rate <= 1536000;
    }

    /** "352.8 kHz", "96 kHz", "1.536 MHz". */
    public static String khz(int rate) {
        if (rate >= 1000000) {
            String s = String.format(Locale.US, "%.3f", rate / 1000000.0);
            return trim(s) + " MHz";
        }
        return trim(String.format(Locale.US, "%.1f", rate / 1000.0)) + " kHz";
    }

    static String trim(String s) {
        if (s.indexOf('.') >= 0) {
            s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        }
        return s;
    }

    public static String shortRate(int rate) {
        return rate >= 1000000 ? trim(String.format(Locale.US, "%.3f", rate / 1000000.0)) + "M" : trim(String.format(Locale.US, "%.1f", rate / 1000.0)) + "k";
    }

    public static String badgeLabel() {
        String s = sp().getString("dxd_text", "DXD");
        return s == null || s.trim().length() == 0 ? "DXD" : s.trim();
    }

    /** Text of the badge for a rate, e.g. "DXD 352.8k". */
    public static String badgeText(int rate) {
        return badgeLabel() + (sp().getBoolean("dxd_rate", true) ? " " + shortRate(rate) : "");
    }

    public static boolean badgeOn() {
        return sp().getBoolean("dxd_on", true);
    }

    /** Builds the DXD badge view (styled by the user's choices). */
    public static TextView badge(int rate) {
        Main M = Main.I;
        int style = sp().getInt("dxd_style", 0);
        int col = COLORS[Math.max(0, Math.min(COLORS.length - 1, sp().getInt("dxd_color", 0)))];
        TextView t = new TextView(M);
        t.setText(badgeText(rate));
        t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        t.setTextSize(12.0f);
        t.setSingleLine(true);
        t.setPadding((int) (9 * M.d), (int) (3 * M.d), (int) (9 * M.d), (int) (3 * M.d));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(6 * M.d);
        if (style == 0) {
            g.setColor(col);
            t.setTextColor(0xFF1A1200);
        } else if (style == 1) {
            g.setColor(0x00000000);
            g.setStroke((int) Math.max(1, 1.5f * M.d), col);
            t.setTextColor(col);
        } else {
            g.setColor(0xFF0C1408);
            g.setStroke((int) Math.max(1, M.d), (col & 0x00FFFFFF) | 0x66000000);
            t.setTextColor(col);
        }
        t.setBackground(g);
        return t;
    }

    /**
     * Maximum sample rate we will hand to the audio output. Auto = the highest rate the connected USB DAC reports (at least 192 kHz).
     * A fixed choice is used as is; if the output rejects it, Engine.decodeNative steps down one 2:1 stage at a time.
     */
    public static int cap() {
        int pref = CAP_HZ[Math.max(0, Math.min(CAP_HZ.length - 1, capIndex()))];
        return pref == 0 ? deviceMax() : pref;
    }

    /** Number of 2:1 stages needed so that rate / 2^k fits under the cap. */
    public static int factor(int rate, int cap) {
        int k = 0;
        while ((rate >> k) > cap && k < 8) {
            k++;
        }
        return k;
    }

    // ------------------------------------------------------------------------------------------ probing

    static final String[] EXT = {".wav", ".wave", ".rf64", ".bw64", ".w64", ".bwf"};

    public static boolean looksWav(String name) {
        if (name == null) {
            return false;
        }
        String n = name.toLowerCase(Locale.ROOT);
        for (String e : EXT) {
            if (n.endsWith(e)) {
                return true;
            }
        }
        return false;
    }

    /** Reads (once) the WAV-family header of a track. Returns null for other formats or on any error. */
    public static Wav probe(Context c, Engine.T t) {
        if (t.probed) {
            return t.wav;
        }
        t.probed = true;
        ParcelFileDescriptor pfd = null;
        try {
            pfd = c.getContentResolver().openFileDescriptor(t.u, "r");
            FileChannel fc = new FileInputStream(pfd.getFileDescriptor()).getChannel();
            Wav w = Wav.parse(fc);
            t.wav = w;
            if (w != null) {
                t.rate = w.rate;
                t.dxd = isDxd(w.rate);
                if (t.dur <= 0 && w.supported()) {
                    t.dur = w.durationMs();
                }
            }
        } catch (Throwable th) {
            t.wav = null;
        } finally {
            try {
                if (pfd != null) {
                    pfd.close();
                }
            } catch (Throwable th2) {
            }
        }
        return t.wav;
    }

    /** 8.0: reads (once) the DSF / DSDIFF header of a track. Returns null for other formats or on any error. */
    public static Dsd probeDsd(Context c, Engine.T t) {
        if (t.dsdProbed) {
            return t.dsd;
        }
        t.dsdProbed = true;
        ParcelFileDescriptor pfd = null;
        try {
            pfd = c.getContentResolver().openFileDescriptor(t.u, "r");
            FileChannel fc = new FileInputStream(pfd.getFileDescriptor()).getChannel();
            Dsd d = Dsd.parse(fc);
            t.dsd = d;
            if (d != null && t.dur <= 0 && d.supported()) {
                t.dur = d.durationMs();
            }
        } catch (Throwable th) {
            t.dsd = null;
        } finally {
            try {
                if (pfd != null) {
                    pfd.close();
                }
            } catch (Throwable th2) {
            }
        }
        return t.dsd;
    }

    /** Library import helper: copy ID3 title / artist / album and duration of a DSD file into the track. */
    public static void applyDsdInfo(Context c, Engine.T t) {
        Dsd d = probeDsd(c, t);
        if (d == null) {
            return;
        }
        if (d.title != null) {
            t.title = d.title;
        }
        if (d.artist != null) {
            t.artist = d.artist;
        }
        if (d.album != null) {
            t.album = d.album;
        }
    }

    /** Library import helper: copy INFO tags and duration of a WAV-family file into the track. */
    public static void applyInfo(Context c, Engine.T t) {
        Wav w = probe(c, t);
        if (w == null) {
            return;
        }
        String s = w.info.get("INAM");
        if (s != null) {
            t.title = s;
        }
        s = w.info.get("IART");
        if (s != null) {
            t.artist = s;
        }
        s = w.info.get("IPRD");
        if (s != null) {
            t.album = s;
        }
        if (t.dur <= 0 && w.supported()) {
            t.dur = w.durationMs();
        }
    }

    /** Which files go through the native reader: every non-RIFF container, and anything above 192 kHz. */
    public static boolean wantsNative(Wav w) {
        return w != null && w.supported() && !w.truncated && (w.container != Wav.RIFF || w.rate > 192000 || w.ch > 2);
    }

    public static String chName(int ch) {
        return ch == 1 ? "mono" : ch == 2 ? "stereo" : ch + " ch";
    }

    /** "RF64 · 24-bit PCM · 352.8 kHz · stereo". */
    public static String describe(Wav w) {
        return w.containerName() + " · " + w.sampleFormat() + " · " + khz(w.rate) + " · " + chName(w.ch);
    }

    // ------------------------------------------------------------------------------------------ down-sampler

    /** One linear-phase FIR 2:1 decimation stage (Kaiser window, about 100 dB stop-band, passband 40 kHz or 30% of the output rate). */
    static final class Half {
        final float[] h;
        final int n, ch;
        float[] tmp = new float[0];
        int tl;

        Half(int fi, int ch) {
            this.ch = ch;
            double fo = fi / 2.0;
            double fp = Math.min(40000.0, 0.3 * fo);
            double delta = Math.max(0.02, (fo - 2 * fp) / fi);
            int taps = (int) Math.ceil(92.0 / (2.285 * 2 * Math.PI * delta)) + 1;
            taps = Math.max(15, Math.min(255, taps)) | 1;
            n = taps;
            h = new float[n];
            double beta = 10.06, m = (n - 1) / 2.0, sum = 0;
            double[] d = new double[n];
            for (int k = 0; k < n; k++) {
                double x = k - m;
                double sinc = x == 0 ? 1.0 : Math.sin(Math.PI * 0.5 * x) / (Math.PI * 0.5 * x);
                double r = x / m;
                double w = bessel(beta * Math.sqrt(Math.max(0, 1 - r * r))) / bessel(beta);
                d[k] = 0.5 * sinc * w;
                sum += d[k];
            }
            for (int k = 0; k < n; k++) {
                h[k] = (float) (d[k] / sum);
            }
        }

        static double bessel(double x) {
            double s = 1, t = 1, q = x * x / 4;
            for (int k = 1; k < 60; k++) {
                t *= q / ((double) k * k);
                s += t;
                if (t < 1e-12 * s) {
                    break;
                }
            }
            return s;
        }

        void reset() {
            tl = 0;
        }

        /** Consumes `frames` interleaved frames, returns the number of output frames written to out. */
        int process(float[] in, int frames, float[] out) {
            int need = (tl + frames) * ch;
            if (tmp.length < need) {
                tmp = Arrays.copyOf(tmp, need + n * ch);
            }
            System.arraycopy(in, 0, tmp, tl * ch, frames * ch);
            tl += frames;
            int no = 0, pos = 0;
            while (pos + n <= tl) {
                for (int c = 0; c < ch; c++) {
                    double acc = 0;
                    int base = pos * ch + c;
                    for (int k = 0; k < n; k++) {
                        acc += h[k] * tmp[base + k * ch];
                    }
                    out[no * ch + c] = (float) acc;
                }
                no++;
                pos += 2;
            }
            System.arraycopy(tmp, pos * ch, tmp, 0, (tl - pos) * ch);
            tl -= pos;
            return no;
        }
    }

    /** A cascade of 2:1 stages (rate / 2^k). */
    public static final class Chain {
        final Half[] st;
        final int ch;
        float[] a = new float[0], b = new float[0];

        public Chain(int rate, int ch, int k) {
            this.ch = ch;
            st = new Half[k];
            int r = rate;
            for (int i = 0; i < k; i++) {
                st[i] = new Half(r, ch);
                r /= 2;
            }
        }

        public void reset() {
            for (Half h : st) {
                h.reset();
            }
        }

        /** Returns the number of frames in the result, which is left in {@link #result()}. */
        public int process(float[] in, int frames) {
            float[] cur = in;
            int n = frames;
            for (Half h : st) {
                int cap = (n + h.tl) / 2 + 2;
                float[] dst = cur == a ? b : a;
                if (dst.length < cap * ch) {
                    if (dst == a) {
                        a = new float[cap * ch];
                        dst = a;
                    } else {
                        b = new float[cap * ch];
                        dst = b;
                    }
                }
                n = h.process(cur, n, dst);
                cur = dst;
            }
            res = cur;
            return n;
        }

        float[] res;

        public float[] result() {
            return res;
        }
    }

    // ------------------------------------------------------------------------------------------ settings screen

    /** Settings → DXD & large WAV. */
    static View settings() {
        final Main M = Main.I;
        final LinearLayout prev = new LinearLayout(M);
        prev.setOrientation(LinearLayout.HORIZONTAL);
        prev.setPadding((int) (14 * M.d), (int) (10 * M.d), (int) (14 * M.d), (int) (10 * M.d));
        final Runnable draw = new java.lang.Runnable() { @Override public void run() {
            prev.removeAllViews();
            TextView l = Y.t("Preview", 13.0f, Y.INK2, false);
            prev.addView(l, new LinearLayout.LayoutParams(0, -2, 1.0f));
            prev.addView(badge(352800));
            View sp2 = new View(M);
            prev.addView(sp2, new LinearLayout.LayoutParams((int) (8 * M.d), 1));
            prev.addView(badge(1536000));
        } };
        draw.run();
        String color = COLOR_NAMES[Math.max(0, Math.min(5, sp().getInt("dxd_color", 0)))];
        final TextView[] colorRow = new TextView[1];
        View rowText = Y.rowNav("Badge text", badgeLabel(), new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            Y.input("Badge text (up to 10 characters)", badgeLabel(), new Y.StrCb() {
                @Override
                public void on(String s) {
                    if (s.length() > 10) {
                        s = s.substring(0, 10);
                    }
                    sp().edit().putString("dxd_text", s).apply();
                    draw.run();
                    M.flash("BADGE TEXT: " + s);
                }
            });
        } });
        View rowColor = Y.rowNav("Badge colour", color, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            Y.list("Badge colour", COLOR_NAMES, new Y.IntCb() {
                @Override
                public void on(int i) {
                    sp().edit().putInt("dxd_color", i).apply();
                    draw.run();
                    M.flash("BADGE COLOUR: " + COLOR_NAMES[i].toUpperCase());
                }
            });
        } });
        View segStyle = Y.seg(STYLES, sp().getInt("dxd_style", 0), new Y.IntCb() {
            @Override
            public void on(int i) {
                sp().edit().putInt("dxd_style", i).apply();
                draw.run();
            }
        });
        LinearLayout styleBox = Y.col();
        styleBox.setPadding((int) (14 * M.d), (int) (8 * M.d), (int) (14 * M.d), (int) (8 * M.d));
        styleBox.addView(Y.t("Badge style", 15.0f, Y.INK, false));
        styleBox.addView(segStyle, Y.lp(-1, -2, 6.0f));
        View capSeg;
        LinearLayout capBox = Y.col();
        capBox.setPadding((int) (14 * M.d), (int) (8 * M.d), (int) (14 * M.d), (int) (8 * M.d));
        capBox.addView(Y.t("Maximum output rate", 15.0f, Y.INK, false));
        capSeg = Y.seg(CAPS, capIndex(), new Y.IntCb() {
            @Override
            public void on(int i) {
                sp().edit().putInt("dxd_cap2", i).apply();
            }
        });
        capBox.addView(capSeg, Y.lp(-1, -2, 6.0f));
        capBox.addView(Y.t("Files above this rate are down-sampled with a linear-phase FIR filter (about 100 dB stop-band) before output. Auto uses the highest rate your USB DAC reports (at least 192 kHz); with no DAC it uses 192 kHz. If the output rejects a rate, Aura steps down automatically. Down-sampling is never bit-perfect.", 12.0f, Y.INK2, false), Y.lp(-1, -2, 4.0f));
        return Scr.sub("DXD & LARGE WAV", prev,
                Y.rowSwitch("Show DXD badge", badgeOn(), new Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        sp().edit().putBoolean("dxd_on", z).apply();
                    }
                }, "Shown in Now Playing and the signal path for 352.8 kHz – 1.536 MHz files."),
                Y.rowSwitch("Show sample rate in badge", sp().getBoolean("dxd_rate", true), new Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        sp().edit().putBoolean("dxd_rate", z).apply();
                        draw.run();
                    }
                }, "e.g. \"DXD 352.8k\" instead of \"DXD\"."),
                rowText, rowColor, styleBox, capBox,
                Scr.note("Native playback: RIFF above 192 kHz, RF64, BW64 and Wave64 (8/16/24/32-bit PCM, 32/64-bit float) are read directly by Aura, not by Android's decoders. Tags: long-press a WAV in the library menu → Edit WAV tags (stored as RIFF INFO; the audio is never rewritten)."));
    }

    // ------------------------------------------------------------------------------------------ tag editor

    static Engine.T pendingT;
    static Map<String, String> pendingEdits;

    /** Tag editor screen for a WAV-family track. */
    static View editor(final Engine.T t) {
        final Main M = Main.I;
        final Wav w = probe(M, t);
        LinearLayout col = Y.col();
        col.addView(Y.bar("EDIT WAV TAGS", "ic_back", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            M.pop();
        } }, new View[0]));
        LinearLayout body = Y.col();
        body.setPadding((int) (10 * M.d), (int) (8 * M.d), (int) (10 * M.d), (int) (10 * M.d));
        body.addView(Y.t(w == null ? "Not a WAV-family file" : describe(w), 12.0f, Y.INK2, true));
        final EditText[] et = new EditText[Wav.TAGS.length];
        for (int i = 0; i < Wav.TAGS.length; i++) {
            body.addView(Y.t(Wav.TAGS[i][1].toUpperCase(), 11.0f, Y.INK2, true), Y.lp(-1, -2, 8.0f));
            EditText e = new EditText(M);
            String cur = w != null && w.info.get(Wav.TAGS[i][0]) != null ? w.info.get(Wav.TAGS[i][0]) : (i == 0 ? t.title : i == 1 ? t.artist : i == 2 ? t.album : "");
            e.setText(cur == null ? "" : cur);
            e.setSingleLine(i != 6);
            e.setInputType(i == 3 || i == 5 ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | (i == 6 ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
            Th.tc(e, Y.LF);
            Th.hc(e, -2000027798);
            Y.lcd(e, 8.0f);
            e.setPadding((int) (12 * M.d), (int) (10 * M.d), (int) (12 * M.d), (int) (10 * M.d));
            e.setTypeface(Typeface.MONOSPACE);
            body.addView(e);
            et[i] = e;
        }
        body.addView(Y.t("Written as RIFF INFO (INAM, IART, IPRD, ICRD, IGNR, ITRK, ICMT). The audio data is not rewritten and no other chunk is moved. Empty fields remove the tag.", 12.0f, Y.INK2, false), Y.lp(-1, -2, 8.0f));
        TextView save = Y.gbtn("Save tags", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            Map<String, String> m = new LinkedHashMap<>();
            for (int i = 0; i < Wav.TAGS.length; i++) {
                m.put(Wav.TAGS[i][0], et[i].getText().toString().trim());
            }
            save(t, m);
        } });
        body.addView(save, Y.lp(-1, -2, 12.0f));
        col.addView(Y.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        return col;
    }

    /** Writes the tags on a background thread; asks Android for write access when needed. */
    static void save(final Engine.T t, final Map<String, String> edits) {
        final Main M = Main.I;
        M.flash("SAVING TAGS…");
        new Thread(new java.lang.Runnable() { @Override public void run() {
            String err = null;
            boolean ask = false;
            ParcelFileDescriptor pfd = null;
            try {
                pfd = M.getContentResolver().openFileDescriptor(t.u, "rw");
                FileChannel rd = new FileInputStream(pfd.getFileDescriptor()).getChannel();
                FileChannel wr = new FileOutputStream(pfd.getFileDescriptor()).getChannel();
                Wav.writeTags(rd, wr, edits);
            } catch (SecurityException se) {
                ask = true;
            } catch (java.io.FileNotFoundException fe) {
                err = "The file is read-only here (" + fe.getMessage() + "). For a music folder, remove it and add it again so Aura gets write access.";
            } catch (Throwable th) {
                err = th.getMessage() == null ? th.toString() : th.getMessage();
            } finally {
                try {
                    if (pfd != null) {
                        pfd.close();
                    }
                } catch (Throwable th2) {
                }
            }
            final String fe2 = err;
            final boolean ask2 = ask;
            M.h.post(new java.lang.Runnable() { @Override public void run() {
                if (ask2) {
                    requestWrite(t, edits);
                } else if (fe2 != null) {
                    Y.msg("TAGS NOT SAVED", fe2);
                } else {
                    done(t, edits);
                }
            } });
        } }).start();
    }

    static void requestWrite(Engine.T t, Map<String, String> edits) {
        Main M = Main.I;
        try {
            if (Build.VERSION.SDK_INT >= 30 && "media".equals(t.u.getAuthority())) {
                PendingIntent pi = MediaStore.createWriteRequest(M.getContentResolver(), Collections.singletonList(t.u));
                pendingT = t;
                pendingEdits = edits;
                M.startIntentSenderForResult(pi.getIntentSender(), 7, null, 0, 0, 0);
                return;
            }
        } catch (Throwable th) {
        }
        Y.msg("TAGS NOT SAVED", "Android did not allow writing to this file. Files added from a music folder need that folder to be added again (so Aura gets write access); files from the system library ask for permission.");
    }

    /** Called from Main.onActivityResult(7). */
    static void onWriteGranted(boolean ok) {
        if (ok && pendingT != null) {
            Engine.T t = pendingT;
            Map<String, String> e = pendingEdits;
            pendingT = null;
            pendingEdits = null;
            save(t, e);
        } else {
            pendingT = null;
            pendingEdits = null;
            Main.I.flash("WRITE ACCESS DENIED");
        }
    }

    static void done(Engine.T t, Map<String, String> edits) {
        Main M = Main.I;
        String v = edits.get("INAM");
        if (v != null && v.length() > 0) {
            t.title = v;
        }
        v = edits.get("IART");
        if (v != null && v.length() > 0) {
            t.artist = v;
        }
        v = edits.get("IPRD");
        t.album = v == null ? "" : v;
        t.probed = false;
        t.wav = null;
        probe(M, t);
        try {
            M.index();
            M.refresh();
        } catch (Throwable th) {
        }
        M.flash("TAGS SAVED");
        M.pop();
    }
}
