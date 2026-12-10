package com.aura.player;

import java.util.ArrayList;
import java.util.Locale;

/**
 * 10.9 USB audio descriptor parser (pure Java, desktop-tested by tools/desktop-tests/UsbDescTest.java).
 * Reads the raw configuration descriptors that Android returns for a device and builds a structured model of UAC1 / UAC2 devices: audio control
 * topology (terminals, clock sources / selectors / multipliers, feature units), every streaming alternate setting (format, channels, subslot size,
 * bit resolution, rates, native-DSD flag) and its endpoints (transfer and synchronisation type, packet size, interval, feedback).
 * It only reads. Nothing here sends a request to the device, so a playing stream cannot be disturbed.
 */
final class UsbDesc {
    int bcdUsb, uac, devClass, maxPower;
    boolean haveDevice;
    final ArrayList<Term> terms = new ArrayList<Term>();
    final ArrayList<Clock> clocks = new ArrayList<Clock>();
    final ArrayList<Feat> feats = new ArrayList<Feat>();
    final ArrayList<Alt> alts = new ArrayList<Alt>();
    final ArrayList<String> warnings = new ArrayList<String>();
    int rawLen;

    static final class Term {
        int id, type, chans, clock, source;
        boolean input;
    }

    static final class Clock {
        int id, kind;        // kind: 0 source, 1 selector, 2 multiplier
        int attrs, controls;
        int[] pins = new int[0];
    }

    static final class Feat {
        int id, source;
        boolean mute, volume, autoGain;
        boolean volumeProgrammable;
    }

    static final class Ep {
        int addr, attrs, maxPacket, interval, mult;
        boolean in() {
            return (addr & 0x80) != 0;
        }

        int transfer() {
            return attrs & 3;
        }

        int sync() {
            return (attrs >> 2) & 3;
        }

        int usage() {
            return (attrs >> 4) & 3;
        }

        int packet() {
            return maxPacket * mult;
        }
    }

    static final class Alt {
        int iface, alt, endpoints, uac;
        int formatTag, chans, slot, bits, link;
        long bmFormats;
        boolean haveFormat;
        String rates = "";
        int maxRateListed;
        final ArrayList<Ep> eps = new ArrayList<Ep>();

        boolean isOutput() {
            for (Ep e : eps) {
                if (!e.in() && e.transfer() == 1 && e.usage() != 1) {
                    return true;
                }
            }
            return false;
        }

        boolean isDsdNative() {
            return uac == 2 && (bmFormats & 0x80000000L) != 0;
        }

        boolean isFloat() {
            return uac == 2 ? (bmFormats & 4) != 0 : formatTag == 3;
        }

        boolean isPcm() {
            return uac == 2 ? (bmFormats & 1) != 0 : formatTag == 1;
        }

        Ep dataEp() {
            for (Ep e : eps) {
                if (e.transfer() == 1 && e.usage() != 1) {
                    return e;
                }
            }
            return null;
        }

        Ep feedbackEp() {
            for (Ep e : eps) {
                if (e.transfer() == 1 && e.usage() == 1) {
                    return e;
                }
            }
            return null;
        }

        /** Bandwidth ceiling in Hz for this alt: what the endpoint's packet size and interval can carry (high-speed timing for UAC2, full-speed for UAC1). */
        double ceilingHz() {
            Ep e = dataEp();
            if (e == null || chans <= 0 || slot <= 0) {
                return 0;
            }
            double perSec = uac == 2 ? 8000.0 : 1000.0;
            perSec /= Math.pow(2.0, Math.max(0, e.interval - 1));
            return e.packet() * perSec / (chans * slot);
        }
    }

    static int u8(byte[] b, int i) {
        return i >= 0 && i < b.length ? b[i] & 255 : 0;
    }

    static int u16(byte[] b, int i) {
        return u8(b, i) | (u8(b, i + 1) << 8);
    }

    static int u24(byte[] b, int i) {
        return u8(b, i) | (u8(b, i + 1) << 8) | (u8(b, i + 2) << 16);
    }

