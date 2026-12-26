package com.aura.player;

public class UsbDescPickTest {
    static byte[] b(int... v) {
        byte[] o = new byte[v.length];
        for (int i = 0; i < v.length; i++) {
            o[i] = (byte) v[i];
        }
        return o;
    }

    static void ok(boolean c, String w) {
        if (!c) {
            throw new AssertionError(w);
        }
    }

    public static void main(String[] args) {
        UsbTone.Alt a = UsbTone.pick(b(
                9, 4, 0, 0, 0, 1, 1, 0, 0,
                9, 4, 1, 0, 0, 1, 2, 0, 0,
                9, 4, 1, 1, 1, 1, 2, 0, 0,
                7, 0x24, 1, 1, 1, 1, 0,
                14, 0x24, 2, 1, 2, 2, 16, 2, 0x44, 0xAC, 0, 0x80, 0xBB, 0,
                9, 5, 0x01, 0x09, 0xC4, 0x00, 1, 0, 0));
        ok(a != null && a.uac == 1 && a.iface == 1 && a.alt == 1 && a.ep == 1 && a.maxPacket == 196 && a.subslot == 2 && a.bits == 16, "UAC1");
        a = UsbTone.pick(b(
                9, 4, 0, 0, 0, 1, 1, 0x20, 0,
                8, 0x24, 0x0A, 41, 3, 7, 0, 0,
                9, 4, 1, 1, 2, 1, 2, 0x20, 0,
                16, 0x24, 1, 1, 0, 1, 1, 0, 0, 0, 2, 3, 0, 0, 0, 0,
                6, 0x24, 2, 1, 4, 24,
                7, 5, 0x01, 0x05, 0x88, 0x01, 1,
                7, 5, 0x81, 0x11, 4, 0, 4));
        ok(a != null && a.uac == 2 && a.clock == 41 && a.ep == 1 && a.maxPacket == 392 && a.subslot == 4 && a.bits == 24, "UAC2");
        ok(UsbTone.pick(b(9, 4, 0, 0, 0, 3, 0, 0, 0)) == null, "not audio");
        ok(UsbTone.pick(b(9, 4, 1, 1, 1, 1, 2, 0, 0, 40, 0x24, 1)) == null, "truncated");
        System.out.println("ALL USB PICK TESTS PASSED");
    }
}
