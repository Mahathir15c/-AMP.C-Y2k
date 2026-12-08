package com.aura.player;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Locale;
import java.util.TreeMap;
import org.json.JSONObject;

/**
 * Visual Parametric EQ (7.0, 10.0: 32 filters, 7 types, per-filter enable, undo / redo). A graphical editor for the Px engine:
 * per-band type / frequency / gain / Q controls, a live frequency-response graph
 * with draggable band nodes, auto pre-amp and a preset list. It is built from the
 * same themed widgets as the rest of the app, so it follows all four themes and the
 * 2D (3D effects off) mode.
 */
public class Peq {
    static final int MAX = 32;
    /** Filter columns per row in the band editor. */
    static final int STRIP_COLS = 5;
    static final float FS = 48000.0f;
    static final float GMAX = 30.0f;
    static final String[] TYPE_NAME = {"Peaking", "Low shelf", "High shelf", "Low-pass", "High-pass", "Notch", "All-pass"};
    static final String[] TYPE_TOKEN = {"PK", "LSC", "HSC", "LPQ", "HPQ", "NO", "AP"};
    static final String[] BUILTIN_NAME = {"Flat", "Bass boost", "Treble boost", "Vocal clarity", "Loudness (V-shape)"};
    static final String[] BUILTIN_TEXT = {
            "",
            "Preamp: -4.0 dB\nFilter 1: ON LSC Fc 105 Hz Gain 5.0 dB Q 0.70\nFilter 2: ON PK Fc 250 Hz Gain 1.5 dB Q 0.90",
            "Preamp: -3.5 dB\nFilter 1: ON HSC Fc 8000 Hz Gain 4.0 dB Q 0.70\nFilter 2: ON PK Fc 4000 Hz Gain 1.5 dB Q 1.00",
            "Preamp: -3.0 dB\nFilter 1: ON PK Fc 250 Hz Gain -2.0 dB Q 1.00\nFilter 2: ON PK Fc 3000 Hz Gain 3.0 dB Q 1.20\nFilter 3: ON PK Fc 6000 Hz Gain 1.5 dB Q 1.50",
            "Preamp: -5.0 dB\nFilter 1: ON LSC Fc 90 Hz Gain 5.0 dB Q 0.70\nFilter 2: ON PK Fc 1000 Hz Gain -2.0 dB Q 0.80\nFilter 3: ON HSC Fc 9000 Hz Gain 4.0 dB Q 0.70"};
    static final float[] DEFAULT_F = {1000f, 100f, 4000f, 250f, 8000f, 500f, 2000f, 60f, 12000f, 16000f, 32f, 700f, 3000f, 5000f, 150f, 10000f};

    /** One filter. type: 0 peaking, 1 low shelf, 2 high shelf, 3 low-pass, 4 high-pass, 5 notch, 6 all-pass (3-6 have no gain). */
    static class Band {
        int type;
        float f;
        float g;
        float q;
        boolean en = true;

        Band(int type, float f, float g, float q) {
            this.type = type;
            this.f = f;
            this.g = g;
            this.q = q;
        }
    }

    static final ArrayList<Band> bands = new ArrayList<>();
    static float preDb;
    static boolean auto = true;
    static int selBand = -1;
    static String selPreset = null;

    // live views of the screen that is currently shown
    static Graph graph;
    static TextView preTv;
    static TextView cntTv;
    static TextView presetTv;
    static LinearLayout strip;
    static LinearLayout presetList;
    static final ArrayList<Col> cols = new ArrayList<>();
    static Runnable saveJob;
    // 10.0 undo / redo: snapshots of toText(); a burst of edits (a slider drag) is one step
    static final ArrayList<String> undo = new ArrayList<>();
    static final ArrayList<String> redo = new ArrayList<>();
    static String lastText;
    static long lastChange;
    static boolean replaying;
    static TextView undoBtn;
    static TextView redoBtn;

    // ------------------------------------------------------------------ model <-> engine

    /** Reads the filters currently loaded in the audio engine. */
    static void pull() {
        bands.clear();
        String text = Px.txt;
        if (text != null && !text.isEmpty()) {
            parseFull(text);       // keeps disabled (OFF) filters that the audio engine does not hold
        }
        if (bands.isEmpty() && Px.n > 0 && (text == null || text.isEmpty())) {
            int count = Math.min(Px.n, MAX);
            for (int i = 0; i < count; i++) {
                float q = Px.qq[i] <= 0.01f ? 0.70710677f : Px.qq[i];
                bands.add(new Band(Px.ty[i], Px.fr[i], Px.gn[i], q));
            }
            float p = Px.pre;
            preDb = Math.round(20.0d * Math.log10(Math.max(1.0E-4d, p)) * 10.0d) / 10.0f;
        }
        if (bands.isEmpty()) {
            preDb = 0.0f;
        }
        Main m = Main.I;
        auto = m == null || m.sp.getBoolean("px_auto", true);
        if (selBand >= bands.size()) {
            selBand = -1;
        }
    }

    /** Parses AutoEQ text into the model, including filters marked OFF. */
    static void parseFull(String text) {
        bands.clear();
        try {
            java.util.regex.Matcher pm = java.util.regex.Pattern.compile("Preamp:\\s*(-?[0-9.]+)", 2).matcher(text);
            preDb = pm.find() ? Float.parseFloat(pm.group(1)) : 0.0f;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(ON|OFF)\\s+(PK|LSC|HSC|LPQ|HPQ|LS|HS|LP|HP|NO|AP)\\s+Fc\\s+([0-9.]+)\\s*Hz(?:\\s+Gain\\s+(-?[0-9.]+)\\s*dB)?(?:\\s+Q\\s+([0-9.]+))?", 2).matcher(text);
            while (bands.size() < MAX && m.find()) {
                Band b = new Band(Px.typeOf(m.group(2)), Float.parseFloat(m.group(3)), m.group(4) != null ? Float.parseFloat(m.group(4)) : 0.0f,
                        m.group(5) != null ? Float.parseFloat(m.group(5)) : 0.70710677f);
                b.en = m.group(1).equalsIgnoreCase("ON");
                bands.add(b);
            }
        } catch (Throwable th) {
        }
    }

