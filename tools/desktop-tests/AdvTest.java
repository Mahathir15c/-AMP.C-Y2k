package com.aura.player;

/** 10.9: checks Adv (whole-file spectrum / stereo analysis) against signals whose answer is known. Run: javac -d out Adv.java AdvTest.java && java -cp out com.aura.player.AdvTest */
public class AdvTest {
    static int fail = 0, ok = 0;

    static void check(boolean c, String m) {
        if (c) {
            ok++;
        } else {
            fail++;
            System.out.println("FAIL: " + m);
        }
    }

    static Adv run(int rate, int secs, double fl, double al, double fr, double ar, double phaseR, double noise) {
        Adv a = new Adv(rate, 2, (long) rate * secs);
        java.util.Random rnd = new java.util.Random(1);
        int n = rate * secs;
        float[] b = new float[4096 * 2];
        int i = 0;
        while (i < n) {
            int c = Math.min(4096, n - i);
            for (int k = 0; k < c; k++) {
                double t = (i + k) / (double) rate;
                b[2 * k] = (float) (al * Math.sin(2 * Math.PI * fl * t) + noise * rnd.nextGaussian());
                b[2 * k + 1] = (float) (ar * Math.sin(2 * Math.PI * fr * t + phaseR) + noise * rnd.nextGaussian());
            }
            a.add(b, c);
            i += c;
        }
        a.finish();
        return a;
    }

    static int peakBin(float[] db) {
        int p = 1;
        for (int k = 2; k < db.length; k++) {
            if (db[k] > db[p]) {
                p = k;
            }
        }
        return p;
    }

    public static void main(String[] x) {
        // 1: 1 kHz at -6 dBFS in L, 3 kHz at -12 dBFS in R
        Adv a = run(48000, 20, 1000, 0.5, 3000, 0.25, 0, 0);
        double f = Adv.binHz(peakBin(a.dbL), 48000), g = Adv.binHz(peakBin(a.dbR), 48000);
        check(Math.abs(f - 1000) < 6, "L peak frequency " + f);
        check(Math.abs(g - 3000) < 6, "R peak frequency " + g);
        // a bin-centred tone reads its true level; allow +-1.5 dB for scalloping
        float lv = a.dbL[peakBin(a.dbL)];
        check(Math.abs(lv - (-6.02)) < 1.5, "L level " + lv);
        float rv = a.dbR[peakBin(a.dbR)];
        check(Math.abs(rv - (-12.04)) < 1.5, "R level " + rv);
        check(Math.abs(a.peakDb[0] - (-6.02)) < 0.05, "sample peak L " + a.peakDb[0]);
        check(Math.abs(a.rmsDb[0] - (-9.03)) < 0.1, "rms L " + a.rmsDb[0]);
        check(a.nwin > 100, "windows " + a.nwin);
        check(a.ncols > 50 && a.ncols <= Adv.MAXC, "columns " + a.ncols);
        // spectrogram row of the 1 kHz tone is bright, an empty row is dark
        int row = (int) (1000.0 / 48000 * Adv.N) / Adv.GROUP;
        int v = a.cols[a.ncols / 2][row] & 255, dark = a.cols[a.ncols / 2][row + 200] & 255;
        check(v > 180 && dark < 40, "spectrogram contrast " + v + " / " + dark);
        // 2: identical channels: corr 1, side energy ~0, coherence ~1 at the tone
        Adv b = run(44100, 10, 1000, 0.5, 1000, 0.5, 0, 0);
        check(b.corrMean > 0.999, "mono corr " + b.corrMean);
        check(b.widthPct < 0.01, "mono width " + b.widthPct);
        check(b.coh[(int) (1000.0 * Adv.N / 44100)] > 0.99, "coherence at tone " + b.coh[(int) (1000.0 * Adv.N / 44100)]);
        // 3: anti-phase: corr -1, mono loss very large
        Adv c = run(44100, 10, 1000, 0.5, 1000, 0.5, Math.PI, 0);
        check(c.corrMean < -0.999, "antiphase corr " + c.corrMean);
        check(c.negPct > 99, "antiphase negative percentage " + c.negPct);
        check(c.monoLossDb < -40, "antiphase mono loss " + c.monoLossDb);
        // 4: noise only: flat-ish spectrum, flatness high; tone: flatness low
        Adv d = run(44100, 10, 1000, 0.0, 1000, 0.0, 0, 0.1);
        Adv e = run(44100, 10, 1000, 0.5, 1000, 0.5, 0, 0.0001);
        check(d.flatness > 0.7, "noise flatness " + d.flatness);
        check(e.flatness < 0.05, "tone flatness " + e.flatness);
        check(Math.abs(e.centroid - 1000) < 40, "centroid " + e.centroid);
        // 5: long file triggers column merging, keeps the bound, and stays time-consistent
        Adv l = run(8000, 3000, 440, 0.3, 440, 0.3, 0, 0);
        check(l.ncols <= Adv.MAXC && l.step > 1, "merged columns " + l.ncols + " step " + l.step);
        check(Math.abs(l.colSeconds() * l.ncols - l.duration()) < l.colSeconds() * 2, "column time span");
        // 6: octave distribution: a 1 kHz tone puts nearly all energy in the 1 kHz octave
        int oi = 5;
        check(e.octDb[oi] > -0.5, "1 kHz octave share " + e.octDb[oi]);
        check(e.octDb[2] < -50, "125 Hz octave share " + e.octDb[2]);
        // 7: L/R balance per octave: L 1 kHz at -6, R silent at 1k -> large positive balance
        Adv h = run(44100, 10, 1000, 0.5, 1000, 0.125, 0, 0);
        check(Math.abs(h.octBalance[5] - 12.04) < 0.5, "balance " + h.octBalance[5]);
        System.out.println(fail == 0 ? "ALL ADV TESTS PASSED (" + ok + " checks)" : fail + " FAILED, " + ok + " passed");
        if (fail != 0) {
            System.exit(1);
        }
    }
}
