package com.aura.player;

/** 10.9: Drift.compute against synthetic timestamp series with a known clock offset and jitter. Needs the compiled tree + android.jar on the class path. */
public class DriftTest {
    static int fail = 0, ok = 0;

    static void check(boolean c, String m) {
        if (c) {
            ok++;
        } else {
            fail++;
            System.out.println("FAIL: " + m);
        }
    }

    static void feed(double ppm, double jitterFrames, int rate, int seconds, long seed) {
        Drift.resetAll();
        java.util.Random r = new java.util.Random(seed);
        double slope = rate * (1.0 + ppm * 1e-6);
        int n = seconds * 4;
        for (int i = 0; i < n; i++) {
            double x = i * 0.25;
            double frames = slope * x + jitterFrames * r.nextGaussian();
            double y = frames - rate * x;          // the same transform tick() applies
            Drift.wx[Drift.wp] = x;
            Drift.wy[Drift.wp] = y;
            Drift.wp = (Drift.wp + 1) % Drift.WIN;
            if (Drift.wn < Drift.WIN) {
                Drift.wn++;
            }
            Drift.sn += 1;
            Drift.sx += x;
            Drift.sy += y;
            Drift.sxx += x * x;
            Drift.sxy += x * y;
            Drift.syy += y * y;
            Drift.lastX = x;
            Drift.compute(rate);
        }
    }

    public static void main(String[] a) {
        feed(+23.0, 0.0, 48000, 90, 1);
        check(Math.abs(Drift.ppmWin - 23.0) < 0.05, "window ppm +23: " + Drift.ppmWin);
        check(Math.abs(Drift.ppmSess - 23.0) < 0.05, "session ppm +23: " + Drift.ppmSess);
        check(Drift.jitUs < 0.01, "no jitter: " + Drift.jitUs);
        feed(-41.5, 0.0, 44100, 300, 2);
        check(Math.abs(Drift.ppmWin + 41.5) < 0.05 && Math.abs(Drift.ppmSess + 41.5) < 0.05, "ppm -41.5: " + Drift.ppmWin + " / " + Drift.ppmSess);
        feed(8.0, 20.0, 96000, 120, 3);    // 20 frames of timestamp noise = 208 us
        check(Math.abs(Drift.jitUs - 208.3) < 25.0, "jitter about 208 us: " + Drift.jitUs);
        check(Math.abs(Drift.ppmWin - 8.0) < 8.0, "ppm survives noise: " + Drift.ppmWin);
        feed(0.0, 0.0, 192000, 40, 4);
        check(Math.abs(Drift.ppmWin) < 0.05, "zero drift: " + Drift.ppmWin);
        check(Drift.level() == 1, "level stable " + Drift.level());
        feed(400.0, 0.0, 48000, 40, 5);
        check(Drift.level() == 3, "level high " + Drift.level());
        feed(5.0, 0.0, 48000, 4, 6);
        check(Double.isNaN(Drift.ppmWin), "no reading before 8 s");
        System.out.println(fail == 0 ? "ALL DRIFT TESTS PASSED (" + ok + " checks)" : fail + " FAILED, " + ok + " passed");
        if (fail != 0) {
            System.exit(1);
        }
    }
}
