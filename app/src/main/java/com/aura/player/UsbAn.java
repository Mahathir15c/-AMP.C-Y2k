package com.aura.player;

import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.AudioDeviceInfo;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * 10.9 USB DAC Capability and Descriptor Analyzer (screen). The parsing is {@link UsbDesc}; the raw descriptor bytes come from the same read-only
 * path as the DAC Control Center ({@link Dac#readUsb}). Android's own view of the device (AudioDeviceInfo) is listed next to the descriptor view, and any
 * disagreement between the two is shown. Nothing is sent to the DAC other than the standard descriptor read.
 */
final class UsbAn {
    private UsbAn() {
    }

    static UsbDesc model;
    static int modelVer = -1;

    static String name(int[] a) {
        if (a == null || a.length == 0) {
            return "not reported";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length; i++) {
            sb.append(i > 0 ? ", " : "").append(a[i]);
        }
        return sb.toString();
    }

    static String enc(int e) {
        return e == 2 ? "PCM 16" : e == 21 ? "PCM 24 packed" : e == 22 ? "PCM 32" : e == 4 ? "float 32" : e == 3 ? "PCM 8" : "encoding " + e;
    }

    static String androidView(AudioDeviceInfo u) {
        StringBuilder sb = new StringBuilder();
        sb.append("device     ").append(u.getProductName()).append("\n");
        sb.append("rates      ").append(name(u.getSampleRates())).append("\n");
        sb.append("channels   ").append(name(u.getChannelCounts())).append("\n");
        int[] en = u.getEncodings();
        StringBuilder e = new StringBuilder();
        for (int i = 0; en != null && i < en.length; i++) {
            e.append(i > 0 ? ", " : "").append(enc(en[i]));
        }
        sb.append("encodings  ").append(e.length() == 0 ? "not reported" : e.toString());
        return sb.toString();
    }

    /** Disagreements between the descriptors and what Android reports (each line is a finding, none means they agree). */
    static ArrayList<String> crossCheck(UsbDesc d, AudioDeviceInfo u) {
        ArrayList<String> o = new ArrayList<String>();
        int maxBits = 0, maxRateDesc = 0;
        boolean flt = false;
        for (UsbDesc.Alt a : d.alts) {
            if (a.isOutput()) {
                maxBits = Math.max(maxBits, a.bits);
                maxRateDesc = Math.max(maxRateDesc, a.maxRateListed);
                flt |= a.isFloat();
            }
        }
        int[] en = u.getEncodings();
        boolean a16 = false, a24 = false, a32 = false, af = false;
        for (int i = 0; en != null && i < en.length; i++) {
            a16 |= en[i] == 2;
            a24 |= en[i] == 21;
            a32 |= en[i] == 22;
            af |= en[i] == 4;
        }
        if (en != null && en.length > 0) {
            if (maxBits >= 24 && !a24 && !a32 && !af) {
                o.add("the DAC offers " + maxBits + "-bit but Android only lists 16-bit: Android will send 16-bit to it");
            } else if (maxBits >= 24 && !a24 && a32) {
                o.add("the DAC offers " + maxBits + "-bit; Android lists 32-bit words (24-bit data is carried in 32-bit slots)");
            }
            if (maxBits > 0 && maxBits <= 16 && (a24 || a32 || af)) {
                o.add("Android lists deeper encodings than the DAC's " + maxBits + "-bit: Android converts, the DAC itself is " + maxBits + "-bit");
            }
            if (flt && !af) {
                o.add("the DAC accepts float but Android does not list it");
            }
        }
        int[] sr = u.getSampleRates();
        if (d.uac == 1 && maxRateDesc > 0 && sr != null && sr.length > 0) {
            int ma = 0;
            for (int x : sr) {
                ma = Math.max(ma, x);
            }
            if (ma > maxRateDesc) {
                o.add("Android lists " + ma + " Hz but the descriptors top out at " + maxRateDesc + " Hz");
            } else if (ma < maxRateDesc) {
                o.add("the descriptors list " + maxRateDesc + " Hz but Android only offers up to " + ma + " Hz");
            }
        }
        int[] ch = u.getChannelCounts();
        int maxCh = 0;
        for (UsbDesc.Alt a : d.alts) {
            if (a.isOutput()) {
                maxCh = Math.max(maxCh, a.chans);
            }
        }
        if (ch != null && ch.length > 0 && maxCh > 0) {
            int ma = 0;
            for (int x : ch) {
                ma = Math.max(ma, x);
            }
            if (ma < maxCh) {
                o.add("the DAC has " + maxCh + "-channel formats but Android offers " + ma);
            }
        }
        return o;
    }

    static String report() {
        UsbDesc d = model;
        StringBuilder sb = new StringBuilder("AMP.C USB DAC analyzer\n");
        if (d == null) {
            return sb.append("no descriptors read").toString();
        }
        sb.append(Dac.usbName).append("\n").append(d.fullText());
        Main M = Main.I;
        AudioDeviceInfo u = M == null ? null : M.e.usb();
        if (u != null) {
            sb.append("\n\nANDROID VIEW\n").append(androidView(u));
            for (String s : crossCheck(d, u)) {
                sb.append("\n[NOTE] ").append(s);
            }
        }
        return sb.toString();
    }

    static View screen() {
        final Main M = Main.I;
        final LinearLayout body = Lab.body();
        final Lab.Verdict v = Lab.verdict();
        final TextView status = Lab.text("");
        final TextView summary = Lab.text(""), clocks = Lab.text(""), topo = Lab.text(""), alts = Lab.text(""), droid = Lab.text("");
        Lab.card(body, "DAC", Lab.pad(v));
        Lab.card(body, "CAPABILITIES (from the DAC's descriptors)", summary);
        Lab.card(body, "CLOCK", clocks);
        Lab.card(body, "AUDIO TOPOLOGY", topo);
        Lab.card(body, "STREAMING FORMATS", alts);
        Lab.card(body, "ANDROID'S VIEW AND CROSS-CHECK", droid);
        Lab.card(body, "READ", status, Lab.buttons(
            Y.gbtn("Read DAC descriptors", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Dac.readUsb(M, status);
                }
            }),
            Y.btn("Copy analyzer report", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Lab.copy("AMP.C USB DAC", report());
                }
            })));
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                if (modelVer != Dac.usbRawVer) {
                    modelVer = Dac.usbRawVer;
                    model = Dac.usbRaw == null ? null : UsbDesc.parse(Dac.usbRaw);
                }
                UsbDesc d = model;
                AudioDeviceInfo u = M.e.usb();
                if (d == null) {
                    boolean present = false;
                    try {
                        present = Dac.findAudioDevice((UsbManager) M.getSystemService("usb")) != null;
                    } catch (Throwable t) {
                    }
                    v.set(0, present ? "NOT READ YET" : "NO USB DAC", present ? "Tap \"Read DAC descriptors\". Android asks for USB access once; Aura only reads, playback is not touched." : "Connect a USB DAC. The built-in speaker has no USB descriptors.");
                    summary.setText("-");
                    clocks.setText("-");
                    topo.setText("-");
                    alts.setText("-");
                } else {
                    boolean async = false;
                    for (UsbDesc.Alt a : d.alts) {
                        UsbDesc.Ep e = a.dataEp();
                        if (a.isOutput() && e != null && e.sync() == 1) {
                            async = true;
                        }
                    }
                    v.set(1, Dac.usbName.toUpperCase(), "UAC " + d.uac + ", " + d.alts.size() + " alternate settings, " + (async ? "asynchronous (DAC clock)" : "not asynchronous") + ", " + d.rawLen + " descriptor bytes parsed");
                    StringBuilder s = new StringBuilder();
                    for (String x : d.summary()) {
                        s.append(x).append("\n");
                    }
                    summary.setText(s.toString().trim());
                    StringBuilder c = new StringBuilder();
                    for (UsbDesc.Clock k : d.clocks) {
                        c.append(d.clockText(k)).append("\n");
                    }
                    clocks.setText(c.length() == 0 ? "UAC1 devices have no clock entities: the clock is implied by the sync type of the endpoint." : c.toString().trim());
                    StringBuilder t = new StringBuilder();
                    for (UsbDesc.Term k : d.terms) {
                        t.append(k.input ? "input  " : "output ").append(k.id).append("  ").append(UsbDesc.termName(k.type)).append(k.input && k.chans > 0 ? ", " + k.chans + " ch" : "").append("\n");
                    }
                    for (UsbDesc.Feat k : d.feats) {
                        t.append("feature unit ").append(k.id).append(": volume ").append(k.volume ? (k.volumeProgrammable ? "programmable" : "read-only") : "no").append(", mute ").append(k.mute ? "yes" : "no").append("\n");
                    }
                    topo.setText(t.toString().trim());
                    StringBuilder a = new StringBuilder();
                    for (UsbDesc.Alt k : d.alts) {
                        a.append(d.altLine(k)).append("\n");
                    }
                    for (String w : d.warnings) {
                        a.append("note: ").append(w).append("\n");
                    }
                    alts.setText(a.toString().trim());
                }
                if (u == null) {
                    droid.setText("Android reports no USB audio output right now.");
                } else {
                    StringBuilder x = new StringBuilder(androidView(u));
                    if (d != null) {
                        ArrayList<String> cc = crossCheck(d, u);
                        x.append("\n\n");
                        if (cc.isEmpty()) {
                            x.append("[PASS] descriptors and Android agree on depth, channels and rates");
                        }
                        for (String z : cc) {
                            x.append("[NOTE] ").append(z).append("\n");
                        }
                    }
                    droid.setText(x.toString().trim());
                }
            }
        };
        body.addView(Lab.note("Descriptors describe what the DAC says it can do. Whether a format is actually used is decided by Android and shown in the DAC Control Center and the Bit-perfect check."));
        return Lab.page("USB DAC ANALYZER", body, 700, refresh);
    }
}
