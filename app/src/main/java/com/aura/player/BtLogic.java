package com.aura.player;

import java.util.ArrayList;
import java.util.List;

/** 12.5: Bluetooth logic without Android types, so it can be tested on a desktop (tools/desktop-tests/BtTest.java). */
final class BtLogic {
    static final String[] CODECS = {"SBC", "AAC", "aptX", "aptX HD", "LDAC", "LC3", "Opus"};

    static String codecName(int type) {
        return type >= 0 && type < CODECS.length ? CODECS[type] : "Vendor codec #" + type;
    }

    static String rates(int mask) {
        String[] n = {"44.1", "48", "88.2", "96", "176.4", "192"};
        String s = bitsOf(mask, n);
        return s.length() == 0 ? "" : s + " kHz";
    }

    static String depths(int mask) {
        String s = bitsOf(mask, new String[]{"16", "24", "32"});
        return s.length() == 0 ? "" : s + "-bit";
    }

    private static String bitsOf(int mask, String[] names) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < names.length; i++) {
            if ((mask & 1 << i) != 0) {
                b.append(b.length() > 0 ? " / " : "").append(names[i]);
            }
        }
        return b.toString();
    }

    /** LDAC's configured quality (codecSpecific1); other values and codecs report no bit rate. */
    static String ldacRate(long v) {
        return v == 1000 ? "990 kbps (quality)" : v == 1001 ? "660 kbps (standard)" : v == 1002 ? "330 kbps (connection)"
                : v == 1003 ? "Adaptive" : "";
    }

    /** The EQ / DSP on-off state and curves that belong to one headphone. */
    static final class Snap {
        boolean pxOn, pxLim, eqOn, fxMaster, geqOn;
        String px = "", eq = "";

        String encode() {
            return (pxOn ? "1" : "0") + (pxLim ? "1" : "0") + (eqOn ? "1" : "0") + (fxMaster ? "1" : "0") + (geqOn ? "1" : "0")
                    + "\u0001" + eq + "\u0001" + px;
        }

        static Snap decode(String s) {
            if (s == null) {
                return null;
            }
            String[] p = s.split("\u0001", 3);
            if (p.length < 3 || p[0].length() < 5) {
                return null;
            }
            Snap n = new Snap();
            n.pxOn = p[0].charAt(0) == '1';
            n.pxLim = p[0].charAt(1) == '1';
            n.eqOn = p[0].charAt(2) == '1';
            n.fxMaster = p[0].charAt(3) == '1';
            n.geqOn = p[0].charAt(4) == '1';
            n.eq = p[1];
            n.px = p[2];
            return n;
        }
    }

    /** History lines are "time|C or D|name", newest first, capped. */
    static String addHistory(String old, long time, boolean connected, String name, int max) {
        StringBuilder b = new StringBuilder(time + "|" + (connected ? "C" : "D") + "|" + name.replace('\n', ' ').replace('|', '/'));
        int n = 1;
        for (String line : old.split("\n")) {
            if (line.length() > 0 && n < max) {
                b.append('\n').append(line);
                n++;
            }
        }
        return b.toString();
    }

    static List<String[]> history(String raw) {
        List<String[]> l = new ArrayList<>();
        for (String line : raw.split("\n")) {
            String[] p = line.split("\\|", 3);
            if (p.length == 3) {
                l.add(p);
            }
        }
        return l;
    }

    static int disconnectsSince(String raw, long since, String name) {
        int n = 0;
        for (String[] p : history(raw)) {
            if (p[1].equals("D") && p[2].equals(name) && Long.parseLong(p[0]) >= since) {
                n++;
            }
        }
        return n;
    }
}
