package com.aura.player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** OG69: USB Audio Class 1/2 playback descriptors, read from the raw bytes. No brand or chipset lists; no Android types. */
final class UsbProfile {
    static final class Alt {
        int iface, alt, control, uac = 1, link, ep, maxPacket, interval, sync, fbEp, channels, subslot, bits;
        boolean pcm;
        int[] rates = new int[0];
        int rateLo, rateHi;

        /** UAC1 only: UAC2 rates are asked from the clock. */
        boolean listsRate(int r) {
            if (rateHi > 0) {
                return r >= rateLo && r <= rateHi;
            }
            for (int x : rates) {
                if (x == r) {
                    return true;
                }
            }
            return false;
        }
    }

    final List<Alt> alts = new ArrayList<>();
    /** entity id -> {subtype, descriptor offset} of the AudioControl interface that owns it (key: interface << 8 | id). */
    private final Map<Integer, int[]> units = new HashMap<>();
    private byte[] d;

    private int u8(int i) {
        return i < d.length ? d[i] & 0xFF : 0;
    }

    private int u24(int i) {
        return u8(i) | u8(i + 1) << 8 | u8(i + 2) << 16;
    }

    static UsbProfile parse(byte[] raw) {
        UsbProfile p = new UsbProfile();
        if (raw != null) {
            p.d = raw;
            p.walk();
        }
        return p;
    }

    private void walk() {
        int cls = 0, sub = 0, iface = 0, control = -1;
        Map<Integer, Integer> versions = new HashMap<>();
        Alt cur = null;
        for (int i = 0; i + 2 <= d.length; ) {
            int len = u8(i), type = u8(i + 1);
            if (len < 2 || i + len > d.length) {
                break;
            }
            if (type == 4 && len >= 9) {
                iface = u8(i + 2);
                cls = u8(i + 5);
                sub = u8(i + 6);
                cur = null;
                if (cls == 1 && sub == 1) {
                    control = iface;
                    versions.put(iface, u8(i + 7) == 0x20 ? 2 : u8(i + 7) == 0x30 ? 3 : 1);
                } else if (cls == 1 && sub == 2 && u8(i + 3) > 0 && control >= 0 && versions.get(control) < 3) {
                    cur = new Alt();
                    cur.iface = iface;
                    cur.alt = u8(i + 3);
                    cur.control = control;
                    cur.uac = versions.get(control);
                    alts.add(cur);
                }
            } else if (type == 0x24 && cls == 1 && sub == 1 && len >= 4) {
                units.put(iface << 8 | u8(i + 3), new int[]{u8(i + 2), i});
            } else if (type == 0x24 && cur != null && len >= 3) {
                int st = u8(i + 2);
                if (st == 1 && cur.uac == 1 && len >= 7) {
                    cur.link = u8(i + 3);
                    cur.pcm = u8(i + 5) == 1 && u8(i + 6) == 0;
                } else if (st == 1 && cur.uac == 2 && len >= 11) {
                    cur.link = u8(i + 3);
                    cur.pcm = (u8(i + 6) & 1) != 0;
                    cur.channels = u8(i + 10);
                } else if (st == 2 && cur.uac == 2 && len >= 6 && u8(i + 3) == 1) {
                    cur.subslot = u8(i + 4);
                    cur.bits = u8(i + 5);
                } else if (st == 2 && cur.uac == 1 && len >= 8 && u8(i + 3) == 1) {
                    cur.channels = u8(i + 4);
                    cur.subslot = u8(i + 5);
                    cur.bits = u8(i + 6);
                    int n = u8(i + 7);
                    if (n == 0 && len >= 14) {
                        cur.rateLo = u24(i + 8);
                        cur.rateHi = u24(i + 11);
                    } else {
                        cur.rates = new int[Math.min(n, (len - 8) / 3)];
                        for (int k = 0; k < cur.rates.length; k++) {
                            cur.rates[k] = u24(i + 8 + 3 * k);
                        }
                    }
                }
            } else if (type == 5 && cur != null && len >= 7) {
                int address = u8(i + 2), attr = u8(i + 3);
                if ((attr & 3) == 1) {
                    boolean in = (address & 0x80) != 0;
                    int usage = attr >> 4 & 3;
                    if (!in) {
                        cur.ep = address;
                        cur.sync = attr >> 2 & 3;
                        cur.maxPacket = u8(i + 4) | u8(i + 5) << 8;
                        cur.interval = u8(i + 6);
                    } else if (usage == 1 || (usage == 0 && (u8(i + 4) | u8(i + 5) << 8) <= 4)) {
                        cur.fbEp = address;
                    }
                }
            }
            i += len;
        }
    }

    /** Stereo (or wider) PCM setting with the most bits; fewest extra channels first. UAC1 settings must list the rate. */
    Alt pick(int rate, int channels) {
        Alt best = null;
        for (Alt a : alts) {
            if (!a.pcm || a.ep == 0 || a.channels < Math.max(2, channels) || a.subslot < 2 || a.subslot > 4
                    || (a.uac == 1 && !a.listsRate(rate))) {
                continue;
            }
            if (best == null || a.channels < best.channels || (a.channels == best.channels
                    && (a.bits > best.bits || (a.bits == best.bits && a.subslot > best.subslot)))) {
                best = a;
            }
        }
        return best;
    }

    private int[] unit(Alt a, int id) {
        return units.get(a.control << 8 | id);
    }

    /** UAC2: clock entity behind the alt's terminal: {clock source id, selector id or -1}; null if not found. */
    int[] clock(Alt a) {
        int[] t = unit(a, a.link);
        if (t == null || t[0] != 2) {
            return null;
        }
        int id = u8(t[1] + 7), selector = -1;
        for (int hop = 0; hop < 4; hop++) {
            int[] c = unit(a, id);
            if (c == null) {
                return null;
            }
            if (c[0] == 0x0A) {
                return new int[]{id, selector};
            }
            if (c[0] == 0x0B) {                 // selector: first pin (the device's current choice is read by the caller)
                selector = id;
                id = u8(c[1] + 5);
            } else if (c[0] == 0x0C) {          // multiplier
                id = u8(c[1] + 4);
            } else {
                return null;
            }
        }
        return null;
    }

    /** Feature unit fed by the streaming terminal: {unit id, channel numbers with a settable volume...}; null if none. */
    int[] volume(Alt a) {
        for (Map.Entry<Integer, int[]> e : units.entrySet()) {
            int[] u = e.getValue();
            if (e.getKey() >> 8 != a.control || u[0] != 6 || u8(u[1] + 4) != a.link) {
                continue;
            }
            int at = u[1], len = u8(at);
            int size = a.uac == 2 ? 4 : u8(at + 5), from = a.uac == 2 ? 5 : 6;
            if (size < 1) {
                continue;
            }
            List<Integer> ch = new ArrayList<>();
            for (int c = 0; from + (c + 1) * size <= len - 1 && c <= 8; c++) {
                int bits = u8(at + from + c * size);
                if (a.uac == 2 ? (bits >> 2 & 3) == 3 : (bits & 2) != 0) {
                    ch.add(c);
                }
            }
            if (ch.isEmpty()) {
                continue;
            }
            if (ch.get(0) == 0) {
                return new int[]{e.getKey() & 0xFF, 0};
            }
            int[] r = new int[ch.size() + 1];
            r[0] = e.getKey() & 0xFF;
            for (int k = 0; k < ch.size(); k++) {
                r[k + 1] = ch.get(k);
            }
            return r;
        }
        return null;
    }
}
