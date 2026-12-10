package com.aura.player;

import java.io.ByteArrayOutputStream;

/** 10.9: parses hand-built UAC2 and UAC1 descriptor sets whose content is known. Run: javac -d out UsbDesc.java UsbDescTest.java && java -cp out com.aura.player.UsbDescTest */
public class UsbDescTest {
    static int fail = 0, ok = 0;

    static void check(boolean c, String m) {
        if (c) {
            ok++;
        } else {
            fail++;
            System.out.println("FAIL: " + m);
        }
    }

    static void d(ByteArrayOutputStream o, int... v) {
        o.write(v.length + 1);
        for (int x : v) {
            o.write(x);
        }
    }

    public static void main(String[] a) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        // device (18): bLength is added by d(), so give 17 more
        d(o, 1, 0x00, 0x02, 0, 0, 0, 64, 0x34, 0x12, 0x78, 0x56, 0, 1, 1, 2, 3, 1);
        d(o, 2, 0, 0, 2, 1, 0, 0x80, 50);                                   // config, bMaxPower 50 -> 100 mA
        d(o, 4, 0, 0, 0, 1, 1, 0x20, 0);                                    // AC interface, protocol 0x20
        d(o, 0x24, 1, 0x00, 0x02, 8, 0, 0, 0);                              // header UAC2.00
        d(o, 0x24, 0x0A, 5, 0x01, 0x03, 0, 0);                              // clock source 5: internal fixed, freq control programmable
        d(o, 0x24, 2, 1, 0x01, 0x01, 0, 5, 2, 0, 0, 0, 0, 0, 0);            // input terminal 1 USB streaming, 2 ch, clock 5
        d(o, 0x24, 6, 2, 1, 0x0F, 0, 0, 0, 0x0F, 0, 0, 0, 0, 0, 0, 0);      // feature unit: master mute+volume programmable
        d(o, 0x24, 3, 3, 0x03, 0x06, 0, 2, 5, 0, 0);                        // output terminal 3 line connector, from 2
        // AS interface 1 alt 0 (idle, no endpoints)
        d(o, 4, 1, 0, 0, 1, 2, 0x20, 0);
        // alt 1: 24 in 32, 2ch, PCM, async ISO OUT 0x01 with feedback 0x81
        d(o, 4, 1, 1, 2, 1, 2, 0x20, 0);
        d(o, 0x24, 1, 1, 0, 1, 0x01, 0, 0, 0, 2, 3, 0, 0, 0);               // AS_GENERAL bmFormats=1 (PCM), 2 ch
        d(o, 0x24, 2, 1, 4, 24);                                            // FORMAT_TYPE: subslot 4, 24 bits
        d(o, 5, 0x01, 0x05, 0x00, 0x04, 1);                                 // endpoint OUT, iso async (0x05), maxpkt 1024, interval 1
        d(o, 0x25, 1, 0, 0, 0, 0, 0);
        d(o, 5, 0x81, 0x11, 4, 0, 4);                                       // feedback IN, iso usage=1 (0x11)
        // alt 2: native DSD raw bit31, 32 in 32
        d(o, 4, 1, 2, 2, 1, 2, 0x20, 0);
        d(o, 0x24, 1, 1, 0, 1, 0x00, 0x00, 0x00, 0x80, 2, 3, 0, 0, 0);
        d(o, 0x24, 2, 1, 4, 32);
        d(o, 5, 0x01, 0x05, 0x00, 0x04, 1);
        byte[] raw = o.toByteArray();
        UsbDesc u = UsbDesc.parse(raw);
        check(u.uac == 2, "uac " + u.uac);
        check(u.bcdUsb == 0x0200 && u.maxPower == 100, "device/config " + u.bcdUsb + " " + u.maxPower);
        check(u.clocks.size() == 1 && (u.clocks.get(0).attrs & 3) == 1, "clock fixed");
        check(u.clockText(u.clocks.get(0)).contains("FIXED") && u.clockText(u.clocks.get(0)).contains("host-programmable"), u.clockText(u.clocks.get(0)));
        check(u.terms.size() == 2 && u.terms.get(0).type == 0x0101 && u.terms.get(1).type == 0x0603, "terminals " + u.terms.size());
        check(u.feats.size() == 1 && u.feats.get(0).volumeProgrammable && u.feats.get(0).mute, "feature unit");
        check(u.alts.size() == 2, "alts " + u.alts.size());
        UsbDesc.Alt p = u.alts.get(0);
        check(p.isOutput() && p.isPcm() && p.bits == 24 && p.slot == 4 && p.chans == 2, "alt1 format " + u.altLine(p));
        check(p.dataEp() != null && p.dataEp().sync() == 1, "alt1 async");
        check(p.feedbackEp() != null && p.feedbackEp().addr == 0x81, "alt1 feedback");
        check(Math.abs(p.ceilingHz() - 1024.0 * 8000 / 8) < 1, "ceiling " + p.ceilingHz());
        check(u.alts.get(1).isDsdNative() && u.alts.get(1).bits == 32, "alt2 DSD");
        String s = u.fullText();
        check(s.contains("ASYNCHRONOUS") && s.contains("NATIVE DSD") && s.contains("hardware volume control: yes"), "summary text");
        // UAC1: 16-bit 44.1/48 kHz, adaptive
        o.reset();
        d(o, 4, 0, 0, 0, 1, 1, 0, 0);
        d(o, 0x24, 1, 0x00, 0x01, 9, 0, 1, 1);
        d(o, 4, 1, 0, 0, 1, 2, 0, 0);
        d(o, 4, 1, 1, 1, 1, 2, 0, 0);
        d(o, 0x24, 1, 1, 1, 1, 0, 0);                                       // AS_GENERAL: link 1, delay 1, format tag 1 (PCM)
        d(o, 0x24, 2, 1, 2, 2, 16, 2, 0x44, 0xAC, 0, 0x80, 0xBB, 0);        // FORMAT_TYPE I: 2ch, 2 bytes, 16 bit, 2 rates
        d(o, 5, 0x01, 0x09, 0xC8, 0, 1, 0, 0);                              // iso adaptive (0x09), 200 B, interval 1
        UsbDesc v = UsbDesc.parse(o.toByteArray());
        check(v.uac == 1 && v.alts.size() == 1, "uac1 " + v.uac);
        UsbDesc.Alt q = v.alts.get(0);
        check(q.bits == 16 && q.chans == 2 && q.maxRateListed == 48000 && q.rates.equals("44100, 48000"), "uac1 format " + q.rates);
        check(q.dataEp().sync() == 2, "uac1 adaptive");
        check(Math.abs(q.ceilingHz() - 200.0 * 1000 / 4) < 1, "uac1 ceiling " + q.ceilingHz());
        // truncated input must not throw
        byte[] cut = java.util.Arrays.copyOf(raw, raw.length - 3);
        UsbDesc w = UsbDesc.parse(cut);
        check(w.warnings.size() >= 1, "truncation warning");
        check(UsbDesc.parse(null).alts.isEmpty(), "null input");
        System.out.println(fail == 0 ? "ALL USB DESCRIPTOR TESTS PASSED (" + ok + " checks)" : fail + " FAILED, " + ok + " passed");
        if (fail != 0) {
            System.exit(1);
        }
    }
}
