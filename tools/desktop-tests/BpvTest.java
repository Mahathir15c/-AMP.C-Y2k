package com.aura.player;

/** 10.9: Bpv.scan (float to integer grid check) with signals whose answer is known. Needs the compiled tree + android.jar on the class path. */
public class BpvTest {
    static int fail = 0, ok = 0;

    static void check(boolean c, String m) {
        if (c) {
            ok++;
        } else {
            fail++;
            System.out.println("FAIL: " + m);
        }
    }

    public static void main(String[] x) {
        Engine.Out o = new Engine.Out();
        float[] a = new float[10000];
        java.util.Random r = new java.util.Random(7);
        // 16-bit source values decoded to float, written to a 16-bit stream: exact
        for (int i = 0; i < a.length; i++) {
            a[i] = (r.nextInt(65536) - 32768) / 32768.0f;
        }
        Bpv.scanOut = null;
        Bpv.scan(o, a, 2);
        check(Bpv.scanSamples == 10000 && Bpv.scanOff == 0, "16 to 16 exact: off " + Bpv.scanOff);
        // the same values into a 24-bit stream: still exact (24-bit grid is finer)
        Bpv.scan(o, a, 3);
        check(Bpv.scanOff == 0, "16 to 24 exact");
        // 24-bit source into a 16-bit stream: requantised, must be reported
        for (int i = 0; i < a.length; i++) {
            a[i] = (r.nextInt(1 << 24) - (1 << 23)) / 8388608.0f;
        }
        Bpv.reset();
        Bpv.scanOut = o;
        Bpv.scan(o, a, 2);
        check(Bpv.scanOff > 9000, "24 to 16 flagged: " + Bpv.scanOff);
        check(Bpv.scanMaxErrMilli > 400 && Bpv.scanMaxErrMilli <= 500, "max error near 0.5 LSB: " + Bpv.scanMaxErrMilli);
        // 24-bit source into 24-bit and 32-bit streams: exact
        Bpv.reset();
        Bpv.scanOut = o;
        Bpv.scan(o, a, 3);
        check(Bpv.scanOff == 0, "24 to 24 exact: " + Bpv.scanOff);
        Bpv.scan(o, a, 4);
        check(Bpv.scanOff == 0, "24 to 32 exact: " + Bpv.scanOff);
        // full-scale detection
        float[] c = {1.0f, -1.0f, 0.5f, 32767 / 32768.0f};
        Bpv.reset();
        Bpv.scanOut = o;
        Bpv.scan(o, c, 2);
        check(Bpv.scanClip == 3, "clip count " + Bpv.scanClip);
        System.out.println(fail == 0 ? "ALL BPV SCAN TESTS PASSED (" + ok + " checks)" : fail + " FAILED, " + ok + " passed");
        if (fail != 0) {
            System.exit(1);
        }
    }
}
