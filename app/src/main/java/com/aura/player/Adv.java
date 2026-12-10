package com.aura.player;

import java.util.Arrays;

/**
 * 10.9 Advanced Track Spectrum Analysis engine (pure Java, no Android classes, unit-tested on a desktop JVM by tools/desktop-tests/AdvTest.java).
 *
 * Fed with every decoded block of a WHOLE file (the decode runs offline in Spec.run, through Dsp.Acc.add), never with live playback:
 *  - Welch spectrum, 8192-point Hann window, 50 % overlap, over the entire file. One complex FFT of (L + iR) per hop gives L, R, M and S spectra and the
 *    L/R cross-spectrum (coherence) at once.
 *  - Spectrogram: byte matrix (time x 1024 linear frequency rows, -130..0 dBFS). When the file is long, neighbouring columns are merged so memory stays
 *    bounded; time resolution is reported honestly via {@link #colSeconds()}.
 *  - Level timeline (RMS and peak per hop, both channels), per-hop L/R correlation, and a stereo (M,S) point cloud for the goniometer.
 *  - Derived: octave and third-octave distribution, spectral centroid / roll-off / flatness / bandwidth, level percentiles, stereo balance per octave.
 * Amplitude scale: a full-scale sine reads 0 dBFS in the spectrum.
 */
final class Adv {
    static final int N = 8192, H = N / 2, BINS = N / 2 + 1, ROWS = 1024, GROUP = (N / 2) / ROWS, MAXC = 2400, MAXPTS = 4096;
    static final float DB_LO = -130.0f;
    /** Instance being filled by the running analysis (set by Dsp.Acc, read by the UI once finished). */
    static volatile Adv cur;
    static volatile Adv last;
    static volatile String lastTitle = "";

    final int rate, ch;
    final long totalHint;
    // FFT
    private static final double[] COS = new double[N / 2], SIN = new double[N / 2];
    private static final int[] REV = new int[N];
    private static final double[] WIN = new double[N];
    private static final double WSUM;