    static UsbDesc parse(byte[] raw) {
        UsbDesc d = new UsbDesc();
        d.rawLen = raw == null ? 0 : raw.length;
        if (raw == null) {
            return d;
        }
        int iface = -1, altn = 0, cls = 0, sub = 0, proto = 0, neps = 0;
        Alt cur = null;
        int i = 0;
        while (i + 2 <= raw.length) {
            int len = u8(raw, i), type = u8(raw, i + 1);
            if (len < 2 || i + len > raw.length) {
                d.warnings.add("descriptor stream ends early at byte " + i + " (length " + len + ")");
                break;
            }
            if (type == 1 && len >= 18) {
                d.haveDevice = true;
                d.bcdUsb = u16(raw, i + 2);
                d.devClass = u8(raw, i + 4);
            } else if (type == 2 && len >= 9) {
                d.maxPower = u8(raw, i + 8) * 2;
            } else if (type == 4 && len >= 9) {
                iface = u8(raw, i + 2);
                altn = u8(raw, i + 3);
                neps = u8(raw, i + 4);
                cls = u8(raw, i + 5);
                sub = u8(raw, i + 6);
                proto = u8(raw, i + 7);
                cur = null;
                if (cls == 1 && sub == 2) {
                    cur = new Alt();
                    cur.iface = iface;
                    cur.alt = altn;
                    cur.endpoints = neps;
                    cur.uac = proto == 0x20 ? 2 : d.uac == 2 ? 2 : 1;
                    if (neps > 0) {
                        d.alts.add(cur);   // alt 0 has no endpoints (idle): not listed
                    }
                }
            } else if (type == 0x24 && cls == 1) {
                int st = u8(raw, i + 2);
                if (sub == 1) {
                    d.audioControl(raw, i, len, st, proto);
                } else if (sub == 2 && cur != null) {
                    d.audioStreaming(raw, i, len, st, proto, cur);
                }
            } else if (type == 5 && len >= 7 && cur != null) {
                Ep e = new Ep();
                e.addr = u8(raw, i + 2);
                e.attrs = u8(raw, i + 3);
                int w = u16(raw, i + 4);
                e.maxPacket = w & 0x7ff;
                e.mult = 1 + ((w >> 11) & 3);
                e.interval = u8(raw, i + 6);
                cur.eps.add(e);
            }
            i += len;
        }
        // rate list / flags for UAC1 are filled in parsing; mark alts that carry no format descriptor
        for (Alt a : d.alts) {
            if (!a.haveFormat) {
                d.warnings.add("interface " + a.iface + " alt " + a.alt + " has no format descriptor");
            }
        }
        return d;
    }

