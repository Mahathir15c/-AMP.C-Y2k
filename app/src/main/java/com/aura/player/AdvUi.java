package com.aura.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * 10.9 Advanced Track Spectrum Analysis (UI). Shown as the third page ("Spectrum") of the Analyze screen, next to Fidelity and Mastering. Every graph is drawn
 * from the {@link Adv} result of the WHOLE decoded file (not from live playback) and uses only theme tokens (Th.pc / Th.m), so Green, Noir, Aqua and Egypt each
 * keep their own look. Views hold no state that a theme change (Activity recreate) could lose: the data lives in Adv.last.
 */
final class AdvUi {
    private AdvUi() {
    }

    static int specWhich = 0;     // 0 L, 1 R, 2 M, 3 S
    static boolean specPeak = true, specSmooth = true;
    static boolean gramLog = true;
    static int gramRange = 1;     // 0 wide 130 dB, 1 normal 100 dB, 2 tight 70 dB
    static boolean thirds = false;

    /** Entry from the Audio Lab hub: the Analyze screen opened on the Spectrum page. */
    static View screen() {
        Scr.amode = 2;
        return Scr.analyze();
    }

    static String fHz(double f) {
        return f >= 1000 ? Lab.f(f / 1000.0, f >= 10000 ? 1 : 2) + " kHz" : Lab.f(f, 0) + " Hz";
    }

    static String clock(double s) {
        int m = (int) (s / 60);
        return m + ":" + String.format(Locale.US, "%04.1f", s - m * 60);
    }