    static {
        double s = 0;
        for (int i = 0; i < N; i++) {
            WIN[i] = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / N);
            s += WIN[i];
        }
        WSUM = s;
        for (int i = 0; i < N / 2; i++) {
            COS[i] = Math.cos(2.0 * Math.PI * i / N);
            SIN[i] = -Math.sin(2.0 * Math.PI * i / N);
        }
        int bits = 13;
        for (int i = 0; i < N; i++) {
            REV[i] = Integer.reverse(i) >>> (32 - bits);
        }
    }

    // accumulators
    final double[] pl = new double[BINS], pr = new double[BINS], pm = new double[BINS], ps = new double[BINS], cxr = new double[BINS], cxi = new double[BINS];
    final double[] pk = new double[BINS];
    int nwin;
    private final double[] re = new double[N], im = new double[N];
    private final float[] bl = new float[N], br = new float[N];
    private int fill;
    // spectrogram
    final byte[][] cols = new byte[MAXC][];
    int ncols, step = 1, pend;
    private final double[] colAcc = new double[ROWS];
    // timeline (per hop)
    private float[] tl = new float[5 * 1024];
    int nhop;
    private double hSL, hSR, hSLR, hPL, hPR, hSM, hSS;
    private int hn;
    // goniometer
    final float[] gm = new float[MAXPTS], gs = new float[MAXPTS];
    int gn, gstride = 1, gcount;
    // totals
    double sumL, sumR, sqL, sqR, sqLR, sqM, sqS, dcL, dcR, peakL, peakR;
    long frames;

    // results (finish)
    boolean done;
    float[] dbL, dbR, dbM, dbS, dbPk, coh;
    double[] octFc, octDb, thirdFc, thirdDb, octBalance;
    double centroid, roll95, roll99, flatness, peakFreq, bandwidth, noiseFloorDb;
    double rmsDb[] = new double[2], peakDb[] = new double[2], crestDb, p10, p50, p95;
    double corrMean, corrMin, negPct, midSideDb, widthPct, monoLossDb;
    float[] tRmsL, tRmsR, tPkL, tPkR, tCorr;

    Adv(int rate, int ch, long totalHint) {
        this.rate = rate;
        this.ch = Math.max(1, ch);
        this.totalHint = totalHint;
        this.gstride = Math.max(1, (int) (Math.max(totalHint, 1) / MAXPTS));
    }

    private static void fft(double[] a, double[] b) {
        for (int i = 0; i < N; i++) {
            int j = REV[i];
            if (j > i) {
                double t = a[i];
                a[i] = a[j];
                a[j] = t;
                t = b[i];
                b[i] = b[j];
                b[j] = t;
            }
        }
        for (int len = 2; len <= N; len <<= 1) {
            int half = len >> 1, stride = N / len;
            for (int i = 0; i < N; i += len) {
                for (int k = 0; k < half; k++) {
                    double wr = COS[k * stride], wi = SIN[k * stride];
                    int u = i + k, v = u + half;
                    double xr = a[v] * wr - b[v] * wi, xi = a[v] * wi + b[v] * wr;
                    a[v] = a[u] - xr;
                    b[v] = b[u] - xi;
                    a[u] += xr;
                    b[u] += xi;
                }
            }
        }
    }

    /** Interleaved block with this.ch channels (only the first two are analysed). */
    void add(float[] a, int frames) {
        if (done) {
            return;
        }
        for (int i = 0; i < frames; i++) {
            float l = a[i * ch], r = ch > 1 ? a[i * ch + 1] : l;
            this.frames++;
            sumL += l;
            sumR += r;
            sqL += (double) l * l;
            sqR += (double) r * r;
            sqLR += (double) l * r;
            double m = (l + r) * 0.5, s = (l - r) * 0.5;
            sqM += m * m;
            sqS += s * s;
            double al = Math.abs(l), ar = Math.abs(r);
            if (al > peakL) {
                peakL = al;
            }
            if (ar > peakR) {
                peakR = ar;
            }
            // hop statistics
            hSL += (double) l * l;
            hSR += (double) r * r;
            hSLR += (double) l * r;
            if (al > hPL) {
                hPL = al;
            }
            if (ar > hPR) {
                hPR = ar;
            }
            if (++hn == H) {
                flushHop();
            }
            // goniometer
            if (++gcount >= gstride) {
                gcount = 0;
                if (gn == MAXPTS) {
                    for (int k = 0; k < MAXPTS / 2; k++) {
                        gm[k] = gm[k * 2];
                        gs[k] = gs[k * 2];
                    }
                    gn = MAXPTS / 2;
                    gstride *= 2;
                }
                gm[gn] = (float) m;
                gs[gn] = (float) s;
                gn++;
            }
            // FFT buffer
            bl[fill] = l;
            br[fill] = r;
            if (++fill == N) {
                process();
                System.arraycopy(bl, H, bl, 0, H);
                System.arraycopy(br, H, br, 0, H);
                fill = H;
            }
        }
    }

    private void flushHop() {
        if (nhop * 5 + 5 > tl.length) {
            tl = Arrays.copyOf(tl, tl.length * 2);
        }
        int o = nhop * 5;
        tl[o] = (float) (10.0 * Math.log10(hSL / hn + 1e-14));
        tl[o + 1] = (float) (10.0 * Math.log10(hSR / hn + 1e-14));
        tl[o + 2] = (float) (20.0 * Math.log10(hPL + 1e-7));
        tl[o + 3] = (float) (20.0 * Math.log10(hPR + 1e-7));
        tl[o + 4] = hSL > 1e-12 && hSR > 1e-12 ? (float) (hSLR / Math.sqrt(hSL * hSR)) : Float.NaN;
        nhop++;
        hSL = hSR = hSLR = hPL = hPR = 0;
        hn = 0;
    }

    private void process() {
        for (int i = 0; i < N; i++) {
            re[i] = bl[i] * WIN[i];
            im[i] = br[i] * WIN[i];
        }
        fft(re, im);
        double[] hop = new double[ROWS];
        for (int k = 0; k < BINS; k++) {
            int k2 = (N - k) & (N - 1);
            double zr = re[k], zi = im[k], cr = re[k2], ci = -im[k2];
            double lr = (zr + cr) * 0.5, li = (zi + ci) * 0.5;
            double dr = zr - cr, di = zi - ci;
            double rr = di * 0.5, ri = -dr * 0.5;
            double p1 = lr * lr + li * li, p2 = rr * rr + ri * ri;
            double mr = (lr + rr) * 0.5, mi = (li + ri) * 0.5, sr = (lr - rr) * 0.5, si = (li - ri) * 0.5;
            pl[k] += p1;
            pr[k] += p2;
            pm[k] += mr * mr + mi * mi;
            ps[k] += sr * sr + si * si;
            cxr[k] += lr * rr + li * ri;
            cxi[k] += li * rr - lr * ri;
            double mx = Math.max(p1, p2);
            if (mx > pk[k]) {
                pk[k] = mx;
            }
            int row = k / GROUP;
            if (row < ROWS) {
                double avg = (p1 + p2) * 0.5;
                if (avg > hop[row]) {
                    hop[row] = avg;
                }
            }
        }
        nwin++;
        for (int r = 0; r < ROWS; r++) {
            colAcc[r] += hop[r];
        }
        if (++pend >= step) {
            pushColumn();
        }
    }

    private static byte q(double power) {
        double amp = 2.0 * Math.sqrt(Math.max(power, 0.0)) / WSUM;
        double db = 20.0 * Math.log10(amp + 1e-9);
        int v = (int) Math.round((db - DB_LO) / (-DB_LO) * 255.0);
        return (byte) Math.max(0, Math.min(255, v));
    }

    private static double unq(int b) {
        double db = DB_LO + (b & 255) / 255.0 * (-DB_LO);
        double amp = Math.pow(10.0, db / 20.0);
        double x = amp * WSUM / 2.0;
        return x * x;
    }

    private void pushColumn() {
        if (pend == 0) {
            return;
        }
        if (ncols == MAXC) {
            for (int c = 0; c < MAXC / 2; c++) {
                byte[] x = cols[2 * c], y = cols[2 * c + 1], z = new byte[ROWS];
                for (int r = 0; r < ROWS; r++) {
                    z[r] = q((unq(x[r]) + unq(y[r])) * 0.5);
                }
                cols[c] = z;
            }
            for (int c = MAXC / 2; c < MAXC; c++) {
                cols[c] = null;
            }
            ncols = MAXC / 2;
            step *= 2;
        }
        byte[] col = new byte[ROWS];
        for (int r = 0; r < ROWS; r++) {
            col[r] = q(colAcc[r] / pend);
            colAcc[r] = 0;
        }
        cols[ncols++] = col;
        pend = 0;
    }

    /** Seconds covered by one spectrogram column. */
    double colSeconds() {
        return step * (double) H / rate;
    }

    double duration() {
        return frames / (double) rate;
    }

    static double binHz(int k, int rate) {
        return k * (double) rate / N;
    }

    private double bandPower(double[] p, double f1, double f2) {
        int k1 = (int) Math.max(1, Math.ceil(f1 * N / rate)), k2 = (int) Math.min(BINS - 1, Math.floor(f2 * N / rate));
        double s = 0;
        for (int k = k1; k <= k2; k++) {
            s += p[k];
        }
        return s;
    }

    private float dbOf(double powerSum, int count) {
        double amp = 2.0 * Math.sqrt(Math.max(powerSum / Math.max(count, 1), 0.0)) / WSUM;
        return (float) (20.0 * Math.log10(amp + 1e-9));
    }

    void finish() {
        if (done) {
            return;
        }
        if (pend > 0) {
            pushColumn();
        }
        if (hn > H / 4) {
            flushHop();
        }
        int n = Math.max(nwin, 1);
        dbL = new float[BINS];
        dbR = new float[BINS];
        dbM = new float[BINS];
        dbS = new float[BINS];
        dbPk = new float[BINS];
        coh = new float[BINS];
        double tot = 0, wsum = 0, flatLog = 0, flatLin = 0;
        int fl = 0;
        for (int k = 0; k < BINS; k++) {
            dbL[k] = dbOf(pl[k], n);
            dbR[k] = dbOf(pr[k], n);
            dbM[k] = dbOf(pm[k], n);
            dbS[k] = dbOf(ps[k], n);
            dbPk[k] = dbOf(pk[k], 1);
            double den = pl[k] * pr[k];
            coh[k] = den > 1e-20 ? (float) Math.min(1.0, (cxr[k] * cxr[k] + cxi[k] * cxi[k]) / den) : 0f;
            double mono = pl[k] + pr[k];
            if (k >= 1) {
                tot += mono;
                wsum += mono * binHz(k, rate);
                if (binHz(k, rate) >= 20.0) {
                    flatLog += Math.log(mono / n + 1e-30);
                    flatLin += mono / n;
                    fl++;
                }
            }
        }
        centroid = tot > 0 ? wsum / tot : 0;
        double acc = 0;
        roll95 = roll99 = rate / 2.0;
        boolean r95 = false, r99 = false;
        for (int k = 1; k < BINS; k++) {
            acc += pl[k] + pr[k];
            if (!r95 && acc >= 0.95 * tot) {
                roll95 = binHz(k, rate);
                r95 = true;
            }
            if (!r99 && acc >= 0.99 * tot) {
                roll99 = binHz(k, rate);
                r99 = true;
            }
        }
        flatness = fl > 0 && flatLin > 0 ? Math.exp(flatLog / fl) / (flatLin / fl) : 0;
        int pkBin = 1;
        for (int k = 2; k < BINS; k++) {
            if (pl[k] + pr[k] > pl[pkBin] + pr[pkBin]) {
                pkBin = k;
            }
        }
        peakFreq = binHz(pkBin, rate);
        // bandwidth: highest bin whose averaged level is above -90 dBFS and 60 dB under the loudest bin
        float top = -200f;
        for (int k = 1; k < BINS; k++) {
            top = Math.max(top, Math.max(dbL[k], dbR[k]));
        }
        bandwidth = 0;
        for (int k = BINS - 1; k > 0; k--) {
            if (Math.max(dbL[k], dbR[k]) > Math.max(top - 70f, -100f)) {
                bandwidth = binHz(k, rate);
                break;
            }
        }
        double fsum = 0;
        int fc = 0;
        for (int k = (int) (BINS * 0.9); k < BINS; k++) {
            fsum += Math.max(dbL[k], dbR[k]);
            fc++;
        }
        noiseFloorDb = fc > 0 ? fsum / fc : -200;
        // octave / third octave distribution (relative to the total power)
        double[] fcs = {31.5, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
        octFc = fcs;
        octDb = new double[fcs.length];
        octBalance = new double[fcs.length];
        double totp = Math.max(tot, 1e-30);
        for (int i = 0; i < fcs.length; i++) {
            double lo = fcs[i] / Math.sqrt(2.0), hi = Math.min(fcs[i] * Math.sqrt(2.0), rate / 2.0);
            double pw = bandPower(pl, lo, hi) + bandPower(pr, lo, hi);
            octDb[i] = 10.0 * Math.log10(pw / totp + 1e-20);
            octBalance[i] = 10.0 * Math.log10((bandPower(pl, lo, hi) + 1e-30) / (bandPower(pr, lo, hi) + 1e-30));
        }
        int tn = 0;
        double[] tf = new double[40];
        for (int i = -13; i <= 13; i++) {
            double f = 1000.0 * Math.pow(2.0, i / 3.0);
            if (f * Math.pow(2.0, 1.0 / 6.0) <= rate / 2.0) {
                tf[tn++] = f;
            }
        }
        thirdFc = Arrays.copyOf(tf, tn);
        thirdDb = new double[tn];
        for (int i = 0; i < tn; i++) {
            double lo = thirdFc[i] * Math.pow(2.0, -1.0 / 6.0), hi = thirdFc[i] * Math.pow(2.0, 1.0 / 6.0);
            double pw = bandPower(pl, lo, hi) + bandPower(pr, lo, hi);
            thirdDb[i] = 10.0 * Math.log10(pw / totp + 1e-20);
        }
        // levels
        double fr = Math.max(frames, 1);
        rmsDb[0] = 10.0 * Math.log10(sqL / fr + 1e-14);
        rmsDb[1] = 10.0 * Math.log10(sqR / fr + 1e-14);
        peakDb[0] = 20.0 * Math.log10(peakL + 1e-7);
        peakDb[1] = 20.0 * Math.log10(peakR + 1e-7);
        crestDb = Math.max(peakDb[0], peakDb[1]) - 10.0 * Math.log10((sqL + sqR) / (2.0 * fr) + 1e-14);
        dcL = sumL / fr;
        dcR = sumR / fr;
        tRmsL = new float[nhop];
        tRmsR = new float[nhop];
        tPkL = new float[nhop];
        tPkR = new float[nhop];
        tCorr = new float[nhop];
        float[] mid = new float[nhop];
        int nm = 0, neg = 0, cn = 0;
        double cs = 0;
        corrMin = 1;
        for (int i = 0; i < nhop; i++) {
            tRmsL[i] = tl[i * 5];
            tRmsR[i] = tl[i * 5 + 1];
            tPkL[i] = tl[i * 5 + 2];
            tPkR[i] = tl[i * 5 + 3];
            tCorr[i] = tl[i * 5 + 4];
            float lv = 10f * (float) Math.log10((Math.pow(10, tRmsL[i] / 10.0) + Math.pow(10, tRmsR[i] / 10.0)) / 2.0 + 1e-14);
            if (lv > -70f) {
                mid[nm++] = lv;
            }
            if (!Float.isNaN(tCorr[i])) {
                cn++;
                cs += tCorr[i];
                corrMin = Math.min(corrMin, tCorr[i]);
                if (tCorr[i] < 0) {
                    neg++;
                }
            }
        }
        Arrays.sort(mid, 0, nm);
        p10 = nm > 0 ? mid[(int) (nm * 0.10)] : -200;
        p50 = nm > 0 ? mid[nm / 2] : -200;
        p95 = nm > 0 ? mid[Math.min(nm - 1, (int) (nm * 0.95))] : -200;
        corrMean = cn > 0 ? cs / cn : 1;
        negPct = cn > 0 ? 100.0 * neg / cn : 0;
        midSideDb = 10.0 * Math.log10((sqM + 1e-14) / (sqS + 1e-14));
        widthPct = 100.0 * sqS / Math.max(sqM + sqS, 1e-14);
        monoLossDb = 10.0 * Math.log10((sqM + 1e-14) / ((sqL + sqR) / 2.0 + 1e-14));
        done = true;
    }

    /** Peak-hold or averaged spectrum value in dBFS for bin k. which: 0 L, 1 R, 2 M, 3 S, 4 peak-hold. */
    float db(int which, int k) {
        return which == 0 ? dbL[k] : which == 1 ? dbR[k] : which == 2 ? dbM[k] : which == 3 ? dbS[k] : dbPk[k];
    }

    /** Decimates a per-hop series to at most max points (max-hold for peaks, mean otherwise). */
    static float[] decimate(float[] a, int max, boolean maxHold) {
        if (a.length <= max) {
            return a.clone();
        }
        float[] o = new float[max];
        for (int i = 0; i < max; i++) {
            int s = (int) ((long) i * a.length / max), e = Math.max(s + 1, (int) ((long) (i + 1) * a.length / max));
            double acc = maxHold ? -1e9 : 0;
            int c = 0;
            for (int k = s; k < e; k++) {
                if (Float.isNaN(a[k])) {
                    continue;
                }
                acc = maxHold ? Math.max(acc, a[k]) : acc + a[k];
                c++;
            }
            o[i] = c == 0 ? 0 : (float) (maxHold ? acc : acc / c);
        }
        return o;
    }
}
