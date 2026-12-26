package com.aura.player;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioMixerAttributes;
import android.media.AudioProfile;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 9.6: DAC Control Center. Everything shown here is read from Android (AudioDeviceInfo, AudioManager, the Oboe stream, UsbManager)
 * or is a request that Android is free to refuse. Each line is tagged:
 * [VERIFIED] read back from Android / the stream, [REQUESTED] Aura asked, the platform decides, [AVAILABLE] the device or Android offers it,
 * [UNKNOWN] Android does not tell Aura. Android has no standard API to change a DAC's digital filter, gain stage or clock, so there are
 * no such controls here and Aura never sends commands to the DAC.
 * Written without lambdas (see the 7.4 note in NOTES.md).
 */
final class Dac {
    private Dac() {
    }

    // ---------------------------------------------------------------- connection log (registered once, from Engine)
    static final ArrayList<String> LOG = new ArrayList<String>();
    static int connects = 0, disconnects = 0;
    static long connectedAt = 0;
    static boolean watching = false;
    static final String ACTION_USB = "com.aura.player.USB_PERMISSION";
    static String usbReport = "";

    static String now() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }

    static void log(String s) {
        LOG.add(now() + "  " + s);
        while (LOG.size() > 12) {
            LOG.remove(0);
        }
    }

    static boolean isUsb(AudioDeviceInfo d) {
        int t = d.getType();
        return d.isSink() && (t == AudioDeviceInfo.TYPE_USB_DEVICE || t == AudioDeviceInfo.TYPE_USB_HEADSET);
    }

    /** Called once by the Engine constructor: records DAC connect / disconnect and (optionally) re-negotiates the stream. */
    static void watch(final Context c, final AudioManager am, final Engine eng) {
        if (watching) {
            return;
        }
        watching = true;
        final Handler h = new Handler(Looper.getMainLooper());
        try {
            AudioDeviceInfo u = eng.usb();
            if (u != null) {
                connectedAt = System.currentTimeMillis();
                log("DAC present at start: " + u.getProductName());
            }
            am.registerAudioDeviceCallback(new AudioDeviceCallback() {
                @Override
                public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
                    if (UsbOut.ignoreNoisy()) {
                        return;   // OG69: our own claim / release, not a plug event
                    }
                    for (AudioDeviceInfo d : added) {
                        if (isUsb(d)) {
                            connects++;
                            connectedAt = System.currentTimeMillis();
                            log("DAC connected: " + d.getProductName());
                            boolean auto = true;
                            try {
                                auto = Main.I == null || Main.I.sp.getBoolean("dac_auto", true);
                            } catch (Throwable t) {
                            }
                            if (auto && eng.cur() != null && !eng.paused && (eng.liveOut == null || eng.liveOut.usb == null)) {
                                log("playing on another route: re-negotiating on the DAC");
                                h.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        eng.restart();
                                    }
                                }, 700);
                            }
                        }
                    }
                }

                @Override
                public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
                    if (UsbOut.ignoreNoisy()) {
                        return;
                    }
                    for (AudioDeviceInfo d : removed) {
                        if (isUsb(d)) {
                            disconnects++;
                            connectedAt = 0;
                            log("DAC disconnected: " + d.getProductName());
                            // 11.8: never keep "playing" into a dead stream or jump to the speaker
                            if (eng.cur() != null && eng.usb() == null) {
                                if (!eng.paused) {
                                    eng.setPaused(true);
                                    log("playback paused: press play to continue on the phone output");
                                }
                                eng.reopen = true;
                            }
                        }
                    }
                }
            }, h);
        } catch (Throwable t) {
            watching = false;
        }
    }

    // ---------------------------------------------------------------- helpers
    static String rate(int hz) {
        return hz % 1000 == 0 ? (hz / 1000) + "k" : String.format(Locale.US, "%.1fk", hz / 1000.0);
    }

    static String rates(int[] r) {
        if (r == null || r.length == 0) {
            return "not listed";
        }
        int[] s = r.clone();
        Arrays.sort(s);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length; i++) {
            if (i > 0) {
                sb.append(" ");
            }
            sb.append(rate(s[i]));
        }
        return sb.toString();
    }

    static String enc(int e) {
        switch (e) {
            case 2:
                return "PCM 16-bit";
            case 3:
                return "PCM 8-bit";
            case 4:
                return "PCM float 32";
            case 21:
                return "PCM 24-bit";
            case 22:
                return "PCM 32-bit";
            default:
                return "encoded (" + e + ")";
        }
    }

    static String tag(String t) {
        return "[" + t + "] ";
    }

    static String field(String info, String k) {
        return Nat.field(info, k);
    }

    /** The live Oboe stream info string, or "" when the stream is AudioTrack / idle. */
    static String oboeInfo(Engine e) {
        try {
            Engine.Out o = e.liveOut;
            if (o != null && o.at instanceof Sink.Oboe) {
                return ((Sink.Oboe) o.at).info();
            }
        } catch (Throwable t) {
        }
        return "";
    }

    static AudioMixerAttributes preferredMixer(Engine e, AudioDeviceInfo usb) {
        try {
            return e.am.getPreferredMixerAttributes(e.aa, usb);
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------- report sections
    static String statusText(Engine e) {
        AudioDeviceInfo u = e.usb();
        StringBuilder sb = new StringBuilder();
        if (u == null) {
            sb.append(tag("VERIFIED")).append("No USB DAC connected. Audio goes to Android's default output.\n");
        } else {
            sb.append(tag("VERIFIED")).append("USB DAC connected: ").append(u.getProductName()).append("\n");
            sb.append("   Android device id ").append(u.getId());
            String addr = "";
            try {
                addr = u.getAddress();
            } catch (Throwable t) {
            }
            if (addr != null && addr.length() > 0) {
                sb.append(" · address ").append(addr);
            }
            sb.append(u.getType() == AudioDeviceInfo.TYPE_USB_HEADSET ? " · USB headset" : " · USB device").append("\n");
            if (connectedAt > 0) {
                long s = (System.currentTimeMillis() - connectedAt) / 1000;
                sb.append("   connected for ").append(s / 3600).append("h ").append((s / 60) % 60).append("m ").append(s % 60).append("s (since Aura saw it)\n");
            }
        }
        sb.append("   connect events ").append(connects).append(" · disconnect events ").append(disconnects).append("\n");
        return sb.toString();
    }

    static String capabilityText(Engine e) {
        AudioDeviceInfo u = e.usb();
        if (u == null) {
            return tag("AVAILABLE") + "no DAC connected, nothing to list.";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(tag("AVAILABLE")).append("what Android says the DAC accepts\n");
        boolean listed = false;
        try {
            List<AudioProfile> ps = u.getAudioProfiles();
            for (AudioProfile p : ps) {
                int[] masks = p.getChannelMasks();
                StringBuilder ch = new StringBuilder();
                for (int m : masks) {
                    if (ch.length() > 0) {
                        ch.append("/");
                    }
                    ch.append(Integer.bitCount(m));
                }
                sb.append("   ").append(enc(p.getFormat())).append("  ").append(rates(p.getSampleRates())).append("Hz  ").append(ch.length() == 0 ? "ch ?" : ch + " ch").append("\n");
                listed = true;
            }
        } catch (Throwable t) {
        }
        if (!listed) {
            sb.append("   rates ").append(rates(u.getSampleRates())).append("Hz\n   channels ").append(Arrays.toString(u.getChannelCounts())).append("\n   formats ");
            for (int f : u.getEncodings()) {
                sb.append(enc(f)).append("; ");
            }
            sb.append("\n");
        }
        StringBuilder bp = new StringBuilder();
        try {
            for (AudioMixerAttributes a : e.am.getSupportedMixerAttributes(u)) {
                if (a.getMixerBehavior() == 1) {
                    bp.append("\n   ").append(a.getFormat().getSampleRate()).append(" Hz · ").append(enc(a.getFormat().getEncoding())).append(" · ").append(Integer.bitCount(a.getFormat().getChannelMask())).append(" ch");
                }
            }
        } catch (Throwable t) {
        }
        sb.append(tag("AVAILABLE")).append("bit-perfect modes Android offers:").append(bp.length() == 0 ? " none" : bp.toString()).append("\n");
        return sb.toString();
    }

    static String negotiationText(Engine e) {
        StringBuilder sb = new StringBuilder();
        Engine.T t = e.cur();
        int srcRate = t != null ? t.rate : 0;
        boolean dsd = t != null && t.dsd != null;
        sb.append(tag("VERIFIED")).append("source: ");
        if (t == null) {
            sb.append("nothing loaded\n");
        } else {
            sb.append(dsd ? "DSD file" : srcRate > 0 ? (srcRate + " Hz") : "rate not probed yet").append("\n");
        }
        Engine.Out out = e.liveOut;
        sb.append(tag("REQUESTED")).append("by Aura: ").append(out == null ? "no stream open" : out.rate + " Hz").append(" · bit-perfect ").append(e.bp ? "on" : "off")
            .append(" · exclusive ").append(Main.I != null && Main.I.sp.getBoolean("native_excl", false) ? "on" : "off").append("\n");
        String in = oboeInfo(e);
        if (out != null && in.length() > 0) {
            int hw = Nat.intField(in, "hw", 0);
            sb.append(tag("VERIFIED")).append("stream granted: ").append(field(in, "rate")).append(" Hz · ").append(field(in, "ch")).append(" ch · ").append(field(in, "fmt")).append(" · ").append(field(in, "api")).append("\n");
            sb.append(tag("VERIFIED")).append("share mode ").append(field(in, "share")).append(field(in, "mmap").equals("1") ? " · MMAP" : " · no MMAP");
            if (!field(in, "share").equals(field(in, "reqshare"))) {
                sb.append(" (").append(field(in, "reqshare")).append(" requested, not granted)");
            }
            sb.append("\n");
            sb.append(hw > 0 ? tag("VERIFIED") + "Android hardware rate " + hw + " Hz\n" : tag("UNKNOWN") + "Android did not report a hardware rate\n");
        } else if (out != null) {
            sb.append(tag("UNKNOWN")).append("AudioTrack path: Android does not report the granted format or latency to Aura.\n");
        }
        AudioDeviceInfo u = e.usb();
        if (u != null) {
            AudioMixerAttributes pm = preferredMixer(e, u);
            if (pm != null && pm.getMixerBehavior() == 1) {
                sb.append(tag("VERIFIED")).append("Android bit-perfect mixer is set: ").append(pm.getFormat().getSampleRate()).append(" Hz · ").append(enc(pm.getFormat().getEncoding())).append("\n");
            } else {
                sb.append(tag("VERIFIED")).append("no bit-perfect mixer attributes are set for this DAC\n");
            }
        }
        // resampling
        sb.append("\nRESAMPLING\n");
        if (out == null || t == null || srcRate <= 0) {
            sb.append("   ").append(tag("UNKNOWN")).append("needs a playing track with a known rate\n");
        } else if (dsd) {
            sb.append("   ").append(tag("VERIFIED")).append(e.bitPerfectActive ? "DSD sent as DoP, no sample-rate conversion\n" : "DSD converted to PCM by Aura's FIR filter\n");
        } else if (srcRate == out.rate) {
            sb.append("   ").append(tag("VERIFIED")).append("Aura: none (").append(srcRate).append(" Hz in, ").append(out.rate).append(" Hz out)\n");
        } else {
            sb.append("   ").append(tag("VERIFIED")).append("Aura converts ").append(srcRate).append(" → ").append(out.rate).append(" Hz (not bit-exact)\n");
        }
        if (in.length() > 0) {
            int hw = Nat.intField(in, "hw", 0);
            sb.append("   ").append(tag("VERIFIED")).append("Oboe converter: off (no rate, format or channel conversion)\n");
            if (hw > 0 && hw != Nat.intField(in, "rate", hw)) {
                sb.append("   ").append(tag("VERIFIED")).append("Android resamples ").append(field(in, "rate")).append(" → ").append(hw).append(" Hz in its mixer\n");
            } else if (hw > 0) {
                sb.append("   ").append(tag("VERIFIED")).append("Android: same rate as the stream\n");
            }
        }
        // DSP and bit-perfect eligibility
        sb.append("\nDSP / BIT-PERFECT\n");
        sb.append("   ").append(tag("VERIFIED")).append("processing: ").append(e.proc()).append("\n");
        sb.append("   ").append(tag("VERIFIED")).append("bit-perfect path: ").append(e.bitPerfectActive ? "ACTIVE" : "not active").append("\n");
        if (e.bpNote != null && e.bpNote.length() > 0) {
            sb.append("   ").append(e.bpNote).append("\n");
        }
        if (in.length() > 0) {
            int tot = Nat.intField(in, "tot", 0);
            int alt = Nat.intField(in, "alt", 0);
            if (tot > 0) {
                sb.append("   ").append(tag("VERIFIED")).append("native core modified ").append(alt).append(" of ").append(tot).append(" blocks");
                sb.append(alt == 0 ? " (stream untouched by Aura)\n" : "\n");
            }
        }
        sb.append("   Only \"ACTIVE\" with Android's mixer attributes set above and the same hardware rate is bit-perfect evidence. Aura never labels it otherwise.\n");
        return sb.toString();
    }

    static String bufferText(Engine e) {
        String in = oboeInfo(e);
        if (in.length() == 0) {
            return tag("UNKNOWN") + "no native stream: buffer, latency and xrun counters are only available with the Oboe engine.";
        }
        int rate = Math.max(1, Nat.intField(in, "rate", 44100));
        int buf = Nat.intField(in, "buf", 0);
        StringBuilder sb = new StringBuilder();
        sb.append(tag("VERIFIED")).append("device buffer ").append(buf).append(" frames (").append(String.format(Locale.US, "%.1f", buf * 1000.0 / rate)).append(" ms), burst ").append(field(in, "burst")).append("\n");
        String lat = field(in, "lat");
        if (lat.length() > 0) {
            try {
                sb.append(tag("VERIFIED")).append("latency ").append(String.format(Locale.US, "%.1f", Double.parseDouble(lat))).append(" ms (measured by Android)\n");
            } catch (Exception ex) {
            }
        }
        sb.append(tag("VERIFIED")).append("queue ").append(field(in, "ring")).append(" frames · fill low ").append(field(in, "rmin")).append(" / high ").append(field(in, "rmax")).append("\n");
        sb.append(tag("VERIFIED")).append("underflows ").append(field(in, "uf")).append(" · xruns ").append(field(in, "xr")).append("\n");
        sb.append(tag("VERIFIED")).append("callback avg ").append(field(in, "cbavg")).append(" µs · worst ").append(field(in, "cbmax")).append(" µs · late ").append(field(in, "late")).append(" of ").append(field(in, "cbs")).append(" · load ").append(field(in, "load")).append(" %\n");
        return sb.toString();
    }

    static String androidVolume(Engine e) {
        try {
            AudioManager am = e.am;
            int idx = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            StringBuilder sb = new StringBuilder(tag("VERIFIED"));
            sb.append("Android media volume ").append(idx).append(" / ").append(max);
            AudioDeviceInfo u = e.usb();
            try {
                float db = am.getStreamVolumeDb(AudioManager.STREAM_MUSIC, idx, u != null ? u.getType() : AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
                sb.append(Float.isInfinite(db) ? " (muted)" : String.format(Locale.US, " (%.1f dB for this output)", db));
            } catch (Throwable t) {
            }
            if (am.isVolumeFixed()) {
                sb.append(" · fixed by the device");
            }
            sb.append("\n   Aura cannot tell whether the DAC applies this in hardware or Android in software. In bit-perfect mode Aura's own volume is bypassed.");
            return sb.toString();
        } catch (Throwable t) {
            return tag("UNKNOWN") + "volume not readable";
        }
    }

    // ---------------------------------------------------------------- USB descriptors (real hardware data, needs Android's USB permission)
    static UsbDevice findAudioDevice(UsbManager um) {
        for (UsbDevice d : um.getDeviceList().values()) {
            for (int i = 0; i < d.getInterfaceCount(); i++) {
                if (d.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_AUDIO && d.getInterface(i).getInterfaceSubclass() == 2) {
                    return d;
                }
            }
        }
        return null;
    }

    static int u8(byte[] b, int i) {
        return i < b.length ? (b[i] & 255) : 0;
    }

    static int u16(byte[] b, int i) {
        return u8(b, i) | (u8(b, i + 1) << 8);
    }

    static int u24(byte[] b, int i) {
        return u8(b, i) | (u8(b, i + 1) << 8) | (u8(b, i + 2) << 16);
    }

    private static volatile boolean toneRunning;

    /** Runs the experimental USB driver for 3 s. The permission step reuses the descriptor reader above. */
    static void testTone(final Main M, final TextView target) {
        final UsbManager um = (UsbManager) M.getSystemService(Context.USB_SERVICE);
        final UsbDevice d = um == null ? null : findAudioDevice(um);
        if (d == null || !um.hasPermission(d)) {
            readUsb(M, target);
            M.flash(d == null ? "NO USB DAC" : "ALLOW USB ACCESS, THEN PRESS AGAIN");
            return;
        }
        if (UsbOut.active()) {
            M.flash("TURN OFF USB EXCLUSIVE FIRST");
            return;
        }
        UsbOut.releaseNow();
        if (toneRunning) {
            return;
        }
        toneRunning = true;
        target.setText("Pause music and take headphones off your ears. Sending a quiet 1 kHz tone for 3 seconds...");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String r;
                UsbDeviceConnection con = null;
                try {
                    con = um.openDevice(d);
                    r = con == null ? "Android refused to open the device." : UsbTone.run(d, con);
                } catch (Throwable t) {
                    r = "USB driver test failed: " + t;
                } finally {
                    if (con != null) {
                        con.close();
                    }
                    toneRunning = false;
                }
                final String msg = r + "\nIf other sound does not come back, unplug the DAC and plug it in again.";
                target.post(new Runnable() {
                    @Override
                    public void run() {
                        target.setText(msg);
                    }
                });
            }
        }, "usb-tone").start();
    }

    static String parseDescriptors(UsbDevice d, byte[] raw) {
        StringBuilder sb = new StringBuilder();
        sb.append(tag("VERIFIED")).append("read from the DAC's USB descriptors\n");
        sb.append("   ").append(d.getManufacturerName()).append(" ").append(d.getProductName()).append(String.format(Locale.US, "  (VID %04X, PID %04X)\n", d.getVendorId(), d.getProductId()));
        int uac = 0, ifNum = -1, alt = 0, cls = 0, sub = 0, proto = 0;
        ArrayList<String> lines = new ArrayList<String>();
        // current alt-setting state
        int fmtCh = 0, slot = 0, bits = 0, tag = 0;
        long bmFormats = 0;
        String freqs = "";
        boolean haveFmt = false, out = false;
        int i = 0;
        while (i + 2 <= raw.length) {
            int len = u8(raw, i), type = u8(raw, i + 1);
            if (len < 2) {
                break;
            }
            if (type == 4) {
                if (haveFmt && out) {
                    lines.add(altLine(uac, ifNum, alt, fmtCh, slot, bits, bmFormats, tag, freqs));
                }
                haveFmt = false;
                out = false;
                freqs = "";
                fmtCh = slot = bits = tag = 0;
                bmFormats = 0;
                ifNum = u8(raw, i + 2);
                alt = u8(raw, i + 3);
                cls = u8(raw, i + 5);
                sub = u8(raw, i + 6);
                proto = u8(raw, i + 7);
            } else if (type == 0x24 && cls == 1) {
                int st = u8(raw, i + 2);
                if (sub == 1 && st == 1) {
                    int bcd = u16(raw, i + 3);
                    uac = bcd >= 0x0200 ? 2 : 1;
                } else if (sub == 2) {
                    boolean v2 = proto == 0x20 || uac == 2;
                    if (st == 1) {
                        if (v2) {
                            bmFormats = (long) u8(raw, i + 6) | ((long) u8(raw, i + 7) << 8) | ((long) u8(raw, i + 8) << 16) | ((long) u8(raw, i + 9) << 24);
                            fmtCh = u8(raw, i + 10);
                        } else {
                            tag = u16(raw, i + 5);
                        }
                    } else if (st == 2) {
                        haveFmt = true;
                        if (v2) {
                            slot = u8(raw, i + 4);
                            bits = u8(raw, i + 5);
                        } else {
                            fmtCh = u8(raw, i + 4);
                            slot = u8(raw, i + 5);
                            bits = u8(raw, i + 6);
                            int n = u8(raw, i + 7);
                            StringBuilder f = new StringBuilder();
                            if (n == 0) {
                                f.append(rate(u24(raw, i + 8))).append("–").append(rate(u24(raw, i + 11))).append(" (continuous)");
                            } else {
                                for (int k = 0; k < n; k++) {
                                    f.append(k > 0 ? " " : "").append(rate(u24(raw, i + 8 + 3 * k)));
                                }
                            }
                            freqs = f.toString();
                        }
                    }
                }
            } else if (type == 5 && cls == 1 && sub == 2) {
                if ((u8(raw, i + 2) & 0x80) == 0) {
                    out = true;
                }
            }
            i += len;
        }
        if (haveFmt && out) {
            lines.add(altLine(uac, ifNum, alt, fmtCh, slot, bits, bmFormats, tag, freqs));
        }
        if (lines.isEmpty()) {
            sb.append("   no playback alt settings found in the descriptors\n");
        }
        for (String l : lines) {
            sb.append(l);
        }
        sb.append("   USB audio class ").append(uac == 0 ? "?" : String.valueOf(uac)).append(uac == 2 ? ": the sample rates of UAC 2 DACs live in the DAC's clock and are not part of the descriptors, so none are listed here; use the Android list above.\n" : "\n");
        return sb.toString();
    }

    static String altLine(int uac, int ifNum, int alt, int ch, int slot, int bits, long bm, int fmtTag, String freqs) {
        StringBuilder sb = new StringBuilder("   alt ").append(alt).append(" · ");
        sb.append(ch > 0 ? ch + " ch · " : "");
        sb.append(slot * 8).append("-bit slot");
        if (bits > 0 && bits != slot * 8) {
            sb.append(" (").append(bits).append(" valid)");
        }
        if (uac == 2) {
            StringBuilder f = new StringBuilder();
            if ((bm & 1) != 0) {
                f.append("PCM ");
            }
            if ((bm & 4) != 0) {
                f.append("float ");
            }
            if ((bm & 0x80000000L) != 0) {
                f.append("raw/DSD ");
            }
            sb.append(" · formats ").append(f.length() == 0 ? "?" : f.toString().trim());
        } else {
            sb.append(fmtTag == 1 ? " · PCM" : fmtTag == 0x100 ? " · PCM8" : " · tag " + fmtTag);
            if (freqs.length() > 0) {
                sb.append(" · ").append(freqs).append("Hz");
            }
        }
        return sb.append("\n").toString();
    }

    static volatile byte[] usbRaw;
    static volatile int usbRawVer;
    static volatile String usbName = "";

    static void readUsb(final Main M, final TextView target) {
        final UsbManager um = (UsbManager) M.getSystemService("usb");
        try {
            final UsbDevice d = findAudioDevice(um);
            if (d == null) {
                usbReport = tag("UNKNOWN") + "no USB audio device visible to the USB host API.";
                target.setText(usbReport);
                return;
            }
            if (!um.hasPermission(d)) {
                BroadcastReceiver r = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent in) {
                        try {
                            M.unregisterReceiver(this);
                        } catch (Throwable t) {
                        }
                        if (in.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                            readUsb(M, target);
                        } else {
                            usbReport = tag("UNKNOWN") + "USB permission was declined, so descriptors were not read.";
                            target.setText(usbReport);
                        }
                    }
                };
                M.registerReceiver(r, new IntentFilter(ACTION_USB), Context.RECEIVER_NOT_EXPORTED);
                Intent it = new Intent(ACTION_USB);
                it.setPackage(M.getPackageName());
                um.requestPermission(d, PendingIntent.getBroadcast(M, 0, it, PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
                usbReport = "Android is asking for USB access. Allow it to read the DAC descriptors (Aura only reads them; playback is not touched).";
                target.setText(usbReport);
                return;
            }
            UsbDeviceConnection con = um.openDevice(d);
            if (con == null) {
                usbReport = tag("UNKNOWN") + "Android refused to open the device.";
                target.setText(usbReport);
                return;
            }
            byte[] raw = con.getRawDescriptors();
            con.close();
            usbRaw = raw;   // 10.9: the USB analyzer parses the same bytes
            usbName = d.getProductName() == null ? "USB DAC" : d.getProductName();
            usbRawVer++;
            usbReport = raw == null ? tag("UNKNOWN") + "descriptors not available." : parseDescriptors(d, raw);
        } catch (Throwable t) {
            usbReport = tag("UNKNOWN") + "could not read descriptors: " + t;
        }
        target.setText(usbReport);
    }

    // ---------------------------------------------------------------- signal path picture (follows the active theme via Th.pc)
    static final class PathView extends View {
        final String[] label = {"SOURCE", "AURA", "OUTPUT", "ANDROID", "DAC"};
        String[] val = {"-", "-", "-", "-", "-"};
        int[] st = {0, 0, 0, 0, 0};   // 0 idle, 1 verified ok, 2 attention (changes samples / fallback), 3 problem
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();

        PathView(Context c) {
            super(c);
        }

        void set(String[] v, int[] s) {
            this.val = v;
            this.st = s;
            invalidate();
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(View.resolveSize(com.aura.player.Y.dp(300.0f), w), com.aura.player.Y.dp(92.0f));
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), hh = getHeight(), gap = com.aura.player.Y.dp(10.0f), pad = com.aura.player.Y.dp(10.0f);
            int n = 5;
            float bw = (w - 2 * pad - gap * (n - 1)) / n, top = com.aura.player.Y.dp(8.0f), bh = hh - 2 * top, rad = com.aura.player.Y.dp(8.0f);
            for (int i = 0; i < n; i++) {
                float x = pad + i * (bw + gap);
                r.set(x, top, x + bw, top + bh);
                p.setStyle(Paint.Style.FILL);
                p.setShader(null);
                Th.pc(p, com.aura.player.Y.LB);
                cv.drawRoundRect(r, rad, rad, p);
                int col = st[i] == 1 ? com.aura.player.Y.G1 : st[i] == 2 ? com.aura.player.Y.WARN : st[i] == 3 ? com.aura.player.Y.BAD : com.aura.player.Y.S4;
                // status bar clipped to the rounded box (no square corners)
                cv.save();
                cv.clipRect(r.left, r.bottom - com.aura.player.Y.dp(5.0f), r.right, r.bottom);
                Th.pc(p, col);
                cv.drawRoundRect(r, rad, rad, p);
                cv.restore();
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(com.aura.player.Y.dp(1.0f));
                Th.onGrid(p, com.aura.player.Y.LB2);
                cv.drawRoundRect(r, rad, rad, p);
                p.setStyle(Paint.Style.FILL);
                p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
                p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(com.aura.player.Y.dp(10.0f));
                Th.onText(p, com.aura.player.Y.G2);
                cv.drawText(label[i], x + bw / 2, top + com.aura.player.Y.dp(15.0f), p);
                String v = val[i];
                float ts = com.aura.player.Y.dp(12.0f);
                p.setTextSize(ts);
                while (p.measureText(v) > bw - com.aura.player.Y.dp(8.0f) && ts > com.aura.player.Y.dp(7.0f)) {
                    ts -= com.aura.player.Y.dp(0.5f);
                    p.setTextSize(ts);
                }
                Th.onText(p, com.aura.player.Y.LF);
                cv.drawText(v, x + bw / 2, top + bh / 2 + com.aura.player.Y.dp(7.0f), p);
                if (i < n - 1) {
                    float cy = top + bh / 2, ax = x + bw + gap * 0.15f, bx = x + bw + gap * 0.85f;
                    p.setStrokeWidth(com.aura.player.Y.dp(1.5f));
                    Th.onLine(p, com.aura.player.Y.S4);
                    cv.drawLine(ax, cy, bx, cy, p);
                }
            }
        }
    }

    static void fill(PathView v, Engine e) {
        Engine.T t = e.cur();
        Engine.Out out = e.liveOut;
        AudioDeviceInfo u = e.usb();
        String in = oboeInfo(e);
        String[] val = new String[5];
        int[] st = new int[5];
        if (t == null) {
            val[0] = "idle";
            st[0] = 0;
        } else if (t.dsd != null) {
            val[0] = "DSD";
            st[0] = 1;
        } else {
            val[0] = t.rate > 0 ? Dac.rate(t.rate) + "Hz" : "?";
            st[0] = t.rate > 0 ? 1 : 0;
        }
        if (out == null) {
            val[1] = "-";
            st[1] = 0;
        } else if (e.bitPerfectActive) {
            val[1] = "bypass";
            st[1] = 1;
        } else {
            val[1] = "float32";
            st[1] = 2;
        }
        if (out == null) {
            val[2] = "-";
            st[2] = 0;
        } else if (in.length() > 0) {
            val[2] = field(in, "api").length() > 0 ? field(in, "api") : "Oboe";
            st[2] = 1;
        } else {
            val[2] = "AudioTrack";
            st[2] = 2;
        }
        int hw = Nat.intField(in, "hw", 0);
        if (out == null) {
            val[3] = "-";
            st[3] = 0;
        } else if (hw > 0 && hw != out.rate) {
            val[3] = "resamples";
            st[3] = 3;
        } else if (e.bitPerfectActive) {
            val[3] = "bit-perfect";
            st[3] = 1;
        } else {
            val[3] = "mixer";
            st[3] = 2;
        }
        if (u == null) {
            val[4] = "speaker";
            st[4] = 0;
        } else {
            String n = String.valueOf(u.getProductName());
            val[4] = n.length() > 12 ? n.substring(0, 12) : n;
            st[4] = 1;
        }
        v.set(val, st);
    }

    // ---------------------------------------------------------------- the screen
    static TextView block(String s) {
        TextView t = Y.t(s, 12.0f, Y.INK, true);
        t.setPadding(Y.dp(14.0f), Y.dp(8.0f), Y.dp(14.0f), Y.dp(8.0f));
        t.setLineSpacing(0.0f, 1.1f);
        return t;
    }

    static LinearLayout titled(String title, View body) {
        LinearLayout c = Y.col();
        TextView h = Y.t(title, 11.0f, Y.G2, true);
        h.setPadding(Y.dp(14.0f), Y.dp(8.0f), Y.dp(14.0f), 0);
        c.addView(h);
        c.addView(body);
        return c;
    }

    static String report(Engine e) {
        return "AMP.C 9.6 DAC report\n\n" + statusText(e) + "\n" + capabilityText(e) + "\n" + negotiationText(e) + "\n" + bufferText(e) + "\n" + androidVolume(e) + "\n\n" + (usbReport.length() > 0 ? usbReport + "\n" : "") + "EVENTS\n" + eventsText();
    }

    static String eventsText() {
        if (LOG.isEmpty()) {
            return "no DAC events seen yet";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = LOG.size() - 1; i >= 0; i--) {
            sb.append(LOG.get(i)).append("\n");
        }
        return sb.toString().trim();
    }

    /** 10.9: shortcuts from the DAC Control Center into the Audio Lab tools that extend it. */
    static View labLinks(final Main M) {
        LinearLayout c = Y.col();
        c.addView(Y.rowNav("USB DAC capability analyzer", "Parsed descriptors, clock, endpoints, cross-check with Android", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.push(UsbAn.screen());
            }
        }));
        c.addView(Y.rowNav("DAC output diagnostics", "Format matrix, channel test, stability soak, volume path", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.push(DacDx.screen());
            }
        }));
        c.addView(Y.rowNav("Clock drift monitor", "Audio clock against the system clock", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.push(Drift.screen());
            }
        }));
        c.addView(Y.rowNav("Bit-perfect verification", "Sample-level proof of what Aura delivers", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.push(Bpv.screen());
            }
        }));
        return c;
    }

    /** OG69: ask for USB permission if needed, then re-open the stream. */
    static void askUsbThenRestart(final Main M, final Engine e) {
        UsbManager um = (UsbManager) M.getSystemService(Context.USB_SERVICE);
        UsbDevice d = um == null ? null : findAudioDevice(um);
        if (d == null) {
            M.flash("NO USB DAC");
            return;
        }
        if (um.hasPermission(d)) {
            if (e.cur() != null) {
                e.restart();
            }
            return;
        }
        M.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent in) {
                M.unregisterReceiver(this);
                if (in.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                    if (e.cur() != null) {
                        e.restart();
                    }
                } else {
                    UsbOut.reason = "USB permission was declined";
                    M.flash("USB PERMISSION DECLINED");
                }
            }
        }, new IntentFilter(ACTION_USB), Context.RECEIVER_NOT_EXPORTED);
        Intent it = new Intent(ACTION_USB);
        it.setPackage(M.getPackageName());
        um.requestPermission(d, PendingIntent.getBroadcast(M, 0, it, PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
    }

    static View screen() {
        final Main M = Main.I;
        final Engine e = M.e;
        final PathView pv = new PathView(M);
        final TextView status = block(""), cap = block(""), neg = block(""), buf = block(""), vol = block(""), usb = block(usbReport.length() > 0 ? usbReport : "Not read yet. Tap \"Read DAC USB descriptors\" below."), ev = block("");
        final TextView usbx = block("");
        final Runnable refresh = new Runnable() {
            @Override
            public void run() {
                usbx.setText(UsbOut.status());
                fill(pv, e);
                status.setText(statusText(e));
                cap.setText(capabilityText(e));
                neg.setText(negotiationText(e));
                buf.setText(bufferText(e));
                vol.setText(androidVolume(e));
                ev.setText(eventsText());
            }
        };
        // controls (all real: they write the same settings the Output screen uses and re-open the stream)
        LinearLayout controls = Y.col();
        controls.setPadding(Y.dp(14.0f), Y.dp(6.0f), Y.dp(14.0f), Y.dp(8.0f));
        controls.addView(Y.rowSwitch("Direct USB Exclusive", M.sp.getBoolean("usbx", false), new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                M.sp.edit().putBoolean("usbx", z).apply();
                UsbOut.reason = "";
                if (z) {
                    askUsbThenRestart(M, e);
                } else {
                    UsbOut.releaseNow();
                    if (e.cur() != null) {
                        e.restart();
                    }
                }
            }
        }, "AMP.C drives the DAC itself. Other apps cannot use it meanwhile. Turn the level down before first use."));
        controls.addView(Y.rowSlider("USB DAC level (-60 to 0 dB)", new String[]{"%", "0"}, 100, Math.round((UsbOut.volumeDb() + 60f) * 100f / 60f), new Y.IntCb() {
            @Override
            public void on(int i) {
                UsbOut.setVolumeDb(i * 60f / 100f - 60f);
            }
        }));
        controls.addView(Y.rowSwitch("Bit-perfect output request", e.bp, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                e.bp = z;
                M.sp.edit().putBoolean("bp", z).apply();
                if (e.cur() != null) {
                    e.restart();
                }
            }
        }, "A request. Android and the DAC decide; the result is shown under Negotiation."));
        controls.addView(Y.rowSwitch("Request exclusive (MMAP) mode", M.sp.getBoolean("native_excl", false), new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                M.sp.edit().putBoolean("native_excl", z).apply();
                if (e.cur() != null) {
                    e.restart();
                }
            }
        }, "A request. Exclusive is only reported if Android grants it."));
        controls.addView(Y.rowSwitch("Re-negotiate when the DAC connects", M.sp.getBoolean("dac_auto", true), new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                M.sp.edit().putBoolean("dac_auto", z).apply();
            }
        }, "If music is playing on another output when a DAC is plugged in, Aura re-opens the stream on the DAC."));
        controls.addView(Y.t("Latency mode", 15.0f, Y.INK, false), Y.lp(-2, -2, 8.0f));
        controls.addView(Y.seg(new String[]{"Low latency", "Standard", "Power saving"}, M.sp.getInt("native_perf", 0), new Y.IntCb() {
            @Override
            public void on(int i) {
                M.sp.edit().putInt("native_perf", i).apply();
                if (e.cur() != null) {
                    e.restart();
                }
            }
        }), Y.lp(-1, -2, 6.0f));
        int mx = 15, cu = 0;
        try {
            mx = Math.max(1, e.am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            cu = e.am.getStreamVolume(AudioManager.STREAM_MUSIC);
        } catch (Throwable t) {
        }
        final int fmx = mx;
        controls.addView(Y.rowSlider("Android media volume", new String[]{"%", "0"}, 100, (int) Math.round(cu * 100.0 / mx), new Y.IntCb() {
            @Override
            public void on(int i) {
                try {
                    e.am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(i * fmx / 100.0f), 0);
                } catch (Throwable t) {
                }
            }
        }));
        LinearLayout btns = Y.col();
        btns.addView(Y.btn("Re-negotiate output now", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (e.cur() == null) {
                    M.flash("PLAY A TRACK FIRST");
                    return;
                }
                e.restart();
                log("manual re-negotiation");
            }
        }), Y.lp(-1, -2, 6.0f));
        btns.addView(Y.btn("Reset DAC bit-perfect route", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                e.releaseMixer();
                log("bit-perfect mixer attributes cleared");
                M.flash("DAC ROUTE RESET");
            }
        }), Y.lp(-1, -2, 6.0f));
        btns.addView(Y.btn("Read DAC USB descriptors", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                readUsb(M, usb);
            }
        }), Y.lp(-1, -2, 6.0f));
        btns.addView(Y.btn("Experimental: USB driver test tone", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                testTone(M, usb);
            }
        }), Y.lp(-1, -2, 6.0f));
        btns.addView(Y.btn("Copy DAC report", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    ((ClipboardManager) M.getSystemService("clipboard")).setPrimaryClip(ClipData.newPlainText("AMP.C DAC report", report(e)));
                    M.flash("REPORT COPIED");
                } catch (Throwable t) {
                    M.flash("COPY FAILED");
                }
            }
        }), Y.lp(-1, -2, 6.0f));
        controls.addView(btns);
        String limits = "What Android cannot do: change a DAC's digital filter, gain stage or clock. USB audio only exposes playback formats and (on some DACs) a volume that Android itself handles. "
            + "Aura therefore sends no commands to the DAC. DAC-specific settings (for example EPZ TP35 Pro filters) are changed with the maker's app. Everything above is read back from Android or the USB descriptors, nothing is simulated.";
        View root = Scr.sub("DAC CONTROL CENTER", pv, titled("CONNECTION", status), titled("USB EXCLUSIVE", usbx), titled("DAC CAPABILITIES", cap), titled("NEGOTIATION: REQUESTED vs ACTUAL", neg), titled("BUFFER, LATENCY, XRUNS", buf),
            titled("VOLUME", vol), titled("CONTROLS", controls), titled("USB DESCRIPTORS (HARDWARE)", usb), titled("AUDIO LAB (10.9)", labLinks(M)), titled("EVENTS", ev), Scr.note(limits));
        pv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.push(SigPath.screen());   // 10.9: tap the picture for the detailed live signal path
            }
        });
        Pl.bind(root, refresh, refresh, null);
        refresh.run();
        return root;
    }
}
