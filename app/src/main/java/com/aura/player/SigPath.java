package com.aura.player;

import android.media.AudioDeviceInfo;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * 10.9 Live Audio Signal Path Inspector: every stage between the file and the DAC, in order, each with its real current state and an explicit statement of
 * whether it can change the samples. Sources: the playing track, the engine's live output descriptor, the DSP Studio / EQ / stereo settings that the
 * audio thread is using right now, the native probe (measured modification count), and Android's negotiated route.
 * The inspector refreshes while open, so toggling an effect or switching bit-perfect mode is reflected within a second.
 */
final class SigPath {
    private SigPath() {
    }

    static final class Stage {
        final String name;
        final int level;       // 0 idle, 1 transparent, 2 modifies / converts, 3 problem
        final String state, detail;

        Stage(String name, int level, String state, String detail) {
            this.name = name;
            this.level = level;
            this.state = state;
            this.detail = detail;
        }
    }

    static String khz(int hz) {
        return hz % 1000 == 0 ? (hz / 1000) + " kHz" : Lab.f(hz / 1000.0, 1) + " kHz";
    }

    static ArrayList<Stage> stages() {
        ArrayList<Stage> s = new ArrayList<Stage>();
        Main M = Main.I;
        Engine e = M.e;
        Engine.Out out = e.liveOut;
        Engine.T t = e.cur();
        if (out != null && t != null && out.at instanceof UsbOut.Stream) {
            s.add(new Stage("OUTPUT", out.mix ? 1 : 2, "DIRECT USB EXCLUSIVE", UsbOut.status()));
            s.add(new Stage("AMP.C DSP", out.mix ? 1 : 2, out.mix ? "BYPASSED" : "ALLOWED",
                    out.mix ? "decoded samples go to USB unchanged; player volume is not applied" : "EQ / effects that are on change the samples"));
            return s;
        }
        if (out == null || t == null) {
            s.add(new Stage("SOURCE", 0, "no stream", "Play a track to see its path."));
            return s;
        }
        boolean dsd = t.dsd != null;
        s.add(new Stage("SOURCE", 1, (dsd ? "DSD " : "") + khz(t.rate > 0 ? t.rate : out.rate), t.title == null ? "" : t.title));
        s.add(new Stage("DECODER", e.qual != null && e.qual.kind == Qual.LOSSY ? 2 : 1, e.qual != null && e.qual.kind == Qual.LOSSY ? "lossy codec decode" : "lossless decode", dsd ? "DSD is converted to DoP words or PCM by Aura" : "MediaCodec / native reader, float output"));
        boolean rs = t.rate > 0 && t.rate != out.rate && !dsd;
        s.add(new Stage("SAMPLE RATE", rs ? 2 : 1, rs ? "resampled " + khz(t.rate) + " to " + khz(out.rate) : "unchanged " + khz(out.rate), rs ? "Aura's resampler changes the samples (the device does not support this file rate)" : "no rate conversion"));
        // DSP
        if (out.mix) {
            s.add(new Stage("AURA DSP", 1, "bypassed", "bit-perfect mode: EQ, effects, stereo DSP and volume are all skipped"));
        } else {
            ArrayList<String> on = new ArrayList<String>();
            if (e.eqOn) {
                on.add("Home EQ");
            }
            if (Fx.geqOn && Fx.master) {
                on.add("graphic EQ " + Fx.geqMode + "-band");
            }
            if (Px.on) {
                on.add("parametric EQ");
            }
            if (Fx.convOn && Fx.master) {
                on.add("convolution");
            }
            if (e.pre != 0 || e.bal != 0 || e.width != 1.0f || e.mono || e.swap || e.xfeed || e.inv) {
                on.add("stereo DSP");
            }
            if (Fx.sOn && Fx.master) {
                on.add("saturation");
            }
            if (Fx.dOn && Fx.master) {
                on.add("dynamic EQ");
            }
            if (Fx.cOn && Fx.master) {
                on.add("compressor");
            }
            if ((Fx.limOn && Fx.master) || Px.lim) {
                on.add("limiter");
            }
            if (e.vol < 0.999f) {
                on.add("software volume " + Math.round(e.vol * 100) + "%");
            }
            if (on.isEmpty()) {
                s.add(new Stage("AURA DSP", 1, "all stages off", "nothing is applied; samples pass through"));
            } else {
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < on.size(); i++) {
                    b.append(i > 0 ? ", " : "").append(on.get(i));
                }
                s.add(new Stage("AURA DSP", 2, on.size() + " active", b.toString()));
            }
        }
        long[] p = Lab.probe();
        if (p != null && p[Nat.P_FRAMES] > 0) {
            boolean same = p[Nat.P_MODS] == 0;
            s.add(new Stage("MEASURED", same ? 1 : 2, same ? "output identical to input" : p[Nat.P_MODS] + " samples changed", "native probe over " + p[Nat.P_FRAMES] + " frames (max change " + p[Nat.P_MAXD] + " LSB)"));
        }
        String fmt = out.enc == 4 ? "32-bit float" : out.enc == 2 ? "16-bit integer" : out.enc == 3 ? "24-bit integer" : "32-bit integer";
        boolean conv = out.enc != 4 && !out.mix;
        s.add(new Stage("OUTPUT FORMAT", out.mix ? 1 : conv ? 2 : 1, fmt + ", " + out.oc + " ch, " + khz(out.rate), out.mix ? "integer words written exactly" : conv ? "float to integer conversion (rounding)" : "float written as is"));
        s.add(new Stage("ENGINE", 1, out.engine, out.at == null ? "" : out.at.getClass().getSimpleName()));
        String in = Dac.oboeInfo(e);
        AudioDeviceInfo u = e.usb();
        if (in.length() > 0) {
            int hw = Nat.intField(in, "hw", 0);
            boolean ok = hw == 0 || hw == out.rate;
            s.add(new Stage("ANDROID", ok ? 1 : 2, "route " + (u != null ? "USB DAC" : "built-in") + ", hardware " + (hw > 0 ? khz(hw) : "rate unknown"),
                ok ? "share mode " + Nat.field(in, "share") + (Nat.field(in, "mmap").equals("1") ? ", MMAP" : "") : "Android converts " + khz(out.rate) + " to " + khz(hw)));
        }
        s.add(new Stage("DAC", u != null ? 1 : 0, u != null ? String.valueOf(u.getProductName()) : "phone output", u != null ? "USB audio device (see USB DAC analyzer for its capabilities)" : "built-in speaker or headphone jack"));
        return s;
    }

    static String report() {
        StringBuilder sb = new StringBuilder("AMP.C signal path\n");
        for (Stage g : stages()) {
            sb.append(g.name).append(": ").append(g.state).append(" - ").append(g.detail).append("\n");
        }
        return sb.toString();
    }

    static View screen() {
        final Main M = Main.I;
        final LinearLayout body = Lab.body();
        final LinearLayout list = Y.col();
        Lab.card(body, "FILE TO DAC (live)", list);
        final Lab.Verdict v = Lab.verdict();
        Lab.card(body, "WHAT THIS MEANS", Lab.pad(v));
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                ArrayList<Stage> st = stages();
                list.removeAllViews();
                int changes = 0;
                for (int i = 0; i < st.size(); i++) {
                    Stage g = st.get(i);
                    Lab.Verdict row = Lab.verdict();
                    row.set(g.level, g.name + "  ·  " + g.state, g.detail);
                    list.addView(row);
                    if (g.level == 2 && !g.name.equals("MEASURED")) {
                        changes++;
                    }
                }
                Engine.Out o = M.e.liveOut;
                if (o == null) {
                    v.set(0, "IDLE", "No stream is running.");
                } else if (changes == 0) {
                    v.set(1, "TRANSPARENT PATH", "No stage in Aura changes the samples before they reach Android.");
                } else {
                    v.set(2, changes + " STAGE" + (changes == 1 ? "" : "S") + " CHANGE THE SOUND", "Switch on bit-perfect mode and turn effects off for an unmodified path.");
                }
            }
        };
        Lab.card(body, "SHORTCUTS", Lab.buttons(
            Y.btn("Bit-perfect verification", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    M.push(Bpv.screen());
                }
            }),
            Y.btn("DAC Control Center", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    M.push(Dac.screen());
                }
            }),
            Y.btn("Copy signal path", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Lab.copy("AMP.C signal path", report());
                }
            })));
        return Lab.page("SIGNAL PATH", body, 700, refresh);
    }
}