    private void audioControl(byte[] r, int i, int len, int st, int proto) {
        boolean v2 = proto == 0x20 || uac == 2;
        if (st == 1) {
            int bcd = u16(r, i + 3);
            uac = bcd >= 0x0200 ? 2 : 1;
            v2 = uac == 2;
        } else if (st == 2 && len >= 8) {
            Term t = new Term();
            t.input = true;
            t.id = u8(r, i + 3);
            t.type = u16(r, i + 4);
            if (v2) {
                t.clock = u8(r, i + 7);
                t.chans = u8(r, i + 8);
            } else {
                t.chans = u8(r, i + 7);
            }
            terms.add(t);
        } else if (st == 3 && len >= 8) {
            Term t = new Term();
            t.id = u8(r, i + 3);
            t.type = u16(r, i + 4);
            t.source = u8(r, i + 7);
            if (v2) {
                t.clock = u8(r, i + 8);
            }
            terms.add(t);
        } else if (st == 6 && len >= 7) {
            Feat f = new Feat();
            f.id = u8(r, i + 3);
            f.source = u8(r, i + 4);
            if (v2) {
                // 4 bytes per channel, 2 bits per control: mute bits 0-1, volume bits 2-3 (3 = host programmable)
                for (int o = i + 5; o + 4 <= i + len - 1; o += 4) {
                    long c = (long) u8(r, o) | ((long) u8(r, o + 1) << 8) | ((long) u8(r, o + 2) << 16) | ((long) u8(r, o + 3) << 24);
                    if ((c & 3) == 3) {
                        f.mute = true;
                    }
                    if (((c >> 2) & 3) == 3) {
                        f.volume = true;
                        f.volumeProgrammable = true;
                    } else if (((c >> 2) & 3) == 1) {
                        f.volume = true;
                    }
                }
            } else {
                int cs = Math.max(1, u8(r, i + 5));
                for (int o = i + 6; o + cs <= i + len - 1; o += cs) {
                    int c = u8(r, o);
                    if ((c & 1) != 0) {
                        f.mute = true;
                    }
                    if ((c & 2) != 0) {
                        f.volume = true;
                        f.volumeProgrammable = true;
                    }
                }
            }
            feats.add(f);
        } else if (v2 && st == 0x0A && len >= 8) {
            Clock c = new Clock();
            c.kind = 0;
            c.id = u8(r, i + 3);
            c.attrs = u8(r, i + 4);
            c.controls = u8(r, i + 5);
            clocks.add(c);
        } else if (v2 && st == 0x0B && len >= 7) {
            Clock c = new Clock();
            c.kind = 1;
            c.id = u8(r, i + 3);
            int n = u8(r, i + 4);
            c.pins = new int[Math.max(0, Math.min(n, len - 7))];
            for (int k = 0; k < c.pins.length; k++) {
                c.pins[k] = u8(r, i + 5 + k);
            }
            clocks.add(c);
        } else if (v2 && st == 0x0C && len >= 7) {
            Clock c = new Clock();
            c.kind = 2;
            c.id = u8(r, i + 3);
            c.pins = new int[]{u8(r, i + 4)};
            clocks.add(c);
        }
    }

    private void audioStreaming(byte[] r, int i, int len, int st, int proto, Alt a) {
        boolean v2 = a.uac == 2;
        if (st == 1) {
            a.link = u8(r, i + 3);
            if (v2) {
                a.bmFormats = (long) u8(r, i + 6) | ((long) u8(r, i + 7) << 8) | ((long) u8(r, i + 8) << 16) | ((long) u8(r, i + 9) << 24);
                a.chans = u8(r, i + 10);
            } else {
                a.formatTag = u16(r, i + 5);
            }
        } else if (st == 2) {
            a.haveFormat = true;
            if (v2) {
                a.slot = u8(r, i + 4);
                a.bits = u8(r, i + 5);
            } else {
                a.chans = u8(r, i + 4);
                a.slot = u8(r, i + 5);
                a.bits = u8(r, i + 6);
                int n = u8(r, i + 7);
                StringBuilder f = new StringBuilder();
                if (n == 0) {
                    a.maxRateListed = u24(r, i + 11);
                    f.append(u24(r, i + 8)).append("-").append(u24(r, i + 11)).append(" Hz continuous");
                } else {
                    for (int k = 0; k < n && i + 8 + 3 * k + 3 <= i + len; k++) {
                        int hz = u24(r, i + 8 + 3 * k);
                        a.maxRateListed = Math.max(a.maxRateListed, hz);
                        f.append(k > 0 ? ", " : "").append(hz);
                    }
                }
                a.rates = f.toString();
            }
        }
    }

    // ------------------------------------------------------------------ names and text
    static String termName(int t) {
        switch (t) {
            case 0x0101: return "USB streaming";
            case 0x0201: return "microphone";
            case 0x0301: return "speaker";
            case 0x0302: return "headphones";
            case 0x0303: return "head-mounted display audio";
            case 0x0304: return "desktop speaker";
            case 0x0305: return "room speaker";
            case 0x0306: return "communication speaker";
            case 0x0307: return "LFE speaker";
            case 0x0601: return "analog connector";
            case 0x0602: return "digital audio interface";
            case 0x0603: return "line connector";
            case 0x0604: return "legacy audio connector";
            case 0x0605: return "S/PDIF interface";
            case 0x0701: return "embedded processor";
            default: return String.format(Locale.US, "type 0x%04X", t);
        }
    }

