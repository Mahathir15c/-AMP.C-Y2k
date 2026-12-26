package com.aura.player;

public class BtTest {
    static int n;

    static void eq(Object a, Object b) {
        n++;
        if (!a.equals(b)) {
            throw new AssertionError("check " + n + ": " + a + " != " + b);
        }
    }

    public static void main(String[] args) {
        eq(BtLogic.codecName(4), "LDAC");
        eq(BtLogic.codecName(99), "Vendor codec #99");
        eq(BtLogic.rates(1 | 8), "44.1 / 96 kHz");
        eq(BtLogic.rates(0), "");
        eq(BtLogic.depths(2), "24-bit");
        eq(BtLogic.ldacRate(1000), "990 kbps (quality)");
        eq(BtLogic.ldacRate(0), "");
        BtLogic.Snap s = new BtLogic.Snap();
        s.pxOn = s.geqOn = true;
        s.eq = "1.0,-2.5";
        s.px = "Preamp: -3 dB\nFilter 1: ON PK Fc 100 Hz Gain 2 dB Q 1";
        BtLogic.Snap r = BtLogic.Snap.decode(s.encode());
        eq(r.pxOn, true);
        eq(r.pxLim, false);
        eq(r.geqOn, true);
        eq(r.eq, s.eq);
        eq(r.px, s.px);
        eq(BtLogic.Snap.decode("junk") == null, true);
        eq(BtLogic.Snap.decode(new BtLogic.Snap().encode()).px, "");
        String h = "";
        for (int i = 0; i < 150; i++) {
            h = BtLogic.addHistory(h, i, i % 2 == 0, "A|b\nc", 100);
        }
        eq(BtLogic.history(h).size(), 100);
        eq(BtLogic.history(h).get(0)[0], "149");
        eq(BtLogic.history(h).get(0)[2], "A/b c");
        eq(BtLogic.disconnectsSince(h, 140, "A/b c"), 5);
        System.out.println("ALL BLUETOOTH LOGIC TESTS PASSED (" + n + " checks)");
    }
}