    // ------------------------------------------------------------------ page
    static void render(LinearLayout res, Spec.Out out) {
        Adv a = Adv.last;
        if (a == null || !a.done || !Adv.lastTitle.equals(out.title)) {
            res.addView(Lab.note("This page shows the whole-file spectrum, spectrogram, levels and stereo picture of the track you analyzed. Run \"Analyze playing track\" (or use the track menu) once; the same decode fills all three pages."));
            return;
        }
        Dsp.Result r = out.r;
        Scr.section(res, "LEVELS", Lab.text(levelsText(a, r)));
        final SpecView sv = new SpecView(Main.I, a);
        Scr.section(res, "SPECTRUM (whole file, average and peak)",
            Y.seg(new String[]{"Left", "Right", "Mid", "Side"}, specWhich, new Y.IntCb() {
                @Override
                public void on(int i) {
                    specWhich = i;
                    sv.rebuild();
                }
            }),
            Y.seg(new String[]{"Smooth 1/3 oct", "Raw bins"}, specSmooth ? 0 : 1, new Y.IntCb() {
                @Override
                public void on(int i) {
                    specSmooth = i == 0;
                    sv.rebuild();
                }
            }),
            Y.seg(new String[]{"Average + peak hold", "Average only"}, specPeak ? 0 : 1, new Y.IntCb() {
                @Override
                public void on(int i) {
                    specPeak = i == 0;
                    sv.rebuild();
                }
            }),
            Lab.pad(sv),
            Lab.note("Touch the graph to read frequency and level. 0 dBFS is a full-scale sine. Window 8192 points, Hann, 50 % overlap, " + a.nwin + " windows over " + clock(a.duration()) + "."));
        final GramView gv = new GramView(Main.I, a);
        LinearLayout zoom = Y.row();
        zoom.setPadding(Y.dp(10.0f), Y.dp(4.0f), Y.dp(10.0f), Y.dp(4.0f));
        zoom.addView(Y.btn("Zoom in", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                gv.zoomBy(2.0f);
            }
        }), new LinearLayout.LayoutParams(0, -2, 1.0f));
        zoom.addView(Y.btn("Zoom out", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                gv.zoomBy(0.5f);
            }
        }), new LinearLayout.LayoutParams(0, -2, 1.0f));
        zoom.addView(Y.btn("Reset", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                gv.reset();
            }
        }), new LinearLayout.LayoutParams(0, -2, 1.0f));
        Scr.section(res, "SPECTROGRAM (whole file)",
            Y.seg(new String[]{"Log frequency", "Linear frequency"}, gramLog ? 0 : 1, new Y.IntCb() {
                @Override
                public void on(int i) {
                    gramLog = i == 0;
                    gv.rebuild();
                }
            }),
            Y.seg(new String[]{"130 dB", "100 dB", "70 dB"}, gramRange, new Y.IntCb() {
                @Override
                public void on(int i) {
                    gramRange = i;
                    gv.rebuild();
                }
            }),
            Lab.pad(gv), zoom,
            Lab.note("Each column covers " + Lab.f(a.colSeconds(), 2) + " s. Pinch or use the buttons to zoom time, drag to pan, tap to read a point. The colour scale spans the selected dynamic range below 0 dBFS."));
        final BarView bv = new BarView(Main.I, a);
        Scr.section(res, "FREQUENCY DISTRIBUTION",
            Y.seg(new String[]{"Octave bands", "1/3 octave"}, thirds ? 1 : 0, new Y.IntCb() {
                @Override
                public void on(int i) {
                    thirds = i == 1;
                    bv.invalidate();
                    bv.requestLayout();
                }
            }), Lab.pad(bv), Lab.text(spectralText(a)));
        Lab.Graph lg = Lab.graph("LEVEL OVER TIME  (green RMS, orange peak)", "dBFS", 140);
        float[] rms = new float[a.nhop], pk = new float[a.nhop];
        for (int i = 0; i < a.nhop; i++) {
            rms[i] = 10f * (float) Math.log10((Math.pow(10, a.tRmsL[i] / 10.0) + Math.pow(10, a.tRmsR[i] / 10.0)) / 2.0 + 1e-14);
            pk[i] = Math.max(a.tPkL[i], a.tPkR[i]);
        }
        float[] dr = Adv.decimate(rms, 400, false), dp = Adv.decimate(pk, 400, true);
        lg.fixed(-80.0f, 3.0f);
        lg.ref = 0.0f;
        lg.set(0, dr, dr.length);
        lg.set(1, dp, dp.length);
        Scr.section(res, "PEAK LEVEL AND DYNAMICS", Lab.pad(lg), Lab.text(dynamicsText(a, r)));
        GonioView gon = new GonioView(Main.I, a);
        Lab.Graph cg = Lab.graph("L/R CORRELATION OVER TIME", "-1 .. +1", 110);
        float[] cd = Adv.decimate(a.tCorr, 400, false);
        cg.fixed(-1.0f, 1.0f);
        cg.ref = 0.0f;
        cg.set(0, cd, cd.length);
        Lab.Graph hg = Lab.graph("L/R COHERENCE  (20 Hz to Nyquist, log axis)", "0 .. 1", 110);
        float[] ch = new float[300];
        for (int i = 0; i < ch.length; i++) {
            double f = 20.0 * Math.pow((a.rate / 2.0) / 20.0, i / 299.0);
            ch[i] = a.coh[Math.min(Adv.BINS - 1, (int) Math.round(f * Adv.N / a.rate))];
        }
        hg.fixed(0.0f, 1.0f);
        hg.set(0, ch, ch.length);
        Scr.section(res, "STEREO", Lab.pad(gon), Lab.pad(cg), Lab.pad(hg), Lab.text(stereoText(a)));
        Scr.section(res, "REPORT", Lab.buttons(Y.btn("Copy analysis summary", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Adv x = Adv.last;
                Lab.copy("AMP.C spectrum analysis", x == null ? "" : Adv.lastTitle + "\n\n" + levelsText(x, Scr.last == null ? null : Scr.last.r) + "\n\n" + spectralText(x) + "\n\n" + stereoText(x));
            }
        })));
    }

    static String levelsText(Adv a, Dsp.Result r) {
        StringBuilder sb = new StringBuilder();
        sb.append("sample peak    L ").append(Lab.f(a.peakDb[0], 2)).append("  R ").append(Lab.f(a.peakDb[1], 2)).append(" dBFS\n");
        sb.append("RMS            L ").append(Lab.f(a.rmsDb[0], 2)).append("  R ").append(Lab.f(a.rmsDb[1], 2)).append(" dBFS\n");
        sb.append("crest factor   ").append(Lab.f(a.crestDb, 2)).append(" dB\n");
        if (r != null) {
            sb.append("true peak      ").append(Lab.f(r.tp, 2)).append(" dBTP\n");
            sb.append("loudness       ").append(Lab.f(r.integ, 1)).append(" LUFS integrated, range ").append(Lab.f(r.lra, 1)).append(" LU\n");
            sb.append("dynamic range  DR").append(Lab.f(r.dr, 1)).append("\n");
            sb.append("clipped        ").append(r.clip).append(" samples, ").append(r.runs).append(" runs");
        }
        return sb.toString();
    }

    static String spectralText(Adv a) {
        return "spectral centroid  " + fHz(a.centroid) + "\n"
            + "95 % of energy below " + fHz(a.roll95) + ", 99 % below " + fHz(a.roll99) + "\n"
            + "strongest component " + fHz(a.peakFreq) + "\n"
            + "usable bandwidth    " + fHz(a.bandwidth) + "  (within 70 dB of the loudest bin)\n"
            + "noise floor (top 10 % of the band)  " + Lab.f(a.noiseFloorDb, 1) + " dBFS\n"
            + "flatness            " + Lab.f(a.flatness, 3) + "  (0 tonal, 1 noise-like)";
    }

    static String dynamicsText(Adv a, Dsp.Result r) {
        return "level percentiles (loudness of each 93 ms block, silence excluded)\n"
            + "  10th  " + Lab.f(a.p10, 1) + " dBFS\n  50th  " + Lab.f(a.p50, 1) + " dBFS\n  95th  " + Lab.f(a.p95, 1) + " dBFS\n"
            + "  spread 10th to 95th: " + Lab.f(a.p95 - a.p10, 1) + " dB\n"
            + "DC offset  L " + Lab.f(a.dcL * 100, 3) + " %  R " + Lab.f(a.dcR * 100, 3) + " %";
    }

    static String stereoText(Adv a) {
        StringBuilder sb = new StringBuilder();
        sb.append("correlation      mean ").append(Lab.f(a.corrMean, 2)).append(", lowest ").append(Lab.f(a.corrMin, 2)).append("\n");
        sb.append("out of phase     ").append(Lab.f(a.negPct, 1)).append(" % of the time\n");
        sb.append("mid / side       ").append(Lab.f(a.midSideDb, 1)).append(" dB   (side = ").append(Lab.f(a.widthPct, 1)).append(" % of the energy)\n");
        sb.append("mono fold-down   ").append(Lab.f(a.monoLossDb, 2)).append(" dB level change\n");
        sb.append("L/R balance by octave (positive = left louder)\n");
        for (int i = 0; i < a.octFc.length; i++) {
            sb.append(String.format(Locale.US, "  %6s Hz  %+5.1f dB\n", a.octFc[i] >= 1000 ? Lab.f(a.octFc[i] / 1000, 0) + "k" : Lab.f(a.octFc[i], 0), a.octBalance[i]));
        }
        return sb.toString().trim();
    }

    // ------------------------------------------------------------------ drawing helpers
    static void panel(Paint p, Canvas c, RectF r) {
        p.setStyle(Paint.Style.FILL);
        p.setShader(null);
        Th.pc(p, Y.LB);
        c.drawRoundRect(r, Y.dp(8.0f), Y.dp(8.0f), p);
    }

    static Paint tp() {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL));
        p.setTextSize(Y.dp(10.0f));
        p.setFakeBoldText(true);
        return p;
    }

    // ------------------------------------------------------------------ spectrum graph
    static final class SpecView extends View {
        final Adv a;
        final Paint p = tp();
        final Path path = new Path();
        final RectF r = new RectF();
        float[][] curve = new float[2][];
        float touch = -1;
        float x0, x1, y0, y1;
        final double fmin = 20.0, fmax;

        SpecView(Context c, Adv a) {
            super(c);
            this.a = a;
            fmax = a.rate / 2.0;
            rebuild();
        }

        void rebuild() {
            int w = 600;
            float[] avg = new float[w], pk = new float[w];
            for (int i = 0; i < w; i++) {
                double f = fmin * Math.pow(fmax / fmin, i / (double) (w - 1));
                double lo, hi;
                if (specSmooth) {
                    lo = f / Math.pow(2.0, 1.0 / 6.0);
                    hi = f * Math.pow(2.0, 1.0 / 6.0);
                } else {
                    lo = fmin * Math.pow(fmax / fmin, Math.max(0, i - 0.5) / (w - 1));
                    hi = fmin * Math.pow(fmax / fmin, Math.min(w - 1, i + 0.5) / (w - 1));
                }
                int k1 = (int) Math.floor(lo * Adv.N / a.rate), k2 = (int) Math.ceil(hi * Adv.N / a.rate);
                k1 = Math.max(1, Math.min(Adv.BINS - 1, k1));
                k2 = Math.max(k1, Math.min(Adv.BINS - 1, k2));
                double s = 0;
                float m = -200f, pm = -200f;
                for (int k = k1; k <= k2; k++) {
                    float d = a.db(specWhich, k);
                    s += Math.pow(10.0, d / 10.0);
                    if (d > m) {
                        m = d;
                    }
                    float q = a.dbPk[k];
                    if (q > pm) {
                        pm = q;
                    }
                }
                avg[i] = specSmooth ? (float) (10.0 * Math.log10(s / (k2 - k1 + 1) + 1e-20)) : m;
                pk[i] = pm;
            }
            curve[0] = avg;
            curve[1] = pk;
            invalidate();
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(View.resolveSize(com.aura.player.Y.dp(300.0f), w), com.aura.player.Y.dp(220.0f));
        }

        float xOf(double f) {
            return (float) (x0 + (x1 - x0) * Math.log(f / fmin) / Math.log(fmax / fmin));
        }

        float yOf(float db) {
            return y1 - (y1 - y0) * (Math.max(-130f, Math.min(0f, db)) + 130f) / 130f;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            r.set(com.aura.player.Y.dp(4.0f), com.aura.player.Y.dp(2.0f), w - com.aura.player.Y.dp(4.0f), h - com.aura.player.Y.dp(2.0f));
            panel(p, cv, r);
            x0 = com.aura.player.Y.dp(40.0f);
            x1 = w - com.aura.player.Y.dp(12.0f);
            y0 = com.aura.player.Y.dp(16.0f);
            y1 = h - com.aura.player.Y.dp(20.0f);
            p.setStrokeWidth(com.aura.player.Y.dp(1.0f));
            p.setTextAlign(Paint.Align.RIGHT);
            for (int db = -120; db <= 0; db += 20) {
                float y = yOf(db);
                p.setStyle(Paint.Style.STROKE);
                Th.onGrid(p, com.aura.player.Y.LB2);
                cv.drawLine(x0, y, x1, y, p);
                p.setStyle(Paint.Style.FILL);
                Th.onText(p, com.aura.player.Y.LF);
                cv.drawText(String.valueOf(db), x0 - com.aura.player.Y.dp(4.0f), y + com.aura.player.Y.dp(3.0f), p);
            }
            double[] marks = {20, 50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000, 50000, 100000, 200000};
            p.setTextAlign(Paint.Align.CENTER);
            for (double f : marks) {
                if (f >= fmax) {
                    break;
                }
                float x = xOf(f);
                p.setStyle(Paint.Style.STROKE);
                Th.onGrid(p, com.aura.player.Y.LB2);
                cv.drawLine(x, y0, x, y1, p);
                p.setStyle(Paint.Style.FILL);
                Th.onText(p, com.aura.player.Y.LF);
                cv.drawText(f >= 1000 ? Lab.f(f / 1000, 0) + "k" : Lab.f(f, 0), x, h - com.aura.player.Y.dp(7.0f), p);
            }
            p.setTextAlign(Paint.Align.LEFT);
            Th.onText(p, com.aura.player.Y.G2);
            cv.drawText(new String[]{"LEFT", "RIGHT", "MID", "SIDE"}[specWhich] + "  dBFS", x0 + com.aura.player.Y.dp(4.0f), com.aura.player.Y.dp(11.0f), p);
            for (int s = specPeak ? 1 : 0; s >= 0; s--) {
                float[] c = curve[s];
                path.reset();
                for (int i = 0; i < c.length; i++) {
                    float x = x0 + (x1 - x0) * i / (c.length - 1), y = yOf(c[i]);
                    if (i == 0) {
                        path.moveTo(x, y);
                    } else {
                        path.lineTo(x, y);
                    }
                }
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(com.aura.player.Y.dp(s == 0 ? 1.8f : 1.0f));
                Th.onLine(p, s == 0 ? com.aura.player.Y.GD : com.aura.player.Y.WARN);
                cv.drawPath(path, p);
            }
            if (touch >= 0) {
                float t = Math.max(x0, Math.min(x1, touch));
                double f = fmin * Math.pow(fmax / fmin, (t - x0) / (x1 - x0));
                int i = (int) Math.round((t - x0) / (x1 - x0) * (curve[0].length - 1));
                p.setStyle(Paint.Style.STROKE);
                Th.onText(p, com.aura.player.Y.LF);
                cv.drawLine(t, y0, t, y1, p);
                p.setStyle(Paint.Style.FILL);
                p.setTextAlign(Paint.Align.RIGHT);
                cv.drawText(fHz(f) + "   avg " + Lab.f(curve[0][i], 1) + " dB" + (specPeak ? "   peak " + Lab.f(curve[1][i], 1) : ""), x1 - com.aura.player.Y.dp(4.0f), com.aura.player.Y.dp(11.0f), p);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN || e.getAction() == MotionEvent.ACTION_MOVE) {
                getParent().requestDisallowInterceptTouchEvent(Math.abs(e.getX() - touch) > 0 && touch >= 0);
                touch = e.getX();
                invalidate();
            }
            return true;
        }
    }

    // ------------------------------------------------------------------ spectrogram
    static final class GramView extends View {
        final Adv a;
        Bitmap bmp;
        final Paint p = tp(), bp = new Paint(Paint.FILTER_BITMAP_FLAG);
        final RectF dst = new RectF();
        final Rect src = new Rect();
        float zoom = 1.0f, off = 0.0f;       // zoom >= 1, off = first visible column
        float tx = -1, ty = -1;
        final ScaleGestureDetector sg;
        final GestureDetector gd;
        float x0, x1, y0, y1;
        static final int BH = 512;

        GramView(Context c, Adv a) {
            super(c);
            this.a = a;
            sg = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector d) {
                    zoomAt(zoom * d.getScaleFactor(), d.getFocusX());
                    return true;
                }
            });
            gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                    if (zoom > 1.0f) {
                        pan(dx / (x1 - x0) * visible());
                    }
                    return true;
                }

                @Override
                public boolean onSingleTapUp(MotionEvent e) {
                    tx = e.getX();
                    ty = e.getY();
                    invalidate();
                    return true;
                }

                @Override
                public boolean onDoubleTap(MotionEvent e) {
                    reset();
                    return true;
                }
            });
            rebuild();
        }

        float visible() {
            return a.ncols / zoom;
        }

        void pan(float dcols) {
            off = Math.max(0, Math.min(a.ncols - visible(), off + dcols));
            invalidate();
        }

        void zoomAt(float z, float focusX) {
            float nz = Math.max(1.0f, Math.min(32.0f, z));
            float frac = x1 > x0 ? Math.max(0, Math.min(1, (focusX - x0) / (x1 - x0))) : 0.5f;
            float focusCol = off + frac * visible();
            zoom = nz;
            off = Math.max(0, Math.min(a.ncols - visible(), focusCol - frac * visible()));
            invalidate();
        }

        void zoomBy(float f) {
            zoomAt(zoom * f, (x0 + x1) / 2);
        }

        void reset() {
            zoom = 1.0f;
            off = 0.0f;
            tx = -1;
            invalidate();
        }

        void rebuild() {
            int floor = gramRange == 0 ? 130 : gramRange == 1 ? 100 : 70;
            int[] lut = new int[256];
            int[] stops = {Th.m(com.aura.player.Y.LB), Th.m(com.aura.player.Y.G3), Th.m(com.aura.player.Y.GD), Th.m(com.aura.player.Y.G1), Th.m(com.aura.player.Y.LF), Th.m(com.aura.player.Y.WARN)};
            for (int i = 0; i < 256; i++) {
                float t = i / 255.0f * (stops.length - 1);
                int k = Math.min(stops.length - 2, (int) t);
                float f = t - k;
                int c0 = stops[k], c1 = stops[k + 1];
                int rr = (int) (((c0 >> 16) & 255) * (1 - f) + ((c1 >> 16) & 255) * f);
                int gg = (int) (((c0 >> 8) & 255) * (1 - f) + ((c1 >> 8) & 255) * f);
                int bb = (int) ((c0 & 255) * (1 - f) + (c1 & 255) * f);
                lut[i] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
            }
            int w = Math.max(1, a.ncols);
            int[] px = new int[w * BH];
            double ny = a.rate / 2.0;
            int[] r1 = new int[BH], r2 = new int[BH];
            for (int y = 0; y < BH; y++) {
                double fa, fb;
                if (gramLog) {
                    fa = 20.0 * Math.pow(ny / 20.0, (BH - 1 - y - 0.5) / (BH - 1));
                    fb = 20.0 * Math.pow(ny / 20.0, (BH - 1 - y + 0.5) / (BH - 1));
                } else {
                    fa = ny * (BH - 1 - y) / (double) BH;
                    fb = ny * (BH - y) / (double) BH;
                }
                r1[y] = Math.max(0, Math.min(Adv.ROWS - 1, (int) Math.floor(fa / ny * Adv.ROWS)));
                r2[y] = Math.max(r1[y], Math.min(Adv.ROWS - 1, (int) Math.floor(fb / ny * Adv.ROWS)));
            }
            for (int x = 0; x < w; x++) {
                byte[] col = a.cols[x];
                if (col == null) {
                    continue;
                }
                for (int y = 0; y < BH; y++) {
                    int m = 0;
                    for (int k = r1[y]; k <= r2[y]; k++) {
                        int v = col[k] & 255;
                        if (v > m) {
                            m = v;
                        }
                    }
                    float db = Adv.DB_LO + m / 255.0f * (-Adv.DB_LO);
                    float t = Math.max(0f, Math.min(1f, (db + floor) / floor));
                    px[y * w + x] = lut[(int) (t * 255)];
                }
            }
            if (bmp != null) {
                bmp.recycle();
            }
            bmp = Bitmap.createBitmap(px, w, BH, Bitmap.Config.ARGB_8888);
            invalidate();
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(View.resolveSize(com.aura.player.Y.dp(300.0f), w), com.aura.player.Y.dp(260.0f));
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            RectF all = new RectF(com.aura.player.Y.dp(4.0f), com.aura.player.Y.dp(2.0f), w - com.aura.player.Y.dp(4.0f), h - com.aura.player.Y.dp(2.0f));
            panel(p, cv, all);
            x0 = com.aura.player.Y.dp(40.0f);
            x1 = w - com.aura.player.Y.dp(10.0f);
            y0 = com.aura.player.Y.dp(8.0f);
            y1 = h - com.aura.player.Y.dp(22.0f);
            src.set(Math.round(off), 0, Math.min(a.ncols, Math.round(off + visible())), BH);
            dst.set(x0, y0, x1, y1);
            if (bmp != null) {
                cv.drawBitmap(bmp, src, dst, bp);
            }
            p.setStyle(Paint.Style.FILL);
            Th.onText(p, com.aura.player.Y.LF);
            p.setTextAlign(Paint.Align.RIGHT);
            double ny = a.rate / 2.0;
            double[] fl = gramLog ? new double[]{50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000, 50000, 100000} : null;
            if (fl != null) {
                for (double f : fl) {
                    if (f >= ny) {
                        break;
                    }
                    float y = (float) (y1 - (y1 - y0) * Math.log(f / 20.0) / Math.log(ny / 20.0));
                    cv.drawText(f >= 1000 ? Lab.f(f / 1000, 0) + "k" : Lab.f(f, 0), x0 - com.aura.player.Y.dp(4.0f), y + com.aura.player.Y.dp(3.0f), p);
                }
            } else {
                for (int i = 0; i <= 4; i++) {
                    float y = y1 - (y1 - y0) * i / 4.0f;
                    cv.drawText(Lab.f(ny * i / 4.0 / 1000.0, 1) + "k", x0 - com.aura.player.Y.dp(4.0f), y + com.aura.player.Y.dp(3.0f), p);
                }
            }
            p.setTextAlign(Paint.Align.CENTER);
            double t0 = off * a.colSeconds(), t1 = (off + visible()) * a.colSeconds();
            for (int i = 0; i <= 5; i++) {
                double t = t0 + (t1 - t0) * i / 5.0;
                cv.drawText(clock(t), x0 + (x1 - x0) * i / 5.0f, h - com.aura.player.Y.dp(8.0f), p);
            }
            if (tx >= x0 && tx <= x1 && ty >= y0 && ty <= y1) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(com.aura.player.Y.dp(1.0f));
                Th.onText(p, com.aura.player.Y.LF);
                cv.drawLine(tx, y0, tx, y1, p);
                cv.drawLine(x0, ty, x1, ty, p);
                double col = off + (tx - x0) / (x1 - x0) * visible();
                double fr = frac(ty);
                double f = gramLog ? 20.0 * Math.pow(ny / 20.0, fr) : ny * fr;
                int ci = Math.max(0, Math.min(a.ncols - 1, (int) col));
                int ri = Math.max(0, Math.min(Adv.ROWS - 1, (int) (f / ny * Adv.ROWS)));
                byte[] cb = a.cols[ci];
                float db = cb == null ? -130f : Adv.DB_LO + (cb[ri] & 255) / 255.0f * (-Adv.DB_LO);
                p.setStyle(Paint.Style.FILL);
                p.setTextAlign(Paint.Align.RIGHT);
                Th.onText(p, com.aura.player.Y.WARN);
                cv.drawText(clock(col * a.colSeconds()) + "  " + fHz(f) + "  " + Lab.f(db, 1) + " dB", x1 - com.aura.player.Y.dp(4.0f), y0 + com.aura.player.Y.dp(11.0f), p);
            }
        }

        double frac(float y) {
            return Math.max(0, Math.min(1, (y1 - y) / (y1 - y0)));
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                getParent().requestDisallowInterceptTouchEvent(zoom > 1.0f);
            }
            if (e.getAction() == MotionEvent.ACTION_MOVE && zoom > 1.0f) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            sg.onTouchEvent(e);
            gd.onTouchEvent(e);
            return true;
        }
    }

    // ------------------------------------------------------------------ band bars
    static final class BarView extends View {
        final Adv a;
        final Paint p = tp();
        final RectF r = new RectF();

        BarView(Context c, Adv a) {
            super(c);
            this.a = a;
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(View.resolveSize(com.aura.player.Y.dp(300.0f), w), com.aura.player.Y.dp(170.0f));
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            r.set(com.aura.player.Y.dp(4.0f), com.aura.player.Y.dp(2.0f), w - com.aura.player.Y.dp(4.0f), h - com.aura.player.Y.dp(2.0f));
            panel(p, cv, r);
            double[] fc = thirds ? a.thirdFc : a.octFc, db = thirds ? a.thirdDb : a.octDb;
            int n = fc.length;
            float x0 = com.aura.player.Y.dp(34.0f), x1 = w - com.aura.player.Y.dp(10.0f), y0 = com.aura.player.Y.dp(14.0f), y1 = h - com.aura.player.Y.dp(20.0f);
            float slot = (x1 - x0) / n;
            p.setTextAlign(Paint.Align.RIGHT);
            for (int g = 0; g <= 3; g++) {
                float y = y1 - (y1 - y0) * g / 3.0f;
                p.setStyle(Paint.Style.STROKE);
                Th.onGrid(p, com.aura.player.Y.LB2);
                cv.drawLine(x0, y, x1, y, p);
                p.setStyle(Paint.Style.FILL);
                Th.onText(p, com.aura.player.Y.LF);
                cv.drawText(String.valueOf(-60 + 20 * g), x0 - com.aura.player.Y.dp(4.0f), y + com.aura.player.Y.dp(3.0f), p);
            }
            Th.onText(p, com.aura.player.Y.G2);
            p.setTextAlign(Paint.Align.LEFT);
            cv.drawText("SHARE OF TOTAL ENERGY  [dB]", x0 + com.aura.player.Y.dp(4.0f), com.aura.player.Y.dp(10.0f), p);
            p.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < n; i++) {
                float v = (float) Math.max(0, Math.min(1, (db[i] + 60.0) / 60.0));
                float bx = x0 + slot * i + slot * 0.15f, bw = slot * 0.7f;
                p.setStyle(Paint.Style.FILL);
                Th.onLine(p, com.aura.player.Y.GD);
                cv.drawRect(bx, y1 - (y1 - y0) * v, bx + bw, y1, p);
                if (!thirds || i % 3 == 0) {
                    Th.onText(p, com.aura.player.Y.LF);
                    double f = fc[i];
                    cv.drawText(f >= 1000 ? Lab.f(f / 1000.0, f >= 10000 ? 0 : 1).replace(".0", "") + "k" : Lab.f(f, 0), bx + bw / 2, h - com.aura.player.Y.dp(7.0f), p);
                }
            }
        }
    }

    // ------------------------------------------------------------------ goniometer
    static final class GonioView extends View {
        final Adv a;
        final Paint p = tp();
        final RectF r = new RectF();

        GonioView(Context c, Adv a) {
            super(c);
            this.a = a;
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(View.resolveSize(com.aura.player.Y.dp(300.0f), w), com.aura.player.Y.dp(240.0f));
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            r.set(com.aura.player.Y.dp(4.0f), com.aura.player.Y.dp(2.0f), w - com.aura.player.Y.dp(4.0f), h - com.aura.player.Y.dp(2.0f));
            panel(p, cv, r);
            float cx = w / 2, cy = h / 2, rad = Math.min(w, h) / 2 - com.aura.player.Y.dp(18.0f);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(com.aura.player.Y.dp(1.5f));
            Th.onLine(p, com.aura.player.Y.LB2);
            cv.drawCircle(cx, cy, rad, p);
            cv.drawLine(cx - rad, cy, cx + rad, cy, p);
            cv.drawLine(cx, cy - rad, cx, cy + rad, p);
            cv.drawLine(cx - rad * 0.707f, cy + rad * 0.707f, cx + rad * 0.707f, cy - rad * 0.707f, p);
            cv.drawLine(cx - rad * 0.707f, cy - rad * 0.707f, cx + rad * 0.707f, cy + rad * 0.707f, p);
            p.setStyle(Paint.Style.FILL);
            Th.onText(p, com.aura.player.Y.LF);
            p.setTextAlign(Paint.Align.CENTER);
            cv.drawText("MONO", cx, cy - rad - com.aura.player.Y.dp(4.0f), p);
            cv.drawText("L", cx - rad * 0.707f - com.aura.player.Y.dp(8.0f), cy - rad * 0.707f - com.aura.player.Y.dp(2.0f), p);
            cv.drawText("R", cx + rad * 0.707f + com.aura.player.Y.dp(8.0f), cy - rad * 0.707f - com.aura.player.Y.dp(2.0f), p);
            cv.drawText("SIDE", cx + rad + com.aura.player.Y.dp(2.0f), cy + com.aura.player.Y.dp(12.0f), p);
            float scale = 1.0f / Math.max(0.05f, (float) Math.max(a.peakL, a.peakR));
            Th.onText(p, com.aura.player.Y.LF);
            p.setAlpha(225);
            for (int i = 0; i < a.gn; i++) {
                float m = a.gm[i] * scale, s = a.gs[i] * scale;
                cv.drawCircle(cx - s * rad, cy - m * rad, 1.6f * Main.I.d, p);
            }
            p.setAlpha(255);
        }
    }
}