    static String syncName(int s) {
        return s == 0 ? "no synchronisation" : s == 1 ? "asynchronous" : s == 2 ? "adaptive" : "synchronous";
    }

    String clockText(Clock c) {
        if (c.kind == 1) {
            StringBuilder sb = new StringBuilder("selector " + c.id + " picks between clock");
            for (int p : c.pins) {
                sb.append(" ").append(p);
            }
            return sb.toString();
        }
        if (c.kind == 2) {
            return "multiplier " + c.id + " (from clock " + (c.pins.length > 0 ? c.pins[0] : 0) + ")";
        }
        int t = c.attrs & 3;
        String kind = t == 0 ? "EXTERNAL clock (follows an outside source)" : t == 1 ? "internal, FIXED frequency (a crystal)" : t == 2 ? "internal, variable" : "internal, programmable";
        String sof = (c.attrs & 4) != 0 ? ", synchronised to the USB frame clock" : "";
        int freqCtl = c.controls & 3, validity = (c.controls >> 2) & 3;
        return "source " + c.id + ": " + kind + sof + "; frequency control " + (freqCtl == 3 ? "host-programmable" : freqCtl == 1 ? "read-only" : "none") + ", validity " + (validity != 0 ? "reported" : "not reported");
    }

    String altLine(Alt a) {
        StringBuilder sb = new StringBuilder();
        sb.append("if ").append(a.iface).append(" alt ").append(a.alt).append(a.isOutput() ? " OUT  " : " IN   ");
        sb.append(a.chans).append(" ch, ");
        if (a.isDsdNative()) {
            sb.append("native DSD (raw) data, ");
        }
        sb.append(a.isFloat() ? "float " : a.isPcm() ? "PCM " : "format 0x" + Long.toHexString(a.uac == 2 ? a.bmFormats : a.formatTag) + " ");
        sb.append(a.bits).append(" of ").append(a.slot * 8).append(" bit");
        if (a.uac == 1 && a.rates.length() > 0) {
            sb.append(", ").append(a.rates);
        }
        Ep e = a.dataEp();
        if (e != null) {
            sb.append("\n      endpoint 0x").append(Integer.toHexString(e.addr)).append(" ").append(syncName(e.sync())).append(", packet ").append(e.packet()).append(" B, interval ").append(e.interval);
            double c = a.ceilingHz();
            if (c > 0) {
                sb.append(", bandwidth ceiling ").append(c >= 1e6 ? String.format(Locale.US, "%.2f MHz", c / 1e6) : String.format(Locale.US, "%.0f kHz", c / 1e3));
            }
        }
        Ep fb = a.feedbackEp();
        if (fb != null) {
            sb.append("\n      feedback endpoint 0x").append(Integer.toHexString(fb.addr));
        }
        return sb.toString();
    }