    /** Sends the model to the audio engine (and stores it shortly after the last change). */
    static void push(boolean resetState) {
        if (auto) {
            preDb = autoPre();
            if (preTv != null) {
                preTv.setText(fmtDb(preDb));
            }
        }
        int[] t = new int[MAX];
        float[] f = new float[MAX];
        float[] g = new float[MAX];
        float[] q = new float[MAX];
        int n = 0;
        for (int i = 0; i < bands.size(); i++) {
            Band b = bands.get(i);
            if (!b.en) {
                continue;          // a disabled filter is simply not handed to the audio engine
            }
            t[n] = b.type;
            f[n] = b.f;
            g[n] = b.type >= 3 ? 0.0f : b.g;
            q[n] = b.q;
            n++;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (!replaying) {
            if (now - lastChange > 600 && lastText != null) {
                undo.add(lastText);
                if (undo.size() > 60) {
                    undo.remove(0);
                }
                redo.clear();
            }
            lastChange = now;
        }
        Px.apply(t, f, g, q, n, preDb, resetState);
        lastText = toText();
        updateUndoButtons();
        if (cntTv != null) {
            cntTv.setText("FILTERS " + n + "/" + MAX);
        }
        final Main m = Main.I;
        if (m != null) {
            if (saveJob != null) {
                m.h.removeCallbacks(saveJob);
            }
            saveJob = new java.lang.Runnable() { @Override public void run() {
                String text = toText();
                Px.txt = text;
                Px.putS("px_prof", text);
            } };
            m.h.postDelayed(saveJob, 400L);
        }
    }

    /** AutoEQ style text for the current model (this is also the persisted format). */
    static String toText() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "Preamp: %.2f dB", Float.valueOf(preDb)));
        for (int i = 0; i < bands.size(); i++) {
            Band b = bands.get(i);
            sb.append(String.format(Locale.US, "\nFilter %d: %s %s Fc %.1f Hz Gain %.2f dB Q %.3f", Integer.valueOf(i + 1), b.en ? "ON" : "OFF",
                    TYPE_TOKEN[Math.max(0, Math.min(6, b.type))], Float.valueOf(b.f), Float.valueOf(b.type >= 3 ? 0.0f : b.g), Float.valueOf(b.q)));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ filter maths (RBJ cookbook)

    /** Normalised biquad coefficients {b0, b1, b2, a1, a2} for a band at sample rate FS. */
    static double[] coef(Band b) {
        double q = b.q <= 0.01f ? 0.70710678d : b.q;
        double a = Math.pow(10.0d, b.g / 40.0d);
        double w0 = 2.0d * Math.PI * b.f / FS;
        double cs = Math.cos(w0);
        double alpha = Math.sin(w0) / (2.0d * q);
        double b0;
        double b1;
        double b2;
        double a0;
        double a1;
        double a2;
        if (b.type == 0) {
            b0 = 1.0d + (alpha * a);
            b1 = -2.0d * cs;
            b2 = 1.0d - (alpha * a);
            a0 = 1.0d + (alpha / a);
            a1 = -2.0d * cs;
            a2 = 1.0d - (alpha / a);
        } else if (b.type >= 3 && b.type <= 6) {
            a0 = 1.0d + alpha;
            a1 = -2.0d * cs;
            a2 = 1.0d - alpha;
            if (b.type == 3) {
                b0 = (1.0d - cs) * 0.5d;
                b1 = 1.0d - cs;
                b2 = b0;
            } else if (b.type == 4) {
                b0 = (1.0d + cs) * 0.5d;
                b1 = -(1.0d + cs);
                b2 = b0;
            } else if (b.type == 5) {
                b0 = 1.0d;
                b1 = -2.0d * cs;
                b2 = 1.0d;
            } else {
                b0 = 1.0d - alpha;
                b1 = -2.0d * cs;
                b2 = 1.0d + alpha;
            }
        } else {
            double beta = 2.0d * Math.sqrt(a) * alpha;
            if (b.type == 1) {
                b0 = a * ((a + 1.0d) - ((a - 1.0d) * cs) + beta);
                b1 = 2.0d * a * ((a - 1.0d) - ((a + 1.0d) * cs));
                b2 = a * ((a + 1.0d) - ((a - 1.0d) * cs) - beta);
                a0 = (a + 1.0d) + ((a - 1.0d) * cs) + beta;
                a1 = -2.0d * ((a - 1.0d) + ((a + 1.0d) * cs));
                a2 = (a + 1.0d) + ((a - 1.0d) * cs) - beta;
            } else {
                b0 = a * ((a + 1.0d) + ((a - 1.0d) * cs) + beta);
                b1 = -2.0d * a * ((a - 1.0d) + ((a + 1.0d) * cs));
                b2 = a * ((a + 1.0d) + ((a - 1.0d) * cs) - beta);
                a0 = (a + 1.0d) - ((a - 1.0d) * cs) + beta;
                a1 = 2.0d * ((a - 1.0d) - ((a + 1.0d) * cs));
                a2 = (a + 1.0d) - ((a - 1.0d) * cs) - beta;
            }
        }
        return new double[]{b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0};
    }

    /** Magnitude (dB) of one set of coefficients at frequency hz. */
    static double magDb(double[] c, double hz) {
        double w = 2.0d * Math.PI * hz / FS;
        double c1 = Math.cos(w);
        double s1 = Math.sin(w);
        double c2 = Math.cos(2.0d * w);
        double s2 = Math.sin(2.0d * w);
        double nr = c[0] + (c[1] * c1) + (c[2] * c2);
        double ni = -((c[1] * s1) + (c[2] * s2));
        double dr = 1.0d + (c[3] * c1) + (c[4] * c2);
        double di = -((c[3] * s1) + (c[4] * s2));
        double num = (nr * nr) + (ni * ni);
        double den = (dr * dr) + (di * di);
        return 10.0d * Math.log10(Math.max(1.0E-12d, num) / Math.max(1.0E-12d, den));
    }

    /** Combined response of all bands (without pre-amp) at the given frequencies. */
    static double[] response(double[] hz) {
        double[] out = new double[hz.length];
        for (int k = 0; k < bands.size(); k++) {
            Band b = bands.get(k);
            if (b.f >= 0.45f * FS || !b.en) {
                continue;
            }
            double[] c = coef(b);
            for (int i = 0; i < hz.length; i++) {
                out[i] += magDb(c, hz[i]);
            }
        }
        return out;
    }

    /** Pre-amp that exactly cancels the highest boost of the combined response (never positive). */
    static float autoPre() {
        if (bands.isEmpty()) {
            return 0.0f;
        }
        int n = 600;
        double[] hz = new double[n];
        for (int i = 0; i < n; i++) {
            hz[i] = 20.0d * Math.pow(1000.0d, i / (double) (n - 1));
        }
        double[] r = response(hz);
        double peak = 0.0d;
        for (double v : r) {
            peak = Math.max(peak, v);
        }
        if (peak <= 0.0d) {
            return 0.0f;
        }
        return (float) Math.max(-GMAX, -Math.ceil(peak * 10.0d) / 10.0d);
    }

    // ------------------------------------------------------------------ small helpers

    static String fmtDb(float v) {
        return String.format(Locale.US, "%+.2f dB", Float.valueOf(v));
    }

    static String fmtHz(float f) {
        return f >= 1000.0f && f < 10000.0f ? String.format(Locale.US, "%.2fk", Float.valueOf(f / 1000.0f)) : String.valueOf(Math.round(f));
    }

    static String fmtGain(float g) {
        return String.format(Locale.US, "%+.1f", Float.valueOf(g));
    }

    static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    static float round1(float v) {
        return Math.round(v * 10.0f) / 10.0f;
    }

    static float parse(String s, float fallback) {
        try {
            String t = s.trim().toLowerCase(Locale.US).replace(',', '.').replace("hz", "").replace("db", "").trim();
            float mul = 1.0f;
            if (t.endsWith("k")) {
                mul = 1000.0f;
                t = t.substring(0, t.length() - 1);
            }
            return Float.parseFloat(t) * mul;
        } catch (Throwable th) {
            return fallback;
        }
    }

    static int dp(float f) {
        return Y.dp(f);
    }

    /** Tappable LCD-style value box. */
    static TextView field(String text, View.OnClickListener l) {
        TextView t = Y.t(text, 11.0f, Y.LF, true);
        Y.lcd(t, 5.0f);
        t.setGravity(17);
        t.setSingleLine(true);
        t.setPadding(dp(2.0f), dp(7.0f), dp(2.0f), dp(7.0f));
        t.setOnClickListener(l);
        return t;
    }

    static LinearLayout.LayoutParams wlp(int w, int h, float topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.topMargin = dp(topDp);
        return lp;
    }

    static View toggleRow(String label, String sub, boolean on, Y.BoolCb cb) {
        Main m = Main.I;
        LinearLayout row = Y.row();
        row.setGravity(16);
        LinearLayout txt = Y.col();
        txt.addView(Y.t(label, 12.0f, Y.INK, true));
        if (sub != null) {
            TextView s = Y.t(sub, 10.0f, Y.INK2, false);
            txt.addView(s, Y.lp(-2, -2, 2.0f));
        }
        row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1.0f));
        row.addView(new Ui.Tog(m, on, cb));
        return row;
    }

    // ------------------------------------------------------------------ band column

    /** Small icon that draws the shape of a filter type. */
    static class TypeIcon extends View {
        int type;
        final Paint p = new Paint(1);
        final Path path = new Path();

        TypeIcon(Context c, int type) {
            super(c);
            this.type = type;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float d = Main.I.d;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.0f * d);
            p.setColor(Th.m(-3539094) & 0x55FFFFFF | 0x33000000);
            canvas.drawLine(6.0f * d, h * 0.5f, w - (6.0f * d), h * 0.5f, p);
            p.setStrokeWidth(2.0f * d);
            p.setColor(Th.m(com.aura.player.Y.G1));
            p.setStrokeCap(Paint.Cap.ROUND);
            path.reset();
            float x0 = 7.0f * d;
            float x1 = w - (7.0f * d);
            float lo = h * 0.68f;
            float hi = h * 0.28f;
            float mid = h * 0.5f;
            if (type == 0) {
                path.moveTo(x0, mid);
                path.cubicTo(x0 + ((x1 - x0) * 0.25f), mid, x0 + ((x1 - x0) * 0.3f), hi, (x0 + x1) / 2.0f, hi);
                path.cubicTo(x1 - ((x1 - x0) * 0.3f), hi, x1 - ((x1 - x0) * 0.25f), mid, x1, mid);
            } else if (type == 1) {
                path.moveTo(x0, hi);
                path.lineTo(x0 + ((x1 - x0) * 0.25f), hi);
                path.cubicTo(x0 + ((x1 - x0) * 0.5f), hi, x0 + ((x1 - x0) * 0.5f), mid, x1, mid);
            } else if (type == 3) {          // low-pass: flat, then falling
                path.moveTo(x0, hi);
                path.lineTo(x0 + ((x1 - x0) * 0.45f), hi);
                path.cubicTo(x0 + ((x1 - x0) * 0.7f), hi, x0 + ((x1 - x0) * 0.8f), lo, x1, lo);
            } else if (type == 4) {          // high-pass: rising, then flat
                path.moveTo(x0, lo);
                path.cubicTo(x0 + ((x1 - x0) * 0.2f), lo, x0 + ((x1 - x0) * 0.3f), hi, x0 + ((x1 - x0) * 0.55f), hi);
                path.lineTo(x1, hi);
            } else if (type == 5) {          // notch: narrow dip
                path.moveTo(x0, hi);
                path.lineTo(x0 + ((x1 - x0) * 0.38f), hi);
                path.lineTo((x0 + x1) / 2.0f, lo);
                path.lineTo(x0 + ((x1 - x0) * 0.62f), hi);
                path.lineTo(x1, hi);
            } else if (type == 6) {          // all-pass: flat line with a phase mark
                path.moveTo(x0, mid);
                path.lineTo(x1, mid);
                path.addCircle((x0 + x1) / 2.0f, mid, 4.0f * d, Path.Direction.CW);
            } else {
                path.moveTo(x0, mid);
                path.cubicTo(x0 + ((x1 - x0) * 0.5f), mid, x0 + ((x1 - x0) * 0.5f), hi, x1 - ((x1 - x0) * 0.25f), hi);
                path.lineTo(x1, hi);
            }
            canvas.drawPath(path, p);
            if (lo > 0.0f) {
                p.setStrokeCap(Paint.Cap.BUTT);
            }
        }
    }

    /** One band column of the editor strip. */
    static class Col {
        LinearLayout root;
        TextView num;
        TypeIcon icon;
        TextView freq;
        TextView gain;
        TextView q;
        Ui.VSlider sl;
        TextView en;
        Band band;

        void refresh() {
            freq.setText(fmtHz(band.f));
            gain.setText(fmtGain(band.g));
            q.setText(String.format(Locale.US, "%.2f", Float.valueOf(band.q)));
            sl.set(band.g);
            boolean hasGain = band.type <= 2;
            sl.setAlpha(hasGain ? 1.0f : 0.3f);
            gain.setAlpha(hasGain ? 1.0f : 0.3f);
            root.setAlpha(band.en ? 1.0f : 0.45f);
            if (en != null) {
                en.setText(band.en ? "ON" : "OFF");
            }
            icon.type = band.type;
            icon.invalidate();
            int idx = bands.indexOf(band);
            num.setText(String.valueOf(idx + 1));
            num.setTextColor(Th.m(idx == selBand ? Y.G1 : Y.LF));
        }
    }

    static Col buildCol(final Band band) {
        final Main m = Main.I;
        final Col c = new Col();
        c.band = band;
        c.root = Y.col();
        c.root.setGravity(1);
        c.root.setPadding(dp(3.0f), 0, dp(3.0f), 0);

        c.num = Y.t("", 11.0f, Y.LF, true);
        c.num.setGravity(17);
        c.num.setPadding(dp(4.0f), dp(2.0f), dp(4.0f), dp(4.0f));
        c.num.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            selBand = bands.indexOf(band);
            refreshAll();
        } });
        c.root.addView(c.num, new LinearLayout.LayoutParams(-2, -2));

        c.icon = new TypeIcon(m, band.type);
        Y.lcd(c.icon, 5.0f);
        c.icon.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) { Y.list("Filter type", TYPE_NAME, new Y.IntCb() {
            @Override
            public void on(int i) {
                band.type = i;
                if (i >= 3) {
                    band.g = 0.0f;
                }
                c.refresh();
                graph.invalidate();
                push(false);
            }
        }); } });
        c.root.addView(c.icon, wlp(dp(64.0f), dp(32.0f), 2.0f));

        c.freq = field("", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) { Y.input("Frequency (Hz)", String.valueOf(Math.round(band.f)), new Y.StrCb() {
            @Override
            public void on(String str) {
                band.f = clamp(parse(str, band.f), 10.0f, 20000.0f);
                c.refresh();
                graph.invalidate();
                push(false);
            }
        }); } });
        c.root.addView(c.freq, wlp(dp(64.0f), -2, 5.0f));

        c.sl = new Ui.VSlider(m);
        c.sl.min = -GMAX;
        c.sl.max = GMAX;
        c.sl.step = 0.1f;
        c.sl.thumbOnly = true;
        c.sl.cb = new Ui.VSlider.Cb() {
            @Override
            public void v(float f, boolean z) {
                if (z) {
                    band.g = round1(f);
                    c.gain.setText(fmtGain(band.g));
                    selBand = bands.indexOf(band);
                    graph.invalidate();
                    push(false);
                }
            }
        };
        c.root.addView(c.sl, wlp(dp(64.0f), dp(190.0f), 5.0f));

        c.gain = field("", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) { Y.input("Gain (dB)", String.format(Locale.US, "%.1f", Float.valueOf(band.g)), new Y.StrCb() {
            @Override
            public void on(String str) {
                band.g = round1(clamp(parse(str, band.g), -GMAX, GMAX));
                c.refresh();
                graph.invalidate();
                push(false);
            }
        }); } });
        c.root.addView(c.gain, wlp(dp(64.0f), -2, 5.0f));

        c.q = field("", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) { Y.input("Quality (Q)", String.format(Locale.US, "%.2f", Float.valueOf(band.q)), new Y.StrCb() {
            @Override
            public void on(String str) {
                band.q = clamp(parse(str, band.q), 0.1f, 20.0f);
                c.refresh();
                graph.invalidate();
                push(false);
            }
        }); } });
        c.root.addView(c.q, wlp(dp(64.0f), -2, 4.0f));

        c.en = Y.btn("ON", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            band.en = !band.en;
            c.refresh();
            graph.invalidate();
            push(true);
        } });
        c.en.setTextSize(10.0f);
        c.en.setPadding(dp(2.0f), dp(6.0f), dp(2.0f), dp(6.0f));
        c.root.addView(c.en, wlp(dp(64.0f), -2, 6.0f));
        TextView rst = Y.btn("RESET", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            band.g = 0.0f;
            band.q = band.type == 0 || band.type == 5 ? 1.0f : 0.71f;
            band.en = true;
            c.refresh();
            graph.invalidate();
            push(true);
        } });
        rst.setTextSize(10.0f);
        rst.setPadding(dp(2.0f), dp(6.0f), dp(2.0f), dp(6.0f));
        c.root.addView(rst, wlp(dp(64.0f), -2, 4.0f));
        TextView del = Y.btn("DEL", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            bands.remove(band);
            if (selBand >= bands.size()) {
                selBand = bands.size() - 1;
            }
            rebuildStrip();
            graph.invalidate();
            push(true);
        } });
        del.setTextSize(10.0f);
        del.setPadding(dp(2.0f), dp(6.0f), dp(2.0f), dp(6.0f));
        c.root.addView(del, wlp(dp(64.0f), -2, 6.0f));
        c.refresh();
        return c;
    }

    static void rebuildStrip() {
        if (strip == null) {
            return;
        }
        strip.removeAllViews();
        cols.clear();
        // 7.3: filters wrap into rows of STRIP_COLS instead of one sideways-scrolling row,
        // so every filter (up to MAX) is visible in the box without swiping.
        LinearLayout rowL = null;
        for (int i = 0; i < bands.size(); i++) {
            if (i % STRIP_COLS == 0) {
                rowL = Y.row();
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.topMargin = i == 0 ? 0 : dp(10.0f);
                strip.addView(rowL, rlp);
            }
            Col c = buildCol(bands.get(i));
            cols.add(c);
            rowL.addView(c.root, new LinearLayout.LayoutParams(0, -2, 1.0f));
        }
        if (rowL != null) {
            // pad the last row so its columns keep the same width as the full rows
            for (int k = bands.size() % STRIP_COLS; k != 0 && k < STRIP_COLS; k++) {
                rowL.addView(new View(Main.I), new LinearLayout.LayoutParams(0, 1, 1.0f));
            }
        }
        if (bands.isEmpty()) {
            TextView t = Y.t("No filters yet.\nTap \"+ Add filter\" to start.", 11.0f, Y.INK2, true);
            t.setPadding(dp(10.0f), dp(40.0f), dp(10.0f), dp(40.0f));
            strip.addView(t);
        }
        if (cntTv != null) {
            cntTv.setText("FILTERS " + bands.size() + "/" + MAX);
        }
    }

    static void refreshAll() {
        for (int i = 0; i < cols.size(); i++) {
            cols.get(i).refresh();
        }
        if (graph != null) {
            graph.invalidate();
        }
    }

    // ------------------------------------------------------------------ response graph

    /** Frequency-response plot (20 Hz - 20 kHz, log axis) with draggable filter nodes. */
    static class Graph extends View {
        final Paint p = new Paint(1);
        final Path path = new Path();
        final RectF area = new RectF();
        float range = 12.0f;
        int drag = -1;
        boolean frozen;

        Graph(Context c) {
            super(c);
            com.aura.player.Y.lcd(this, 8.0f);
        }

        float xOf(double hz) {
            return area.left + (float) ((Math.log10(hz / 20.0d) / 3.0d) * area.width());
        }

        float yOf(double db) {
            return area.top + (float) ((1.0d - ((db + range) / (2.0d * range))) * area.height());
        }

        double hzOf(float x) {
            return 20.0d * Math.pow(10.0d, 3.0d * ((x - area.left) / area.width()));
        }

        float dbOf(float y) {
            return (float) ((1.0d - ((y - area.top) / area.height())) * 2.0d * range - range);
        }

        void autoRange(double[] r) {
            if (frozen) {
                return;
            }
            double m = 0.0d;
            for (double v : r) {
                m = Math.max(m, Math.abs(v));
            }
            for (Band b : bands) {
                m = Math.max(m, Math.abs(b.g));
            }
            float want = 12.0f;
            while (want < m + 2.0d && want < GMAX) {
                want += 6.0f;
            }
            range = want;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float d = Main.I.d;
            float w = getWidth();
            float h = getHeight();
            area.set(38.0f * d, 14.0f * d, w - (14.0f * d), h - (24.0f * d));
            int n = 240;
            double[] hz = new double[n];
            for (int i = 0; i < n; i++) {
                hz[i] = 20.0d * Math.pow(1000.0d, i / (double) (n - 1));
            }
            double[] r = response(hz);
            autoRange(r);

            int ink = Th.m(com.aura.player.Y.LF);
            p.setTextSize(9.0f * d);
            p.setTypeface(Typeface.create(Typeface.MONOSPACE, 0));
            // grid
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.0f * d);
            double[] marks = {20, 30, 40, 50, 60, 70, 80, 90, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000, 2000, 3000, 4000, 5000, 6000, 7000, 8000, 9000, 10000, 20000};
            for (double f : marks) {
                boolean major = f == 20 || f == 100 || f == 1000 || f == 10000 || f == 20000;
                p.setColor((ink & 0x00FFFFFF) | (major ? 0x40000000 : 0x18000000));
                canvas.drawLine(xOf(f), area.top, xOf(f), area.bottom, p);
            }
            float step = range / 2.0f;
            p.setTextAlign(Paint.Align.RIGHT);
            for (int k = -2; k <= 2; k++) {
                float db = k * step;
                float y = yOf(db);
                p.setStyle(Paint.Style.STROKE);
                p.setColor((ink & 0x00FFFFFF) | (k == 0 ? 0x00000000 : 0x30000000));
                if (k != 0) {
                    canvas.drawLine(area.left, y, area.right, y, p);
                }
                p.setStyle(Paint.Style.FILL);
                p.setColor((ink & 0x00FFFFFF) | 0xB0000000);
                canvas.drawText(String.format(Locale.US, "%+.0f", Float.valueOf(db)), area.left - (5.0f * d), y + (3.0f * d), p);
            }
            p.setTextAlign(Paint.Align.CENTER);
            String[] lab = {"20", "100", "1k", "10k", "20k"};
            double[] labF = {20, 100, 1000, 10000, 20000};
            for (int i = 0; i < lab.length; i++) {
                float x = xOf(labF[i]);
                x = Math.max(area.left + (6.0f * d), Math.min(area.right - (8.0f * d), x));
                canvas.drawText(lab[i], x, h - (8.0f * d), p);
            }
            // 0 dB reference
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.2f * d);
            p.setColor(Th.m(com.aura.player.Y.WARN));
            canvas.drawLine(area.left, yOf(0.0d), area.right, yOf(0.0d), p);
            // response curve
            path.reset();
            for (int i = 0; i < n; i++) {
                float x = xOf(hz[i]);
                float y = Math.max(area.top, Math.min(area.bottom, yOf(r[i])));
                if (i == 0) {
                    path.moveTo(x, y);
                } else {
                    path.lineTo(x, y);
                }
            }
            p.setStrokeWidth(2.2f * d);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(ink);
            canvas.drawPath(path, p);
            // nodes
            for (int i = 0; i < bands.size(); i++) {
                Band b = bands.get(i);
                float x = xOf(Math.max(20.0f, Math.min(20000.0f, b.f)));
                float y = Math.max(area.top, Math.min(area.bottom, yOf(b.type >= 3 ? 0.0 : b.g)));
                boolean sel = i == selBand;
                float rad = (sel ? 9.0f : 7.0f) * d;
                p.setStyle(Paint.Style.FILL);
                p.setColor(Th.m(sel ? com.aura.player.Y.G1 : com.aura.player.Y.S2));
                p.setAlpha(b.en ? 255 : 90);
                // node shape follows the filter type: circle (bell), rounded square (shelves), diamond (pass / notch / all-pass)
                if (b.type == 1 || b.type == 2) {
                    canvas.drawRoundRect(x - rad, y - rad, x + rad, y + rad, 3.0f * d, 3.0f * d, p);
                } else if (b.type >= 3) {
                    path.reset();
                    path.moveTo(x, y - rad * 1.2f);
                    path.lineTo(x + rad * 1.2f, y);
                    path.lineTo(x, y + rad * 1.2f);
                    path.lineTo(x - rad * 1.2f, y);
                    path.close();
                    canvas.drawPath(path, p);
                } else {
                    canvas.drawCircle(x, y, rad, p);
                }
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.5f * d);
                p.setColor(Th.m(com.aura.player.Y.S4));
                if (b.type == 1 || b.type == 2) {
                    canvas.drawRoundRect(x - rad, y - rad, x + rad, y + rad, 3.0f * d, 3.0f * d, p);
                } else if (b.type < 3) {
                    canvas.drawCircle(x, y, rad, p);
                }
                p.setAlpha(255);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Th.m(com.aura.player.Y.INK));
                p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(8.0f * d);
                canvas.drawText(String.valueOf(i + 1), x, y + (3.0f * d), p);
                p.setTextSize(9.0f * d);
            }
            if (selBand >= 0 && selBand < bands.size()) {
                Band b = bands.get(selBand);
                p.setTextAlign(Paint.Align.LEFT);
                p.setColor(ink);
                canvas.drawText(String.format(Locale.US, "#%d  %s  %s Hz  %s dB  Q %.2f", Integer.valueOf(selBand + 1), TYPE_TOKEN[Math.max(0, Math.min(6, b.type))],
                        fmtHz(b.f), fmtGain(b.type >= 3 ? 0.0f : b.g), Float.valueOf(b.q)), area.left + (4.0f * d), area.top + (11.0f * d), p);
            }
        }

        int hit(float x, float y) {
            float d = Main.I.d;
            float best = 34.0f * d;
            int found = -1;
            for (int i = 0; i < bands.size(); i++) {
                Band b = bands.get(i);
                float bx = xOf(Math.max(20.0f, Math.min(20000.0f, b.f)));
                float by = Math.max(area.top, Math.min(area.bottom, yOf(b.type >= 3 ? 0.0 : b.g)));
                float dist = (float) Math.hypot(x - bx, y - by);
                if (dist < best) {
                    best = dist;
                    found = i;
                }
            }
            return found;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                int i = hit(e.getX(), e.getY());
                if (i < 0) {
                    return false;
                }
                drag = i;
                selBand = i;
                frozen = true;
                getParent().requestDisallowInterceptTouchEvent(true);
                refreshAll();
                return true;
            }
            if (drag < 0) {
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                Band b = bands.get(drag);
                b.f = clamp((float) Math.round(hzOf(clamp(e.getX(), area.left, area.right))), 20.0f, 20000.0f);
                if (b.type <= 2) {
                    b.g = round1(clamp(dbOf(e.getY()), -GMAX, GMAX));
                }
                if (b.f > 1000.0f) {
                    b.f = Math.round(b.f / 5.0f) * 5.0f;
                }
                cols.get(drag).refresh();
                invalidate();
                push(false);
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                drag = -1;
                frozen = false;
                invalidate();
                push(false);
                return true;
            }
            return true;
        }
    }

    // ------------------------------------------------------------------ undo / redo (10.0)

    static void updateUndoButtons() {
        if (undoBtn != null) {
            undoBtn.setAlpha(undo.isEmpty() ? 0.4f : 1.0f);
        }
        if (redoBtn != null) {
            redoBtn.setAlpha(redo.isEmpty() ? 0.4f : 1.0f);
        }
    }

    static void restore(String text) {
        replaying = true;
        try {
            parseFull(text);
            selBand = -1;
            rebuildStrip();
            if (graph != null) {
                graph.invalidate();
            }
            push(true);
            if (preTv != null) {
                preTv.setText(fmtDb(preDb));
            }
        } finally {
            replaying = false;
        }
        lastChange = 0;
        lastText = toText();
        updateUndoButtons();
    }

    static void doUndo() {
        if (undo.isEmpty()) {
            return;
        }
        redo.add(toText());
        restore(undo.remove(undo.size() - 1));
    }

    static void doRedo() {
        if (redo.isEmpty()) {
            return;
        }
        undo.add(toText());
        restore(redo.remove(redo.size() - 1));
    }

    // ------------------------------------------------------------------ presets

    static JSONObject userPresets() {
        Main m = Main.I;
        try {
            return new JSONObject(m.sp.getString("px_presets", "{}"));
        } catch (Throwable th) {
            return new JSONObject();
        }
    }

    static void storePresets(JSONObject o) {
        Main.I.sp.edit().putString("px_presets", o.toString()).apply();
    }

    static TreeMap<String, String> userMap() {
        TreeMap<String, String> map = new TreeMap<>();
        JSONObject o = userPresets();
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            map.put(k, o.optString(k));
        }
        return map;
    }

    static boolean isBuiltin(String name) {
        for (String s : BUILTIN_NAME) {
            if (s.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    static void rebuildPresets() {
        if (presetList == null) {
            return;
        }
        presetList.removeAllViews();
        final ArrayList<String> names = new ArrayList<>();
        for (String s : BUILTIN_NAME) {
            names.add(s);
        }
        names.addAll(userMap().keySet());
        for (final String name : names) {
            boolean sel = name.equals(selPreset);
            // 7.3: every row uses the panel's own ink colour (same as the "PRESET MENU" title),
            // so saved/custom names stay readable in all four themes, in bold, on a faint plate.
            TextView t = Y.t((isBuiltin(name) ? "" : "★ ") + name, 13.0f, Y.INK, true);
            t.setTypeface(android.graphics.Typeface.create(t.getTypeface(), android.graphics.Typeface.BOLD));
            t.setPadding(dp(10.0f), dp(9.0f), dp(10.0f), dp(9.0f));
            if (sel) {
                Y.green(t, 5.0f);
                // pick whichever of ink / white contrasts with this theme's selected plate
                int mid = Th.ms(Y.G2);
                int lum = (((mid >> 16) & 255) * 3 + ((mid >> 8) & 255) * 6 + (mid & 255)) / 10;
                t.setTextColor(lum < 120 ? 0xFFFFFFFF : Th.m(Y.INK));
            } else {
                int ink = Th.m(Y.INK) & 0x00FFFFFF;
                android.graphics.drawable.GradientDrawable plate = new android.graphics.drawable.GradientDrawable();
                plate.setColor(0x1F000000 | ink);
                plate.setCornerRadius(dp(Th.r(5.0f)));
                plate.setStroke(dp(1.0f), 0x55000000 | ink);
                t.setBackground(plate);
            }
            t.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
                selPreset = name;
                rebuildPresets();
            } });
            presetList.addView(t, wlp(-1, -2, 3.0f));
        }
        if (presetTv != null) {
            presetTv.setText("PRESET: " + (selPreset == null ? "Custom" : selPreset));
        }
    }

    static String presetText(String name) {
        for (int i = 0; i < BUILTIN_NAME.length; i++) {
            if (BUILTIN_NAME[i].equals(name)) {
                return BUILTIN_TEXT[i];
            }
        }
        return userMap().get(name);
    }

    static void loadPreset(String name) {
        String text = presetText(name);
        if (text == null) {
            Main.I.flash("PICK A PRESET FIRST");
            return;
        }
        if (text.isEmpty()) {
            bands.clear();
            preDb = 0.0f;
            selBand = -1;
        } else {
            Px.parse(text);
            Px.txt = text;
            Px.putS("px_prof", text);
            pull();
            if (auto) {
                preDb = autoPre();
            }
        }
        if (!Px.on) {
            Px.on = true;
            Px.putB("px_on", true);
        }
        push(true);
        rebuildAll();
        Main.I.flash("LOADED: " + name);
    }

    static void rebuildAll() {
        rebuildStrip();
        rebuildPresets();
        if (preTv != null) {
            preTv.setText(fmtDb(preDb));
        }
        if (graph != null) {
            graph.invalidate();
        }
    }

    // ------------------------------------------------------------------ screen

    /** Builds the Parametric EQ screen. */
    static View screen() {
        final Main M = Main.I;
        pull();
        selPreset = M.sp.getString("px_pname", null);
        undo.clear();
        redo.clear();
        lastText = toText();
        lastChange = 0;
        LinearLayout root = Y.col();
        root.addView(Y.bar("PARAMETRIC EQ", "ic_back", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.pop();
        } }, new View[0]));
        LinearLayout body = Y.col();
        body.setPadding(dp(10.0f), dp(8.0f), dp(10.0f), dp(12.0f));

        // ---- response graph panel
        Ui.Panel gp = Y.panel(3, true);
        LinearLayout c3 = Y.col();
        c3.setPadding(dp(8.0f), dp(12.0f), dp(8.0f), dp(10.0f));
        c3.addView(Y.t("FREQUENCY RESPONSE", 12.0f, Y.LF, true));
        graph = new Graph(M);
        c3.addView(graph, wlp(-1, dp(230.0f), 8.0f));
        c3.addView(Y.t("Drag the numbered dots: sideways = frequency, up/down = gain", 10.0f, -8410806, true), Y.lp(-1, -2, 6.0f));
        gp.addView(c3);
        body.addView(gp, Y.lp(-1, -2, 8.0f));

        // ---- controls panel
        Ui.Panel ctl = Y.panel(0, true);
        LinearLayout c1 = Y.col();
        c1.setPadding(dp(12.0f), dp(12.0f), dp(12.0f), dp(12.0f));
        c1.addView(Y.t("PARAMETRIC EQ", 14.0f, Y.INK, true));
        TextView hint = Y.t("Up to 32 filters (peaking, shelves, low / high-pass, notch, all-pass), applied after the graphic EQ. Bypassed in bit-perfect mode.", 10.0f, Y.INK2, false);
        c1.addView(hint, Y.lp(-2, -2, 2.0f));
        c1.addView(toggleRow("ENABLE", null, Px.on, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                new Px.Sw(0).on(z);
            }
        }), Y.lp(-1, -2, 10.0f));
        c1.addView(toggleRow("SOFT LIMITER", "Rounds peaks above 0.9 FS so boosts do not clip", Px.lim, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                new Px.Sw(1).on(z);
            }
        }), Y.lp(-1, -2, 10.0f));
        final TextView[] dim = new TextView[2];
        c1.addView(toggleRow("AUTO PRE-AMP", "Lowers the pre-amp so the boosts cannot clip", auto, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                auto = z;
                M.sp.edit().putBoolean("px_auto", z).apply();
                if (z) {
                    push(false);
                }
                for (TextView t : dim) {
                    if (t != null) {
                        t.setAlpha(z ? 0.4f : 1.0f);
                    }
                }
            }
        }), Y.lp(-1, -2, 10.0f));
        LinearLayout pre = Y.row();
        pre.setGravity(16);
        pre.addView(Y.t("PRE-AMP GAIN", 12.0f, Y.INK, true), new LinearLayout.LayoutParams(0, -2, 1.0f));
        dim[0] = Y.btn("−", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            if (!auto) {
                preDb = round1(clamp(preDb - 0.5f, -GMAX, GMAX));
                preTv.setText(fmtDb(preDb));
                push(false);
            }
        } });
        pre.addView(dim[0]);
        preTv = field(fmtDb(preDb), new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            if (!auto) {
                Y.input("Pre-amp (dB)", String.format(Locale.US, "%.1f", Float.valueOf(preDb)), new Y.StrCb() {
                    @Override
                    public void on(String str) {
                        preDb = round1(clamp(parse(str, preDb), -GMAX, GMAX));
                        preTv.setText(fmtDb(preDb));
                        push(false);
                    }
                });
            }
        } });
        preTv.setMinWidth(dp(88.0f));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
        plp.leftMargin = dp(6.0f);
        plp.rightMargin = dp(6.0f);
        pre.addView(preTv, plp);
        dim[1] = Y.btn("+", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            if (!auto) {
                preDb = round1(clamp(preDb + 0.5f, -GMAX, GMAX));
                preTv.setText(fmtDb(preDb));
                push(false);
            }
        } });
        pre.addView(dim[1]);
        c1.addView(pre, Y.lp(-1, -2, 10.0f));
        for (TextView t : dim) {
            t.setAlpha(auto ? 0.4f : 1.0f);
        }
        ctl.addView(c1);
        body.addView(ctl);

        // ---- band editor panel
        Ui.Panel bp = Y.panel(3, true);
        LinearLayout c2 = Y.col();
        c2.setPadding(dp(8.0f), dp(12.0f), dp(8.0f), dp(10.0f));
        LinearLayout head = Y.row();
        head.setGravity(16);
        cntTv = Y.t("FILTERS " + bands.size() + "/" + MAX, 12.0f, Y.LF, true);
        head.addView(cntTv, new LinearLayout.LayoutParams(0, -2, 1.0f));
        head.addView(Y.gbtn("+ Add filter", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            if (bands.size() >= MAX) {
                M.flash("MAXIMUM " + MAX + " FILTERS");
                return;
            }
            float f = 1000.0f;
            for (float cand : DEFAULT_F) {
                boolean free = true;
                for (Band b : bands) {
                    if (Math.abs(Math.log(b.f / cand)) < 0.25d) {
                        free = false;
                    }
                }
                if (free) {
                    f = cand;
                    break;
                }
            }
            Band nb = new Band(f <= 100.0f ? 1 : f >= 10000.0f ? 2 : 0, f, 0.0f, f <= 100.0f || f >= 10000.0f ? 0.71f : 1.0f);
            if (nb.type == 0) {
                nb.q = 1.0f;
            }
            bands.add(nb);
            selBand = bands.size() - 1;
            rebuildStrip();
            graph.invalidate();
            push(true);
        } }));
        undoBtn = Y.btn("UNDO", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            doUndo();
        } });
        redoBtn = Y.btn("REDO", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            doRedo();
        } });
        LinearLayout ur = Y.row();
        ur.addView(undoBtn, new LinearLayout.LayoutParams(0, -2, 1.0f));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(0, -2, 1.0f);
        rl.leftMargin = dp(6.0f);
        ur.addView(redoBtn, rl);
        LinearLayout.LayoutParams rl2 = new LinearLayout.LayoutParams(0, -2, 1.0f);
        rl2.leftMargin = dp(6.0f);
        ur.addView(Y.btn("RESET ALL", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            Y.list("Remove all filters?", new String[]{"Cancel", "Remove all (can be undone)"}, new Y.IntCb() {
                @Override
                public void on(int i) {
                    if (i == 1) {
                        bands.clear();
                        selBand = -1;
                        rebuildStrip();
                        graph.invalidate();
                        push(true);
                    }
                }
            });
        } }), rl2);
        c2.addView(head);
        c2.addView(ur, Y.lp(-1, -2, 8.0f));
        updateUndoButtons();
        strip = Y.col();
        strip.setPadding(0, dp(8.0f), 0, 0);
        c2.addView(strip, new LinearLayout.LayoutParams(-1, -2));
        c2.addView(Y.t("All filters are shown here · drag a slider (0.1 dB) · tap a value to type it", 10.0f, -8410806, true), Y.lp(-1, -2, 6.0f));
        bp.addView(c2);
        body.addView(bp, Y.lp(-1, -2, 8.0f));

        // ---- preset panel
        Ui.Panel pp = Y.panel(0, true);
        LinearLayout c4 = Y.col();
        c4.setPadding(dp(12.0f), dp(12.0f), dp(12.0f), dp(12.0f));
        c4.addView(Y.t("PRESET MENU", 14.0f, Y.INK, true));
        presetTv = Y.t("", 12.0f, Y.LF, true);
        Y.lcd(presetTv, 6.0f);
        presetTv.setPadding(dp(10.0f), dp(7.0f), dp(10.0f), dp(7.0f));
        c4.addView(presetTv, Y.lp(-1, -2, 8.0f));
        presetList = Y.col();
        c4.addView(presetList, Y.lp(-1, -2, 6.0f));
        LinearLayout r1 = Y.row();
        r1.addView(Y.gbtn("Load selected", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            if (selPreset == null) {
                M.flash("PICK A PRESET FIRST");
            } else {
                M.sp.edit().putString("px_pname", selPreset).apply();
                loadPreset(selPreset);
            }
        } }), new LinearLayout.LayoutParams(0, -2, 1.0f));
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, -2, 1.0f);
        l2.leftMargin = dp(6.0f);
        r1.addView(Y.btn("Save current…", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            String def = selPreset != null && !isBuiltin(selPreset) ? selPreset : "My preset";
            Y.input("Save preset as", def, new Y.StrCb() {
                @Override
                public void on(String str) {
                    String name = str == null ? "" : str.trim();
                    if (name.isEmpty()) {
                        return;
                    }
                    if (isBuiltin(name)) {
                        M.flash("THAT NAME IS A BUILT-IN PRESET");
                        return;
                    }
                    JSONObject o = userPresets();
                    try {
                        o.put(name, toText());
                    } catch (Throwable th) {
                    }
                    storePresets(o);
                    selPreset = name;
                    M.sp.edit().putString("px_pname", name).apply();
                    rebuildPresets();
                    M.flash("PRESET SAVED");
                }
            });
        } }), l2);
        c4.addView(r1, Y.lp(-1, -2, 10.0f));
        LinearLayout r2 = Y.row();
        r2.addView(Y.btn("Delete", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            if (selPreset == null || isBuiltin(selPreset)) {
                M.flash("ONLY SAVED PRESETS CAN BE DELETED");
                return;
            }
            JSONObject o = userPresets();
            o.remove(selPreset);
            storePresets(o);
            selPreset = null;
            M.sp.edit().remove("px_pname").apply();
            rebuildPresets();
            M.flash("PRESET DELETED");
        } }), new LinearLayout.LayoutParams(0, -2, 1.0f));
        LinearLayout.LayoutParams l3 = new LinearLayout.LayoutParams(0, -2, 1.0f);
        l3.leftMargin = dp(6.0f);
        r2.addView(Y.btn("Import text…", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) { Y.input("Paste AutoEQ profile text", "", new Y.StrCb() {
            @Override
            public void on(String str) {
                Px.setProfile(str);
                selPreset = null;
                pull();
                rebuildAll();
            }
        }); } }), l3);
        LinearLayout.LayoutParams l4 = new LinearLayout.LayoutParams(0, -2, 1.0f);
        l4.leftMargin = dp(6.0f);
        r2.addView(Y.btn("Copy text", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            try {
                ClipboardManager cm = (ClipboardManager) M.getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("Aura PEQ", toText()));
                M.flash("COPIED AS AUTOEQ TEXT");
            } catch (Throwable th) {
                M.flash("COPY FAILED");
            }
        } }), l4);
        c4.addView(r2, Y.lp(-1, -2, 8.0f));
        pp.addView(c4);
        body.addView(pp, Y.lp(-1, -2, 8.0f));

        root.addView(Y.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        rebuildStrip();
        rebuildPresets();
        return root;
    }
}
