package com.aura.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * 10.0 DSP Studio: settings, persistence and screens for the native effect blocks (graphic EQ with 10 / 15 / 31 bands, compressor,
 * dynamic EQ, saturation, true-peak limiter, FIR convolution) plus the overview with the signal-chain picture.
 *
 * Everything here changes the real audio path: the values are sent to the native core (Nat.nGeq / nComp / nDynEq / nSat / nLimiter /
 * nConv*) by {@link Sink.Oboe#syncFx}. The native engine is required; on the AudioTrack fallback these stages are not applied and the
 * screens say so. In bit-perfect mode the native core bypasses all of them.
 *
 * Processing order (native core): normalisation gain, Graphic EQ, Parametric EQ, Convolution, stereo DSP, Saturation, Dynamic EQ,
 * Compressor, True-peak limiter, volume. The Java-side balance / width / mono / crossfeed run before the native stages; they are linear, so
 * their position relative to the EQs does not change the result.
 */
final class Fx {
    private Fx() {
    }

    static final int[] MODES = {10, 15, 31};
    static final String[] BUILTIN = {"Flat", "Bass boost", "Treble boost", "Vocal", "V-shape"};
    static final float[][] BUILTIN_10 = {
            {0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
            {6, 5, 3.5f, 1.5f, 0, 0, 0, 0, 0, 0},
            {0, 0, 0, 0, 0, 0, 1.5f, 3, 4.5f, 5.5f},
            {-2, -1.5f, -1, 0, 1.5f, 3, 3, 2, 0.5f, -1},
            {5, 4, 2, 0, -2, -2, 0, 2, 4, 5}};

    // ---------------------------------------------------------------- state
    static volatile boolean master = true;
    static boolean geqOn;
    static int geqMode = 10;
    static float geqPre;
    static final float[][] geq = new float[3][31];     // independent gains per mode (10 / 15 / 31)
    static boolean cOn;
    static float cThr = -18f, cRatio = 3f, cKnee = 6f, cAtt = 10f, cRel = 120f, cMk;
    static boolean cAuto;
    static boolean sOn;
    static float sDrive = 6f, sMix = 0.5f;
    static boolean dOn;
    static int dSel;
    // per band: on, f, q, thr, ratio, range, att, rel, mode
    static final float[][] dyn = new float[4][9];
    static boolean limOn;
    static float limCeil = -1f, limRel = 120f;
    static boolean convOn;
    static boolean convNorm = true;
    static float convGain;
    static String convName = "";
    static String convInfo = "";
    static volatile int ver;
    static volatile int irVer;
    static final ExecutorService ex = Executors.newSingleThreadExecutor();

    static {
        for (int i = 0; i < 4; i++) {
            float[] d = dyn[i];
            d[0] = 0;
            d[1] = 1000f * (i + 1) * (i + 1) / 2f;
            d[2] = 2f;
            d[3] = -30f;
            d[4] = 3f;
            d[5] = -6f;
            d[6] = 10f;
            d[7] = 120f;
            d[8] = 0;
        }
    }

    static int modeIdx() {
        return geqMode == 31 ? 2 : geqMode == 15 ? 1 : 0;
    }

    static float[] gains() {
        return geq[modeIdx()];
    }

    // ---------------------------------------------------------------- persistence
    /** 15.6: true when Stage, 8D or Reverb is on. DSD then plays as PCM, because DoP is bit-perfect and cannot be processed. */
    static boolean spatialOn() {
        return Amp360.on || master && (Stage.on || Eight.on || ReverbFx.on);
    }

    static void load(SharedPreferences sp) {
        try {
            Amp360.load(sp);
            Stage.load(sp);
            Eight.load(sp);
            ReverbFx.load(sp);
            master = sp.getBoolean("fx_master", true);
            geqOn = sp.getBoolean("fx_geq_on", false);
            geqMode = sp.getInt("fx_geq_mode", 10);
            geqPre = sp.getFloat("fx_geq_pre", 0f);
            for (int m = 0; m < 3; m++) {
                String[] p = sp.getString("fx_geq_g" + MODES[m], "").split(",");
                for (int i = 0; i < 31 && i < p.length; i++) {
                    try {
                        geq[m][i] = Float.parseFloat(p[i]);
                    } catch (Exception e) {
                    }
                }
            }
            cOn = sp.getBoolean("fx_c_on", false);
            cThr = sp.getFloat("fx_c_thr", -18f);
            cRatio = sp.getFloat("fx_c_ratio", 3f);
            cKnee = sp.getFloat("fx_c_knee", 6f);
            cAtt = sp.getFloat("fx_c_att", 10f);
            cRel = sp.getFloat("fx_c_rel", 120f);
            cMk = sp.getFloat("fx_c_mk", 0f);
            cAuto = sp.getBoolean("fx_c_auto", false);
            sOn = sp.getBoolean("fx_s_on", false);
            sDrive = sp.getFloat("fx_s_drive", 6f);
            sMix = sp.getFloat("fx_s_mix", 0.5f);
            dOn = sp.getBoolean("fx_d_on", false);
            for (int i = 0; i < 4; i++) {
                String[] p = sp.getString("fx_d_b" + i, "").split(",");
                for (int k = 0; k < 9 && k < p.length; k++) {
                    try {
                        dyn[i][k] = Float.parseFloat(p[k]);
                    } catch (Exception e) {
                    }
                }
            }
            limOn = sp.getBoolean("fx_lim_on", false);
            limCeil = sp.getFloat("fx_lim_ceil", -1f);
            limRel = sp.getFloat("fx_lim_rel", 120f);
            convOn = sp.getBoolean("fx_conv_on", false);
            convNorm = sp.getBoolean("fx_conv_norm", true);
            convGain = sp.getFloat("fx_conv_gain", 0f);
            convName = sp.getString("fx_conv_name", "");
        } catch (Throwable t) {
        }
    }

    static void save() {
        Main m = Main.I;
        if (m == null) {
            return;
        }
        SharedPreferences.Editor e = m.sp.edit();
        e.putBoolean("fx_master", master).putBoolean("fx_geq_on", geqOn).putInt("fx_geq_mode", geqMode).putFloat("fx_geq_pre", geqPre);
        for (int k = 0; k < 3; k++) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < MODES[k]; i++) {
                sb.append(i > 0 ? "," : "").append(geq[k][i]);
            }
            e.putString("fx_geq_g" + MODES[k], sb.toString());
        }
        e.putBoolean("fx_c_on", cOn).putFloat("fx_c_thr", cThr).putFloat("fx_c_ratio", cRatio).putFloat("fx_c_knee", cKnee).putFloat("fx_c_att", cAtt)
                .putFloat("fx_c_rel", cRel).putFloat("fx_c_mk", cMk).putBoolean("fx_c_auto", cAuto);
        e.putBoolean("fx_s_on", sOn).putFloat("fx_s_drive", sDrive).putFloat("fx_s_mix", sMix).putBoolean("fx_d_on", dOn);
        for (int i = 0; i < 4; i++) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < 9; k++) {
                sb.append(k > 0 ? "," : "").append(dyn[i][k]);
            }
            e.putString("fx_d_b" + i, sb.toString());
        }
        e.putBoolean("fx_lim_on", limOn).putFloat("fx_lim_ceil", limCeil).putFloat("fx_lim_rel", limRel);
        e.putBoolean("fx_conv_on", convOn).putBoolean("fx_conv_norm", convNorm).putFloat("fx_conv_gain", convGain).putString("fx_conv_name", convName);
        e.apply();
    }

    // ---------------------------------------------------------------- engine link
    static Sink.Oboe live() {
        try {
            Engine e = Engine.I;
            Engine.Out o = e == null ? null : e.liveOut;
            if (o != null && o.at instanceof Sink.Oboe) {
                return (Sink.Oboe) o.at;
            }
        } catch (Throwable t) {
        }
        return null;
    }

    /** True when the native engine runs the graphic EQ (the legacy Java 10-band EQ must then stay off so nothing is processed twice). */
    static boolean geqNative(Engine.Out out) {
        return geqOn && master && out != null && out.at instanceof Sink.Oboe && ((Sink.Oboe) out.at).isFloat;
    }

    /** Call after any change: stores the settings and hands them to the live native stream. */
    static void changed() {
        ver++;
        save();
        ex.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Sink.Oboe s = live();
                    if (s != null) {
                        s.syncFx(false);
                    }
                } catch (Throwable t) {
                }
            }
        });
    }

    /** Sends every effect block to the native core. Called with the Oboe lock held. */
    static void send(long h) {
        final boolean m = master;
        Nat.nGeq(h, geqMode, gains().clone(), geqPre, geqOn && m);
        Nat.nComp(h, cOn && m, cThr, cRatio, cKnee, cAtt, cRel, cMk, cAuto);
        Nat.nSat(h, sOn && m, sDrive, sMix);
        float[] b = new float[36];
        for (int i = 0; i < 4; i++) {
            System.arraycopy(dyn[i], 0, b, i * 9, 9);
        }
        Nat.nDynEq(h, dOn && m, 4, b);
        Nat.nLimiter(h, limOn && m, limCeil, limRel);
        Nat.nConvEnable(h, convOn && m);
        Stage.send(h, m);
        Eight.send(h, m);
        ReverbFx.send(h, m);
    }

    static File irFile() {
        Main m = Main.I;
        return m == null ? null : new File(m.getFilesDir(), "fx_ir.wav");
    }

    /** Loads the stored impulse response into a native stream. Worker / decode thread only. Returns the native info string. */
    static String loadIr(long h) {
        try {
            File f = irFile();
            if (f == null || !f.exists()) {
                Nat.nConvClear(h);
                return "";
            }
            byte[] data = new byte[(int) f.length()];
            java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f));
            try {
                in.readFully(data);
            } finally {
                in.close();
            }
            return Nat.nConvLoad(h, data, convNorm, convGain);
        } catch (Throwable t) {
            return "ok=0;err=" + t + ";";
        }
    }

    /** The user picked an impulse-response WAV: copy it into private storage and load it (off the UI thread). */
    static void onIrPicked(final Uri uri) {
        final Main m = Main.I;
        if (m == null || uri == null) {
            return;
        }
        ex.execute(new Runnable() {
            @Override
            public void run() {
                String msg;
                try {
                    InputStream in = m.getContentResolver().openInputStream(uri);
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[65536];
                    int n;
                    long total = 0;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > 96L * 1024 * 1024) {
                            throw new Exception("file is larger than 96 MB");
                        }
                        bo.write(buf, 0, n);
                    }
                    in.close();
                    FileOutputStream fo = new FileOutputStream(irFile());
                    fo.write(bo.toByteArray());
                    fo.close();
                    String name = uri.getLastPathSegment();
                    convName = name == null ? "impulse.wav" : name.substring(name.lastIndexOf('/') + 1);
                    irVer++;
                    Sink.Oboe s = live();
                    msg = s != null ? s.syncFx(true) : "";
                    if (s == null) {
                        convInfo = "Stored. It is loaded when the native engine starts playing.";
                    }
                    save();
                } catch (Throwable t) {
                    msg = "ok=0;err=" + t + ";";
                    convInfo = "Could not read the file: " + t;
                }
                final String res = msg;
                m.h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (res.length() > 0) {
                            describeIr(res);
                        }
                        m.flash(convInfo.startsWith("Impulse") ? "IMPULSE RESPONSE LOADED" : "IMPULSE RESPONSE: SEE DETAILS");
                    }
                });
            }
        });
    }

    static void describeIr(String info) {
        if ("1".equals(Nat.field(info, "ok"))) {
            convInfo = "Impulse response loaded. IR rate " + Nat.field(info, "irrate") + " Hz, " + Nat.field(info, "irframes") + " frames, used " + Nat.field(info, "used")
                    + " frames, " + Nat.field(info, "parts") + " partitions, gain " + Nat.field(info, "gain") + " dB"
                    + ("1".equals(Nat.field(info, "resampled")) ? ", resampled to the stream rate" : "") + ("1".equals(Nat.field(info, "truncated")) ? ", TRUNCATED (too long)" : "")
                    + ". Latency " + Nat.field(info, "lat") + " frames.";
        } else if (info.length() > 0) {
            convInfo = "Not loaded: " + Nat.field(info, "err");
        }
    }

    static void pickIr() {
        Main m = Main.I;
        if (m == null) {
            return;
        }
        android.content.Intent i = new android.content.Intent("android.intent.action.OPEN_DOCUMENT");
        i.setType("*/*");
        i.putExtra("android.intent.extra.MIME_TYPES", new String[]{"audio/wav", "audio/x-wav", "audio/vnd.wave", "application/octet-stream"});
        i.addCategory("android.intent.category.OPENABLE");
        m.startActivityForResult(i, 9);
    }

    // ---------------------------------------------------------------- state helpers for the overview
    static boolean bitPerfectNow() {
        Engine e = Engine.I;
        return e != null && e.bitPerfectActive;
    }

    static boolean nativeNow() {
        Sink.Oboe s = live();
        return s != null && s.isFloat;
    }

    static String geqLabel() {
        return geqOn ? geqMode + "-band" : "off";
    }

    static boolean dynAny() {
        for (int i = 0; i < 4; i++) {
            if (dyn[i][0] != 0f) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- signal chain picture
    static final String[] CHAIN = {"SRC", "PRE", "GEQ", "PEQ", "CONV", "XFD", "SAT", "DYN", "COMP", "LIM", "VOL", "OUT"};

    static boolean[] chainState() {
        Engine e = Engine.I;
        boolean bp = bitPerfectNow();
        boolean m = master && !bp;
        boolean[] a = new boolean[CHAIN.length];
        a[0] = true;
        a[1] = m && e != null && (e.pre != 0f);
        a[2] = m && geqOn;
        a[3] = m && Px.on;
        a[4] = m && convOn;
        a[5] = m && e != null && (e.xfeed || e.mono || e.width != 1f || e.bal != 0f || e.swap || e.inv);
        a[6] = m && sOn;
        a[7] = m && dOn && dynAny();
        a[8] = m && cOn;
        a[9] = m && (limOn || Px.lim);
        a[10] = !bp && e != null && e.vol != 1f;
        a[11] = true;
        return a;
    }

    /** Theme-aware picture of the processing chain; lit blocks are active. */
    static final class ChainView extends View {
        final Paint p = new Paint(1);
        final RectF r = new RectF();

        ChainView(Context c) {
            super(c);
            com.aura.player.Y.lcd(this, 8.0f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float d = Main.I.d;
            boolean[] on = chainState();
            int perRow = 6;
            float w = getWidth() - 16f * d;
            float bw = (w - (perRow - 1) * 10f * d) / perRow, bh = 30f * d;
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            p.setTextSize(10f * d);
            for (int i = 0; i < CHAIN.length; i++) {
                int row = i / perRow, col = i % perRow;
                float x = 8f * d + col * (bw + 10f * d), y = 10f * d + row * (bh + 22f * d);
                r.set(x, y, x + bw, y + bh);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Th.m(on[i] ? com.aura.player.Y.G1 : com.aura.player.Y.S2));
                canvas.drawRoundRect(r, 6f * d, 6f * d, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.2f * d);
                p.setColor(Th.m(com.aura.player.Y.S4));
                canvas.drawRoundRect(r, 6f * d, 6f * d, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Th.m(on[i] ? com.aura.player.Y.S1 : com.aura.player.Y.INK2));
                canvas.drawText(CHAIN[i], x + bw / 2f, y + bh / 2f + 3.5f * d, p);
                if (col < perRow - 1) {
                    p.setColor(Th.m(com.aura.player.Y.INK2));
                    canvas.drawText(">", x + bw + 5f * d, y + bh / 2f + 3.5f * d, p);
                }
            }
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            setMeasuredDimension(View.MeasureSpec.getSize(wSpec), (int) (Main.I.d * (20f + 2 * 30f + 22f)));
        }
    }

    // ---------------------------------------------------------------- Graphic EQ response graph
    static final class GeqGraph extends View {
        final Paint p = new Paint(1);
        final Path path = new Path();

        GeqGraph(Context c) {
            super(c);
            com.aura.player.Y.lcd(this, 8.0f);
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            setMeasuredDimension(View.MeasureSpec.getSize(wSpec), (int) (Main.I.d * 170f));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float d = Main.I.d, w = getWidth(), h = getHeight();
            float l = 34f * d, t = 12f * d, rr = w - 12f * d, b = h - 22f * d;
            float range = 12f;
            int ink = Th.m(com.aura.player.Y.LF);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1f * d);
            p.setTextSize(9f * d);
            p.setTypeface(Typeface.create(Typeface.MONOSPACE, 0));
            for (int k = -2; k <= 2; k++) {
                float y = t + (1f - (k * 6f + range) / (2f * range)) * (b - t);
                p.setColor((ink & 0xFFFFFF) | (k == 0 ? 0x60000000 : 0x28000000));
                canvas.drawLine(l, y, rr, y, p);
                p.setStyle(Paint.Style.FILL);
                p.setTextAlign(Paint.Align.RIGHT);
                p.setColor((ink & 0xFFFFFF) | 0xB0000000);
                canvas.drawText(String.format(Locale.US, "%+d", k * 6), l - 4f * d, y + 3f * d, p);
                p.setStyle(Paint.Style.STROKE);
            }
            double[] marks = {20, 100, 1000, 10000, 20000};
            String[] lab = {"20", "100", "1k", "10k", "20k"};
            p.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < marks.length; i++) {
                float x = l + (float) (Math.log10(marks[i] / 20.0) / 3.0) * (rr - l);
                p.setStyle(Paint.Style.STROKE);
                p.setColor((ink & 0xFFFFFF) | 0x30000000);
                canvas.drawLine(x, t, x, b, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor((ink & 0xFFFFFF) | 0xB0000000);
                canvas.drawText(lab[i], Math.max(l + 6f * d, Math.min(rr - 8f * d, x)), h - 7f * d, p);
            }
            int n = 200;
            {
                float[] g = gains();
                int cnt = GraphicLayoutJ.count(geqMode);
                float[] fr = GraphicLayoutJ.freqs(geqMode);
                path.reset();
                for (int i = 0; i < n; i++) {
                    double hz = 20.0 * Math.pow(1000.0, i / (double) (n - 1)), db = 0;
                    for (int k = 0; k < cnt; k++) {
                        if (g[k] == 0f) {
                            continue;
                        }
                        Peq.Band bd = new Peq.Band(0, fr[k], g[k], GraphicLayoutJ.q(geqMode));
                        db += Peq.magDb(Peq.coef(bd), hz);
                    }
                    float x = l + (float) (Math.log10(hz / 20.0) / 3.0) * (rr - l);
                    float y = Math.max(t, Math.min(b, t + (1f - ((float) db + range) / (2f * range)) * (b - t)));
                    if (i == 0) {
                        path.moveTo(x, y);
                    } else {
                        path.lineTo(x, y);
                    }
                }
            }
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.2f * d);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(geqOn && master ? Th.m(com.aura.player.Y.G1) : ink);
            canvas.drawPath(path, p);
        }
    }

    /** Java copy of the native ISO layouts (aura_fx.h GraphicLayout) used for drawing and labels. */
    static final class GraphicLayoutJ {
        static final float[] F10 = {31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f};
        static final float[] F15 = {25f, 40f, 63f, 100f, 160f, 250f, 400f, 630f, 1000f, 1600f, 2500f, 4000f, 6300f, 10000f, 16000f};
        static final float[] F31 = {20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f, 125f, 160f, 200f, 250f, 315f, 400f, 500f, 630f, 800f, 1000f, 1250f, 1600f, 2000f, 2500f, 3150f,
                4000f, 5000f, 6300f, 8000f, 10000f, 12500f, 16000f, 20000f};

        static int count(int mode) {
            return mode == 31 ? 31 : mode == 15 ? 15 : 10;
        }

        static float[] freqs(int mode) {
            return mode == 31 ? F31 : mode == 15 ? F15 : F10;
        }

        static float q(int mode) {
            return mode == 31 ? 4.318f : mode == 15 ? 2.145f : 1.414f;
        }
    }

    static String fmtF(float f) {
        return f >= 1000f ? (f % 1000f == 0f ? String.format(Locale.US, "%.0fk", f / 1000f) : String.format(Locale.US, "%.2gk", f / 1000f)) : (f == (int) f ? String.valueOf((int) f) : String.valueOf(f));
    }

    /** Log-frequency interpolation of a 10-band curve onto another layout (used by the built-in presets). */
    static float[] fromTen(float[] g10, int mode) {
        float[] fr = GraphicLayoutJ.freqs(mode);
        int n = GraphicLayoutJ.count(mode);
        float[] out = new float[31];
        for (int i = 0; i < n; i++) {
            double x = Math.log(fr[i]);
            int j = 0;
            while (j < 9 && Math.log(GraphicLayoutJ.F10[j + 1]) < x) {
                j++;
            }
            double x0 = Math.log(GraphicLayoutJ.F10[j]), x1 = Math.log(GraphicLayoutJ.F10[j + 1]);
            double tt = Math.max(0, Math.min(1, (x - x0) / (x1 - x0)));
            out[i] = Math.round((g10[j] + (g10[j + 1] - g10[j]) * (float) tt) * 2f) / 2f;
        }
        return out;
    }

    static float maxBoost(float[] g, int n) {
        float m = 0f;
        for (int i = 0; i < n; i++) {
            m = Math.max(m, g[i]);
        }
        return m;
    }

    // ---------------------------------------------------------------- GEQ presets (per mode, stored locally)
    static JSONObject geqPresets() {
        Main m = Main.I;
        try {
            return new JSONObject(m.sp.getString("fx_geq_presets", "{}"));
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    static String geqText() {
        StringBuilder sb = new StringBuilder();
        sb.append(geqMode).append('|').append(geqPre).append('|');
        float[] g = gains();
        for (int i = 0; i < GraphicLayoutJ.count(geqMode); i++) {
            sb.append(i > 0 ? "," : "").append(g[i]);
        }
        return sb.toString();
    }

    static boolean applyGeqText(String s) {
        try {
            String[] p = s.split("\\|");
            int mode = Integer.parseInt(p[0].trim());
            if (mode != 10 && mode != 15 && mode != 31) {
                return false;
            }
            geqMode = mode;
            geqPre = Float.parseFloat(p[1]);
            String[] v = p[2].split(",");
            float[] g = gains();
            for (int i = 0; i < 31; i++) {
                g[i] = i < v.length && i < mode ? Float.parseFloat(v[i]) : 0f;
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------------- screens
    static LinearLayout section(String title) {
        LinearLayout c = com.aura.player.Y.col();
        c.setPadding(com.aura.player.Y.dp(14f), com.aura.player.Y.dp(10f), com.aura.player.Y.dp(14f), com.aura.player.Y.dp(6f));
        c.addView(com.aura.player.Y.t(title, 11f, com.aura.player.Y.INK2, true));
        return c;
    }

    /** DSP Studio overview (bottom-navigation tab). */
    static View studio() {
        final Main M = Main.I;
        LinearLayout col = com.aura.player.Y.col();
        col.addView(com.aura.player.Y.bar("DSP STUDIO", null, null, new View[0]));
        LinearLayout body = com.aura.player.Y.col();
        body.setPadding(com.aura.player.Y.dp(8f), com.aura.player.Y.dp(8f), com.aura.player.Y.dp(8f), com.aura.player.Y.dp(10f));

        final TextView status = com.aura.player.Y.t("", 11f, com.aura.player.Y.INK2, true);
        final LinearLayout list = com.aura.player.Y.col();
        final ChainView chain = new ChainView(M);
        final Runnable[] rebuild = new Runnable[1];

        Ui.Panel top = com.aura.player.Y.panel(1, false);
        LinearLayout tc = com.aura.player.Y.col();
        tc.addView(com.aura.player.Y.rowSwitch("DSP master switch", master, new com.aura.player.Y.BoolCb() {
            @Override
            public void on(boolean z) {
                master = z;
                changed();
                if (rebuild[0] != null) {
                    rebuild[0].run();
                }
            }
        }, "Turns every processing block below off at once without losing their settings. Bit-perfect mode always bypasses them."));
        top.addView(tc);
        body.addView(top);

        Ui.Panel cp = com.aura.player.Y.panel(1, false);
        LinearLayout cc = com.aura.player.Y.col();
        cc.setPadding(com.aura.player.Y.dp(10f), com.aura.player.Y.dp(10f), com.aura.player.Y.dp(10f), com.aura.player.Y.dp(10f));
        cc.addView(com.aura.player.Y.t("SIGNAL CHAIN", 11f, com.aura.player.Y.INK2, true));
        cc.addView(chain, com.aura.player.Y.lp(-1, -2, 8f));
        cc.addView(status, com.aura.player.Y.lp(-1, -2, 8f));
        cp.addView(cc);
        body.addView(cp, com.aura.player.Y.lp(-1, -2, 8f));

        Ui.Panel lp = com.aura.player.Y.panel(1, false);
        lp.addView(list);
        body.addView(lp, com.aura.player.Y.lp(-1, -2, 8f));
        body.addView(Scr.note("Order in the native engine: normalisation gain, Graphic EQ, Parametric EQ, Convolution, stereo DSP, Saturation, Dynamic EQ, Compressor, true-peak limiter, volume. "
                + "Lit blocks are active. Without the native engine (AudioTrack fallback) only the Parametric EQ and the home-screen Equalizer / stereo DSP run. The home-screen Equalizer is a separate classic EQ and runs independently of the Graphic EQ."), com.aura.player.Y.lp(-1, -2, 8f));

        body.addView(com.aura.player.Y.btn("STEM Lab (offline 4-stem separation)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.push(StemLab.screen());
            }
        }), com.aura.player.Y.lp(-1, -2, 8f));

        rebuild[0] = new Runnable() {
            @Override
            public void run() {
                list.removeAllViews();
                String[][] rows = {
                        {"Graphic EQ", geqOn ? geqMode + "-band, pre-amp " + String.format(Locale.US, "%+.1f", geqPre) + " dB" : "off - 10 / 15 / 31 bands"},
                        {"Parametric EQ", Px.on ? Px.n + " filters active" : "off - up to 32 filters, 7 types"},
                        {"AutoEQ / headphone correction", "Import AutoEQ text into the Parametric EQ"},
                        {"FIR convolution", convOn ? (convName.length() > 0 ? convName : "on") : "off - load a WAV impulse response"},
                        {"Spatial / crossfeed / stereo", "Crossfeed, width, balance, mono, swap, polarity"},
                        {"Reverb", ReverbFx.on ? ReverbFx.PRESETS[ReverbFx.preset] + ", " + String.format(Locale.US, "%.1f s decay, mix %.0f%%", ReverbFx.decay, ReverbFx.mix * 100f) : "off - FDN room / hall / plate / cathedral"},
                        {"8D audio", Eight.on ? Eight.MODES[Eight.mode] + ", " + String.format(Locale.US, "%.1f s per turn", Eight.period) : "off - the sound orbits your head"},
                        {"Stage (3D spatial room)", Stage.on ? "on - 6 movable sources, " + (Stage.retro ? "retro" : "modern") + " view" : "off - place the sound in a 3D room"},
                        {"Dynamic EQ", dOn ? "on" : "off - 4 bands"},
                        {"Compressor", cOn ? String.format(Locale.US, "%.0f dB, %.1f:1", cThr, cRatio) : "off"},
                        {"Limiter & saturation", (limOn ? "true-peak " + String.format(Locale.US, "%.1f", limCeil) + " dB" : "limiter off") + (sOn ? ", saturation on" : "")},
                        {"Reset & recovery", "Clear DSP memory, restore defaults, automatic recovery (10.9)"}};   // 10.2: the "Presets" row was removed (it opened the Graphic EQ again; presets stay inside the Graphic EQ screen)
                for (int i_ = 0; i_ < rows.length; i_++) {
                    final int i = i_;
                    if (i > 0) {
                        list.addView(com.aura.player.Y.divider());
                    }
                    list.addView(com.aura.player.Y.rowNav(rows[i][0], rows[i][1], new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            View s;
                            switch (i) {
                                case 0: s = geqScreen(); break;
                                case 1: s = Peq.screen(); break;
                                case 2: s = autoEqScreen(); break;
                                case 3: s = convScreen(); break;
                                case 4: s = Scr.dspScreen(); break;
                                case 5: s = ReverbFx.screen(); break;
                                case 6: s = Eight.screen(); break;
                                case 7: s = Stage.screen(); break;
                                case 8: s = dynEqScreen(); break;
                                case 9: s = compScreen(); break;
                                case 10: s = limScreen(); break;
                                default: s = Rec.screen(); break;
                            }
                            M.push(s);
                        }
                    }));
                }
                status.setText((master ? "DSP ON" : "DSP MASTER OFF") + (bitPerfectNow() ? "  -  BIT-PERFECT ACTIVE: all processing bypassed" : "")
                        + (nativeNow() ? "  -  native engine" : "  -  no native stream right now (starts with playback)"));
                chain.invalidate();
            }
        };
        rebuild[0].run();
        // refresh when the screen is shown again and when playback state changes
        Pl.bind(col, rebuild[0], null, null);
        col.addView(com.aura.player.Y.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        return col;
    }

    static View autoEqScreen() {
        final Main M = Main.I;
        return Scr.sub("AUTOEQ / HEADPHONE CORRECTION",
                com.aura.player.Y.rowNav("Paste AutoEQ / Equalizer APO text", "Parametric EQ filters (PK, LSC, HSC, LP, HP, NO, AP) are created and run in the audio engine", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        com.aura.player.Y.input("Paste AutoEQ profile text", "", new com.aura.player.Y.StrCb() {
                            @Override
                            public void on(String str) {
                                Px.setProfile(str);
                                changed();
                            }
                        });
                    }
                }),
                com.aura.player.Y.rowNav("Open the Parametric EQ editor", "Edit the imported filters, then export them with Copy text", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        M.push(Peq.screen());
                    }
                }),
                Scr.note("This build has no bundled headphone-measurement database and no automatic target-curve fitting: that needs measurement data with a licence that allows "
                        + "redistribution, which is not in this project, and AMP.C never invents measurements. Import the text file for your headphone from the AutoEQ project "
                        + "(any compatible 'ParametricEQ.txt'); it runs as real filters. The correction strength is the Parametric EQ pre-amp and per-filter gains."));
    }

    // ---- Graphic EQ
    static View geqScreen() {
        final Main M = Main.I;
        final LinearLayout col = com.aura.player.Y.col();
        col.addView(com.aura.player.Y.bar("GRAPHIC EQ", "ic_back", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.pop();
            }
        }, new View[0]));
        final LinearLayout body = com.aura.player.Y.col();
        body.setPadding(com.aura.player.Y.dp(8f), com.aura.player.Y.dp(8f), com.aura.player.Y.dp(8f), com.aura.player.Y.dp(10f));
        final Runnable[] build = new Runnable[1];
        build[0] = new Runnable() {
            @Override
            public void run() {
                body.removeAllViews();
                final int mode = geqMode, cnt = GraphicLayoutJ.count(mode);
                Ui.Panel p0 = com.aura.player.Y.panel(1, false);
                LinearLayout c0 = com.aura.player.Y.col();
                c0.addView(com.aura.player.Y.rowSwitch("Graphic EQ", geqOn, new com.aura.player.Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        geqOn = z;
                        changed();
                    }
                }, "Runs in the native engine before the Parametric EQ. Independent of the home-screen Equalizer: each has its own switch and settings."));
                c0.addView(com.aura.player.Y.divider());
                c0.addView(com.aura.player.Y.rowNav("Bands", mode + " bands (tap to change: 10 / 15 / 31)", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        com.aura.player.Y.list("Graphic EQ bands", new String[]{"10 bands (octave)", "15 bands (2/3 octave)", "31 bands (1/3 octave)"}, new com.aura.player.Y.IntCb() {
                            @Override
                            public void on(int i) {
                                geqMode = MODES[i];
                                changed();
                                build[0].run();
                            }
                        });
                    }
                }));
                p0.addView(c0);
                body.addView(p0);

                final GeqGraph graph = new GeqGraph(M);
                Ui.Panel pg = com.aura.player.Y.panel(3, true);
                LinearLayout cg = com.aura.player.Y.col();
                cg.setPadding(com.aura.player.Y.dp(8f), com.aura.player.Y.dp(10f), com.aura.player.Y.dp(8f), com.aura.player.Y.dp(8f));
                cg.addView(com.aura.player.Y.t("FREQUENCY RESPONSE", 11f, com.aura.player.Y.INK2, true));
                cg.addView(graph, com.aura.player.Y.lp(-1, -2, 6f));
                pg.addView(cg);
                body.addView(pg, com.aura.player.Y.lp(-1, -2, 8f));

                Ui.Panel ps = com.aura.player.Y.panel(3, true);
                LinearLayout cs = com.aura.player.Y.col();
                cs.setPadding(com.aura.player.Y.dp(8f), com.aura.player.Y.dp(10f), com.aura.player.Y.dp(8f), com.aura.player.Y.dp(8f));
                cs.addView(com.aura.player.Y.t("BANDS (dB)", 11f, com.aura.player.Y.INK2, true));
                LinearLayout row = com.aura.player.Y.row();
                final float[] g = gains();
                final TextView[] vals = new TextView[cnt];
                float[] fr = GraphicLayoutJ.freqs(mode);
                for (int i_ = 0; i_ < cnt; i_++) {
                    final int i = i_;
                    LinearLayout c = com.aura.player.Y.col();
                    c.setGravity(1);
                    vals[i] = com.aura.player.Y.t(String.format(Locale.US, "%+.1f", g[i]), 9f, com.aura.player.Y.LF, true);
                    c.addView(vals[i]);
                    Ui.VSlider sl = new Ui.VSlider(M);
                    sl.min = -12f;
                    sl.max = 12f;
                    sl.step = 0.5f;
                    sl.swipeFriendly = true;   // 10.2: a swipe that does not start on the thumb scrolls the BANDS row instead of moving the slider
                    sl.set(g[i]);
                    sl.cb = new Ui.VSlider.Cb() {
                        @Override
                        public void v(float f, boolean z) {
                            if (z) {
                                g[i] = Math.round(f * 2f) / 2f;
                                vals[i].setText(String.format(Locale.US, "%+.1f", g[i]));
                                graph.invalidate();
                                changed();
                            }
                        }
                    };
                    c.addView(sl, new LinearLayout.LayoutParams(com.aura.player.Y.dp(mode == 31 ? 34f : 40f), com.aura.player.Y.dp(170f)));
                    c.addView(com.aura.player.Y.t(fmtF(fr[i]), 9f, com.aura.player.Y.INK2, true));
                    row.addView(c, new LinearLayout.LayoutParams(-2, -2));
                }
                HorizontalScrollView hs = new HorizontalScrollView(M);
                hs.setHorizontalScrollBarEnabled(false);
                hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
                hs.addView(row);
                cs.addView(hs, com.aura.player.Y.lp(-1, -2, 6f));
                cs.addView(com.aura.player.Y.t("<  swipe left / right to reach all " + cnt + " bands  >  drag a handle up or down to set it, tap the track to jump", 9f, com.aura.player.Y.INK2, true), com.aura.player.Y.lp(-1, -2, 4f));
                ps.addView(cs);
                body.addView(ps, com.aura.player.Y.lp(-1, -2, 8f));

                Ui.Panel pp = com.aura.player.Y.panel(1, false);
                LinearLayout cp = com.aura.player.Y.col();
                cp.addView(com.aura.player.Y.rowSlider("Pre-amp", new String[]{"% dB", "-12"}, 24, Math.round(geqPre) + 12, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        geqPre = i - 12;
                        changed();
                    }
                }));
                cp.addView(com.aura.player.Y.divider());
                cp.addView(com.aura.player.Y.rowNav("Auto pre-amp", "Lower the pre-amp by the largest boost so the bands cannot clip", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        geqPre = -Math.min(12f, (float) Math.ceil(maxBoost(g, cnt)));
                        changed();
                        build[0].run();
                    }
                }));
                cp.addView(com.aura.player.Y.divider());
                cp.addView(com.aura.player.Y.rowNav("Reset all bands", "Sets every band and the pre-amp to 0 dB", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        java.util.Arrays.fill(g, 0f);
                        geqPre = 0f;
                        changed();
                        build[0].run();
                    }
                }));
                pp.addView(cp);
                body.addView(pp, com.aura.player.Y.lp(-1, -2, 8f));
                body.addView(presetPanel(build[0]), com.aura.player.Y.lp(-1, -2, 8f));
            }
        };
        build[0].run();
        col.addView(com.aura.player.Y.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        return col;
    }

    static View presetPanel(final Runnable rebuild) {
        final Main M = Main.I;
        Ui.Panel pp = com.aura.player.Y.panel(1, false);
        LinearLayout c = com.aura.player.Y.col();
        c.addView(com.aura.player.Y.rowNav("Load built-in preset", "Flat, bass boost, treble boost, vocal, V-shape (fitted to the current band layout)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                com.aura.player.Y.list("Built-in presets", BUILTIN, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        float[] src = fromTen(BUILTIN_10[i], geqMode);
                        System.arraycopy(src, 0, gains(), 0, 31);
                        geqPre = i == 0 ? 0f : -Math.min(12f, (float) Math.ceil(maxBoost(src, GraphicLayoutJ.count(geqMode))));
                        geqOn = true;
                        changed();
                        rebuild.run();
                    }
                });
            }
        }));
        c.addView(com.aura.player.Y.divider());
        c.addView(com.aura.player.Y.rowNav("Load saved preset", "Presets you saved (any band layout)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final TreeMap<String, String> map = new TreeMap<>();
                JSONObject o = geqPresets();
                java.util.Iterator<String> it = o.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    map.put(k, o.optString(k));
                }
                if (map.isEmpty()) {
                    M.flash("NO SAVED PRESETS YET");
                    return;
                }
                final String[] names = map.keySet().toArray(new String[0]);
                com.aura.player.Y.list("Saved presets", names, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        if (applyGeqText(map.get(names[i]))) {
                            geqOn = true;
                            changed();
                            rebuild.run();
                        } else {
                            M.flash("PRESET COULD NOT BE READ");
                        }
                    }
                });
            }
        }));
        c.addView(com.aura.player.Y.divider());
        c.addView(com.aura.player.Y.rowNav("Save current as preset", "Stored on this phone", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                com.aura.player.Y.input("Save preset as", "My graphic EQ", new com.aura.player.Y.StrCb() {
                    @Override
                    public void on(String str) {
                        String name = str == null ? "" : str.trim();
                        if (name.isEmpty()) {
                            return;
                        }
                        JSONObject o = geqPresets();
                        try {
                            o.put(name, geqText());
                        } catch (Throwable t) {
                        }
                        M.sp.edit().putString("fx_geq_presets", o.toString()).apply();
                        M.flash("PRESET SAVED");
                    }
                });
            }
        }));
        c.addView(com.aura.player.Y.divider());
        c.addView(com.aura.player.Y.rowNav("Delete saved preset", "", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final JSONObject o = geqPresets();
                final java.util.ArrayList<String> names = new java.util.ArrayList<>();
                java.util.Iterator<String> it = o.keys();
                while (it.hasNext()) {
                    names.add(it.next());
                }
                if (names.isEmpty()) {
                    M.flash("NO SAVED PRESETS");
                    return;
                }
                com.aura.player.Y.list("Delete preset", names.toArray(new String[0]), new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        o.remove(names.get(i));
                        M.sp.edit().putString("fx_geq_presets", o.toString()).apply();
                        M.flash("PRESET DELETED");
                    }
                });
            }
        }));
        c.addView(com.aura.player.Y.divider());
        c.addView(com.aura.player.Y.rowNav("Export current (copy text)", "Layout|pre-amp|gains, paste it back with Import", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) M.getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Aura GEQ", geqText()));
                    M.flash("COPIED");
                } catch (Throwable t) {
                    M.flash("COPY FAILED");
                }
            }
        }));
        c.addView(com.aura.player.Y.divider());
        c.addView(com.aura.player.Y.rowNav("Import (paste text)", "", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                com.aura.player.Y.input("Paste exported preset", "", new com.aura.player.Y.StrCb() {
                    @Override
                    public void on(String str) {
                        if (str != null && applyGeqText(str.trim())) {
                            geqOn = true;
                            changed();
                            rebuild.run();
                        } else {
                            M.flash("NOT A VALID PRESET");
                        }
                    }
                });
            }
        }));
        pp.addView(c);
        return pp;
    }

    // ---- Compressor
    static View compScreen() {
        return Scr.sub("COMPRESSOR",
                com.aura.player.Y.rowSwitch("Compressor", cOn, new com.aura.player.Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        cOn = z;
                        changed();
                    }
                }, "Stereo-linked feed-forward compressor with soft knee, after Dynamic EQ and before the limiter."),
                com.aura.player.Y.rowSlider("Threshold", new String[]{"% dB", "-60"}, 60, Math.round(cThr) + 60, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        cThr = i - 60;
                        changed();
                    }
                }),
                com.aura.player.Y.rowSlider("Ratio", new String[]{"%:1", "1"}, 19, Math.round(cRatio) - 1, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        cRatio = i + 1;
                        changed();
                    }
                }),
                com.aura.player.Y.rowSlider("Knee", new String[]{"% dB", "0"}, 24, Math.round(cKnee), new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        cKnee = i;
                        changed();
                    }
                }),
                com.aura.player.Y.rowSlider("Attack", new String[]{"% ms", "1"}, 199, Math.round(cAtt) - 1, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        cAtt = i + 1;
                        changed();
                    }
                }),
                com.aura.player.Y.rowSlider("Release", new String[]{"% ms", "10"}, 990, Math.round(cRel) - 10, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        cRel = i + 10;
                        changed();
                    }
                }),
                com.aura.player.Y.rowSlider("Make-up gain", new String[]{"% dB", "0"}, 18, Math.round(cMk), new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        cMk = i;
                        changed();
                    }
                }),
                com.aura.player.Y.rowSwitch("Automatic make-up", cAuto, new com.aura.player.Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        cAuto = z;
                        changed();
                    }
                }, "Adds the gain that the compressor takes away at full scale, on top of the manual make-up."),
                gr());
    }

    /** Live gain-reduction readout of the running stream. */
    static View gr() {
        final TextView t = com.aura.player.Y.t("GAIN REDUCTION  -", 12f, com.aura.player.Y.LF, true);
        t.setPadding(com.aura.player.Y.dp(14f), com.aura.player.Y.dp(10f), com.aura.player.Y.dp(14f), com.aura.player.Y.dp(10f));
        Runnable r = new Runnable() {
            @Override
            public void run() {
                Sink.Oboe s = live();
                float[] v = s == null ? null : s.fxStats();
                t.setText(v == null ? "GAIN REDUCTION  - (native stream not running)"
                        : String.format(Locale.US, "COMPRESSOR MAX REDUCTION  %.1f dB\nDYNAMIC EQ GAIN RANGE  %.1f .. %+.1f dB", v[0], v[1], v[2]));
            }
        };
        Pl.bind(t, null, r, null);
        return t;
    }

    // ---- Dynamic EQ
    static View dynEqScreen() {
        final Main M = Main.I;
        final LinearLayout col = com.aura.player.Y.col();
        col.addView(com.aura.player.Y.bar("DYNAMIC EQ", "ic_back", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.pop();
            }
        }, new View[0]));
        final LinearLayout body = com.aura.player.Y.col();
        body.setPadding(com.aura.player.Y.dp(8f), com.aura.player.Y.dp(8f), com.aura.player.Y.dp(8f), com.aura.player.Y.dp(10f));
        final Runnable[] build = new Runnable[1];
        build[0] = new Runnable() {
            @Override
            public void run() {
                body.removeAllViews();
                final float[] b = dyn[dSel];
                Ui.Panel p = com.aura.player.Y.panel(1, false);
                LinearLayout c = com.aura.player.Y.col();
                c.addView(com.aura.player.Y.rowSwitch("Dynamic EQ", dOn, new com.aura.player.Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        dOn = z;
                        changed();
                    }
                }, "Each band listens to its own frequency range (band-pass detector) and moves a peaking filter with the level."));
                c.addView(com.aura.player.Y.divider());
                c.addView(com.aura.player.Y.rowNav("Band", "Band " + (dSel + 1) + " of 4 (tap to change)", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        com.aura.player.Y.list("Dynamic EQ band", new String[]{"Band 1", "Band 2", "Band 3", "Band 4"}, new com.aura.player.Y.IntCb() {
                            @Override
                            public void on(int i) {
                                dSel = i;
                                build[0].run();
                            }
                        });
                    }
                }));
                c.addView(com.aura.player.Y.divider());
                c.addView(com.aura.player.Y.rowSwitch("Band " + (dSel + 1) + " enabled", b[0] != 0f, new com.aura.player.Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        b[0] = z ? 1f : 0f;
                        changed();
                    }
                }, null));
                c.addView(com.aura.player.Y.rowSlider("Frequency", new String[]{"% Hz", "40"}, 15960, Math.round(b[1]) - 40, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        b[1] = i + 40;
                        changed();
                    }
                }));
                c.addView(com.aura.player.Y.rowSlider("Q (x10)", new String[]{"% (Q x10)", "3"}, 97, Math.round(b[2] * 10f) - 3, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        b[2] = (i + 3) / 10f;
                        changed();
                    }
                }));
                c.addView(com.aura.player.Y.rowSlider("Threshold", new String[]{"% dB", "-80"}, 80, Math.round(b[3]) + 80, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        b[3] = i - 80;
                        changed();
                    }
                }));
                c.addView(com.aura.player.Y.rowSlider("Ratio", new String[]{"%:1", "1"}, 19, Math.round(b[4]) - 1, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        b[4] = i + 1;
                        changed();
                    }
                }));
                c.addView(com.aura.player.Y.rowSlider("Max change (range)", new String[]{"% dB", "-18"}, 36, Math.round(b[5]) + 18, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        b[5] = i - 18;
                        changed();
                    }
                }));
                c.addView(com.aura.player.Y.rowSlider("Attack", new String[]{"% ms", "1"}, 199, Math.round(b[6]) - 1, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        b[6] = i + 1;
                        changed();
                    }
                }));
                c.addView(com.aura.player.Y.rowSlider("Release", new String[]{"% ms", "10"}, 990, Math.round(b[7]) - 10, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        b[7] = i + 10;
                        changed();
                    }
                }));
                c.addView(com.aura.player.Y.rowNav("Mode", new String[]{"Cut while above threshold", "Boost while above threshold", "Boost while below threshold"}[(int) b[8]], new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        com.aura.player.Y.list("Dynamic EQ mode", new String[]{"Cut while above threshold", "Boost while above threshold", "Boost while below threshold"}, new com.aura.player.Y.IntCb() {
                            @Override
                            public void on(int i) {
                                b[8] = i;
                                changed();
                                build[0].run();
                            }
                        });
                    }
                }));
                c.addView(gr());
                p.addView(c);
                body.addView(p);
            }
        };
        build[0].run();
        col.addView(com.aura.player.Y.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        return col;
    }

    // ---- Limiter + saturation
    static View limScreen() {
        return Scr.sub("LIMITER & SATURATION",
                com.aura.player.Y.rowSwitch("True-peak limiter", limOn, new com.aura.player.Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        limOn = z;
                        changed();
                    }
                }, "4x oversampled true-peak limiter, the last stage before volume. Protects against clipping after EQ boosts."),
                com.aura.player.Y.rowSlider("Ceiling", new String[]{"% dB", "-12"}, 12, Math.round(limCeil) + 12, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        limCeil = i - 12;
                        changed();
                    }
                }),
                com.aura.player.Y.rowSlider("Release", new String[]{"% ms", "20"}, 480, Math.round(limRel) - 20, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        limRel = i + 20;
                        changed();
                    }
                }),
                com.aura.player.Y.rowSwitch("Saturation", sOn, new com.aura.player.Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        sOn = z;
                        changed();
                    }
                }, "Optional soft tanh saturation (odd harmonics). Not oversampled, so strong settings can alias; off by default."),
                com.aura.player.Y.rowSlider("Drive", new String[]{"% dB", "0"}, 24, Math.round(sDrive), new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        sDrive = i;
                        changed();
                    }
                }),
                com.aura.player.Y.rowSlider("Mix", new String[]{"% of 100", "0"}, 100, Math.round(sMix * 100f), new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        sMix = i / 100f;
                        changed();
                    }
                }),
                com.aura.player.Y.rowSwitch("Soft limiter (Parametric EQ)", Px.lim, new Px.Sw(1), "The older tanh peak rounding that belongs to the Parametric EQ."));
    }

    // ---- Convolution
    static View convScreen() {
        final Main M = Main.I;
        final TextView info = com.aura.player.Y.t(convInfo.length() > 0 ? convInfo : (convName.length() > 0 ? "File: " + convName : "No impulse response loaded."), 12f, com.aura.player.Y.LF, true);
        info.setPadding(com.aura.player.Y.dp(14f), com.aura.player.Y.dp(10f), com.aura.player.Y.dp(14f), com.aura.player.Y.dp(10f));
        return Scr.sub("FIR CONVOLUTION",
                com.aura.player.Y.rowSwitch("Convolution", convOn, new com.aura.player.Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        convOn = z;
                        changed();
                    }
                }, "Partitioned FFT convolution in the native engine. Stereo streams only. Adds the latency shown below."),
                com.aura.player.Y.rowNav("Load impulse response (WAV)", "Mono or stereo WAV, PCM 8-32 bit or float; resampled to the stream rate", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        pickIr();
                    }
                }),
                com.aura.player.Y.rowSlider("Gain", new String[]{"% dB", "-24"}, 36, Math.round(convGain) + 24, new com.aura.player.Y.IntCb() {
                    @Override
                    public void on(int i) {
                        convGain = i - 24;
                        irVer++;
                        changed();
                    }
                }),
                com.aura.player.Y.rowSwitch("Normalise impulse response", convNorm, new com.aura.player.Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        convNorm = z;
                        irVer++;
                        changed();
                    }
                }, "Scales the response so its loudest frequency has unity gain."),
                com.aura.player.Y.rowNav("Remove impulse response", "Deletes the stored copy", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        File f = irFile();
                        if (f != null) {
                            f.delete();
                        }
                        convName = "";
                        convInfo = "No impulse response loaded.";
                        convOn = false;
                        irVer++;
                        changed();
                        info.setText(convInfo);
                    }
                }),
                info,
                Scr.note("The impulse response is copied into this app's private storage and loaded outside the audio callback. Channel routing: a mono response is applied to both channels, "
                        + "a stereo response maps left to left and right to right. Convolution is bypassed in bit-perfect mode."));
    }
}