    /** Capability summary: the facts an audiophile asks about, each derived from descriptors only. */
    ArrayList<String> summary() {
        ArrayList<String> o = new ArrayList<String>();
        o.add("USB audio class " + (uac == 0 ? "not found" : uac == 2 ? "2.0 (high-speed class driver, 32-bit slots, clock sources)" : "1.0 (full-speed class driver)") + (haveDevice ? String.format(Locale.US, ", USB %x.%02x", bcdUsb >> 8, bcdUsb & 0xff) : ""));
        int maxBits = 0, maxSlot = 0, maxCh = 0, outAlts = 0;
        boolean async = false, adaptive = false, sync = false, fb = false, flt = false, dsd = false;
        double ceil = 0;
        int maxListed = 0;
        for (Alt a : alts) {
            if (!a.isOutput()) {
                continue;
            }
            outAlts++;
            maxBits = Math.max(maxBits, a.bits);
            maxSlot = Math.max(maxSlot, a.slot * 8);
            maxCh = Math.max(maxCh, a.chans);
            ceil = Math.max(ceil, a.ceilingHz());
            maxListed = Math.max(maxListed, a.maxRateListed);
            flt |= a.isFloat();
            dsd |= a.isDsdNative();
            Ep e = a.dataEp();
            if (e != null) {
                async |= e.sync() == 1;
                adaptive |= e.sync() == 2;
                sync |= e.sync() == 3;
            }
            fb |= a.feedbackEp() != null;
        }
        o.add(outAlts + " playback alternate setting(s)");
        if (outAlts > 0) {
            o.add("deepest PCM format: " + maxBits + "-bit samples in " + maxSlot + "-bit slots, up to " + maxCh + " channels");
            o.add("transfer: " + (async ? "ASYNCHRONOUS (the DAC's own clock rules; best for jitter)" : adaptive ? "adaptive (DAC follows the host clock)" : sync ? "synchronous" : "unknown") + (fb ? ", with a feedback endpoint" : (async ? ", but no feedback endpoint was found (unusual)" : "")));
            if (uac == 1 && maxListed > 0) {
                o.add("highest listed sample rate: " + maxListed + " Hz");
            } else if (uac == 2) {
                o.add("sample rates: not stored in UAC2 descriptors (the DAC reports them through its clock control). Android's own list is shown below.");
            }
            o.add("endpoint bandwidth ceiling: about " + (ceil >= 1e6 ? String.format(Locale.US, "%.2f MHz", ceil / 1e6) : String.format(Locale.US, "%.0f kHz", ceil / 1e3)) + " per channel set at the deepest format");
            o.add(flt ? "accepts 32-bit float data" : "no float format (integer PCM only)");
            o.add(dsd ? "advertises NATIVE DSD (raw data) alternate settings; Android's audio stack plays DSD as DoP instead" : "no native DSD alternate setting (DSD works as DoP inside PCM)");
        }
        boolean vol = false, mute = false;
        for (Feat f : feats) {
            vol |= f.volumeProgrammable;
            mute |= f.mute;
        }
        o.add("hardware volume control: " + (vol ? "yes (host programmable)" : feats.isEmpty() ? "no feature unit" : "no") + ", mute: " + (mute ? "yes" : "no"));
        int fixed = 0, ext = 0;
        for (Clock c : clocks) {
            if (c.kind == 0) {
                if ((c.attrs & 3) == 1) {
                    fixed++;
                } else if ((c.attrs & 3) == 0) {
                    ext++;
                }
            }
        }
        if (!clocks.isEmpty()) {
            o.add("clock: " + clocks.size() + " entit" + (clocks.size() == 1 ? "y" : "ies") + ", " + fixed + " internal fixed crystal(s), " + ext + " external");
        }
        return o;
    }

    String fullText() {
        StringBuilder sb = new StringBuilder();
        for (String s : summary()) {
            sb.append(s).append("\n");
        }
        sb.append("\nTERMINALS\n");
        for (Term t : terms) {
            sb.append(t.input ? "  input  " : "  output ").append(t.id).append(": ").append(termName(t.type));
            if (t.input && t.chans > 0) {
                sb.append(", ").append(t.chans).append(" ch");
            }
            if (!t.input) {
                sb.append(", fed by ").append(t.source);
            }
            if (t.clock != 0) {
                sb.append(", clock ").append(t.clock);
            }
            sb.append("\n");
        }
        sb.append("\nCLOCKS\n");
        for (Clock c : clocks) {
            sb.append("  ").append(clockText(c)).append("\n");
        }
        if (clocks.isEmpty()) {
            sb.append("  (UAC1 has no clock entities)\n");
        }
        sb.append("\nSTREAMING ALTERNATE SETTINGS\n");
        for (Alt a : alts) {
            sb.append("  ").append(altLine(a)).append("\n");
        }
        for (String w : warnings) {
            sb.append("\nNOTE: ").append(w);
        }
        return sb.toString();
    }
}
