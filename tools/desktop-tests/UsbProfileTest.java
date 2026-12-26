package com.aura.player;

import java.io.ByteArrayOutputStream;

/** javac -d /tmp/pt app/src/main/java/com/aura/player/UsbProfile.java tools/desktop-tests/UsbProfileTest.java && java -cp /tmp/pt com.aura.player.UsbProfileTest */
public class UsbProfileTest {
    static final ByteArrayOutputStream o = new ByteArrayOutputStream();

    static void d(int... b) {
        o.write(b.length + 1);
        for (int x : b) {
            o.write(x);
        }
    }

    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
        System.out.println("ok " + what);
    }

    public static void main(String[] args) {
        // synthetic UAC2: clock 41, input terminal 1, feature unit 2; 16-bit and 24-bit async settings with feedback
        d(4, 0, 0, 0, 1, 1, 0x20, 0);
        d(0x24, 0x0A, 41, 3, 7, 0, 0);
        d(0x24, 0x02, 1, 1, 1, 0, 41, 2, 3, 0, 0, 0, 0, 0, 0);
        d(0x24, 0x06, 2, 1, 0x0F, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        for (int alt = 1; alt <= 2; alt++) {
            d(4, 1, alt, 2, 1, 2, 0x20, 0);
            d(0x24, 1, 1, 0, 1, 1, 0, 0, 0, 2, 3, 0, 0, 0, 0);
            d(0x24, 2, 1, alt == 1 ? 2 : 3, alt == 1 ? 16 : 24);
            d(5, 0x01, 0x05, 0x00, 0x01, 1);
            d(5, 0x81, 0x11, 4, 0, 4);
        }
        byte[] uac2 = o.toByteArray();
        UsbProfile p = UsbProfile.parse(uac2);
        UsbProfile.Alt a = p.pick(44100, 2);
        check(a != null && a.uac == 2 && a.alt == 2 && a.bits == 24 && a.fbEp == 0x81 && a.sync == 1, "UAC2 picks 24-bit async with feedback");
        check(p.clock(a)[0] == 41 && p.clock(a)[1] == -1, "UAC2 clock source");
        check(p.volume(a)[0] == 2 && p.volume(a)[1] == 0, "UAC2 master volume");
        o.reset();
        d(4, 0, 0, 0, 1, 1, 0, 0);
        d(0x24, 0x02, 1, 1, 1, 0, 2, 3, 0, 0, 0);
        d(0x24, 0x06, 2, 1, 1, 0, 3, 3, 0);
        d(4, 1, 1, 1, 1, 2, 0, 0);
        d(0x24, 1, 1, 1, 1, 0);
        d(0x24, 2, 1, 2, 2, 16, 2, 0x44, 0xAC, 0, 0x80, 0xBB, 0);
        d(5, 0x01, 0x09, 0xC0, 0, 1, 0, 0);
        p = UsbProfile.parse(o.toByteArray());
        a = p.pick(44100, 2);
        check(a != null && a.uac == 1 && a.sync == 2 && a.fbEp == 0, "UAC1 adaptive");
        check(p.pick(96000, 2) == null, "UAC1 unlisted rate rejected");
        check(p.volume(a).length == 3, "UAC1 per-channel volume");
        java.util.Random r = new java.util.Random(1);
        for (int k = 0; k < 20000; k++) {
            byte[] bad = uac2.clone();
            for (int j = 0; j < 6; j++) {
                bad[r.nextInt(bad.length)] = (byte) r.nextInt();
            }
            UsbProfile q = UsbProfile.parse(java.util.Arrays.copyOf(bad, r.nextInt(bad.length + 1)));
            UsbProfile.Alt x = q.pick(48000, 2);
            if (x != null) {
                q.clock(x);
                q.volume(x);
            }
        }
        check(true, "20000 malformed inputs, no crash");
    }
}
