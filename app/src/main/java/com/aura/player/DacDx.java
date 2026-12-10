package com.aura.player;

import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 10.9 Dedicated DAC Output Diagnostics. Every test opens a REAL native output stream on the connected DAC (or the default output) through the same
 * {@link Sink.Oboe} that playback uses, so a pass means Android and the driver really accepted that configuration:
 *  - format matrix: each sample rate x sample format is opened strictly (exact rate, format and channel count or it fails), exclusive first, then shared;
 *  - channel test: a quiet tone on the left, then the right channel (and both), with the underrun count of the stream;
 *  - stability soak: a very quiet tone for 10 to 60 s with the underrun / xrun counters and buffer sizes read from the stream;
 *  - volume path: what Android and the DAC do with volume (system volume, device volume behaviour, hardware volume control from the descriptors).
 * The tests need the audio output to themselves, so they refuse to run while a track is playing. Results survive a theme change.
 */
final class DacDx {
    private DacDx() {
    }

    static final int[] RATES = {44100, 48000, 88200, 96000, 176400, 192000, 352800, 384000};
    static final int[] FMTS = {Nat.I16, Nat.I24, Nat.I32, Nat.F32};
    static final String[] FNAME = {"16-bit", "24-bit", "32-bit", "float"};
    static volatile boolean busy, cancel;
    static volatile String matrix = "Not run yet.", tone = "Not run yet.", soak = "Not run yet.", prog = "";
    static int soakSel = 0;

    static int devId() {
        AudioDeviceInfo u = Main.I.e.usb();
        return u == null ? 0 : u.getId();
    }

    static boolean idleOrRefuse() {
        Main M = Main.I;
        if (busy) {
            M.flash("A TEST IS RUNNING");
            return false;
        }
        if (M.e.liveOut != null) {
            M.flash("STOP PLAYBACK FIRST: THE TEST NEEDS THE OUTPUT");
            return false;
        }
        return true;
    }

    static void post(final Runnable r) {
        Main.I.h.post(r);
    }

    // ------------------------------------------------------------------ format matrix
    static void runMatrix(final Runnable done) {
        if (!idleOrRefuse()) {
            return;
        }
        busy = true;
        cancel = false;
        new Thread(new Runnable() {
            @Override
            public void run() {
                StringBuilder sb = new StringBuilder();
                int ok = 0, total = 0;
                sb.append(String.format("%-9s", "rate"));
                for (String n : FNAME) {
                    sb.append(String.format("%-9s", n));
                }
                sb.append("\n");
                int dev = devId();
                for (int r = 0; r < RATES.length && !cancel; r++) {
                    sb.append(String.format("%-9s", RATES[r] / 1000.0 + "k"));
                    for (int f = 0; f < FMTS.length && !cancel; f++) {
                        prog = "testing " + RATES[r] + " Hz " + FNAME[f] + " ...";
                        post(done);
                        String cell = "no";
                        for (int mode = 0; mode < 2; mode++) {
                            Sink.Oboe s = null;
                            try {
                                s = Sink.Oboe.open(RATES[r], 2, FMTS[f], dev, 1, mode == 0, true, false);
                                cell = mode == 0 ? "EXCL" : "shared";
                            } catch (Throwable t) {
                                cell = "no";
                            } finally {
                                if (s != null) {
                                    s.release();
                                }
                            }
                            if (!cell.equals("no")) {
                                break;
                            }
                        }
                        total++;
                        if (!cell.equals("no")) {
                            ok++;
                        }
                        sb.append(String.format("%-9s", cell));
                    }
                    sb.append("\n");
                }
                sb.append("\nEXCL = accepted exclusive, shared = accepted shared, no = refused.\nEach cell opened a real stream with exactly that rate, format and 2 channels. ").append(ok).append(" of ").append(total).append(" accepted.");
                matrix = cancel ? "Cancelled.\n" + sb : sb.toString();
                prog = "";
                busy = false;
                post(done);
            }
        }).start();
    }

    // ------------------------------------------------------------------ tone and soak (shared writer)
    /** Plays secs seconds of a sine (left, right amplitude) on a fresh stream; returns {underruns, xruns, written frames, device buffer, ring} or throws. */
    static long[] play(int rate, double freq, double aL, double aR, double secs, float vol, String label, Runnable done) throws Exception {
        Sink.Oboe s = Sink.Oboe.open(rate, 2, Nat.F32, devId(), 1, false, false, false);
        try {
            s.setVolume(vol);
            int block = rate / 100;
            float[] buf = new float[block * 2];
            long total = (long) (rate * secs), n = 0;
            double ph = 0, inc = 2.0 * Math.PI * freq / rate;
            s.play();
            long t0 = System.currentTimeMillis();
            while (n < total && !cancel) {
                int c = (int) Math.min(block, total - n);
                for (int i = 0; i < c; i++) {
                    double env = Math.min(1.0, Math.min((n + i) / (rate * 0.01), (total - n - i) / (rate * 0.01)));
                    double v = Math.sin(ph) * env;
                    ph += inc;
                    buf[2 * i] = (float) (v * aL);
                    buf[2 * i + 1] = (float) (v * aR);
                }
                s.write(buf, 0, c * 2);
                n += c;
                if (label != null && n % (rate / 2) < block) {
                    prog = label + " " + (System.currentTimeMillis() - t0) / 1000 + " s";
                    post(done);
                }
            }
            s.stop();
            long end = System.currentTimeMillis() + 3000;
            while (!s.drained() && System.currentTimeMillis() < end) {
                Thread.sleep(20);
            }
            int under = s.underruns();
            String info = s.info();
            return new long[]{under, Math.max(0, Nat.intField(info, "xruns", 0)), n, Nat.intField(info, "buf", 0), Nat.intField(info, "ring", 0)};
        } finally {
            s.release();
        }
    }

    static void runTone(final Runnable done) {
        if (!idleOrRefuse()) {
            return;
        }
        busy = true;
        cancel = false;
        new Thread(new Runnable() {
            @Override
            public void run() {
                StringBuilder sb = new StringBuilder();
                try {
                    String[] n = {"LEFT only", "RIGHT only", "BOTH"};
                    double[][] a = {{0.5, 0.0}, {0.0, 0.5}, {0.5, 0.5}};
                    for (int i = 0; i < 3 && !cancel; i++) {
                        prog = "tone: " + n[i];
                        post(done);
                        long[] r = play(48000, 1000.0, a[i][0], a[i][1], 1.2, 0.25f, null, done);
                        sb.append(n[i]).append(": played ").append(r[2]).append(" frames, underruns ").append(r[0]).append("\n");
                    }
                    sb.append("\nYou should have heard: left only, right only, then both. If a tone came from the wrong side, the DAC's channel order is swapped; use \"Swap left / right\" in DSP, or check the cable and amp.");
                } catch (Throwable t) {
                    sb.append("The DAC refused the test stream: ").append(t.getMessage());
                }
                tone = sb.toString();
                prog = "";
                busy = false;
                post(done);
            }
        }).start();
    }

    static void runSoak(final int secs, final Runnable done) {
        if (!idleOrRefuse()) {
            return;
        }
        busy = true;
        cancel = false;
        new Thread(new Runnable() {
            @Override
            public void run() {
                StringBuilder sb = new StringBuilder();
                try {
                    long[] r = play(48000, 440.0, 0.4, 0.4, secs, 0.04f, "soak", done);
                    boolean clean = r[0] == 0 && r[1] == 0;
                    sb.append(clean ? "[PASS] " : "[NOTE] ").append(secs).append(" s of continuous output, ").append(r[0]).append(" underruns, ").append(r[1]).append(" xruns\n");
                    sb.append("frames written ").append(r[2]).append("\n");
                    sb.append("device buffer ").append(r[3]).append(" frames (").append(Lab.f(r[3] * 1000.0 / 48000, 1)).append(" ms), ring ").append(r[4]).append(" frames (").append(Lab.f(r[4] * 1000.0 / 48000, 1)).append(" ms)\n");
                    sb.append(clean ? "The output path delivered every buffer on time." : "Dropouts happened: a larger buffer (Settings > Audio output) or fewer background apps may help.");
                    if (cancel) {
                        sb.insert(0, "Cancelled early.\n");
                    }
                } catch (Throwable t) {
                    sb.append("The DAC refused the test stream: ").append(t.getMessage());
                }
                soak = sb.toString();
                prog = "";
                busy = false;
                post(done);
            }
        }).start();
    }

    // ------------------------------------------------------------------ volume path
    static String volumePath() {
        Main M = Main.I;
        Engine e = M.e;
        AudioManager am = (AudioManager) M.getSystemService("audio");
        StringBuilder sb = new StringBuilder();
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC), max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        sb.append("Android music volume  ").append(cur).append(" of ").append(max).append(am.isVolumeFixed() ? "  (fixed by the device)" : "").append("\n");
        sb.append("Aura software volume  ").append(Math.round(e.vol * 100)).append(" %").append(e.liveOut != null && e.liveOut.mix ? "  (not applied in bit-perfect mode)" : "").append("\n");
        AudioDeviceInfo u = e.usb();
        if (u != null) {
            sb.append("DAC volume behaviour  ").append(am.isVolumeFixed() ? "fixed by the device" : "Android applies its music volume before the DAC (variable)").append("\n");
            UsbDesc d = UsbAn.model;
            if (d != null) {
                boolean hv = false;
                for (UsbDesc.Feat f : d.feats) {
                    hv |= f.volumeProgrammable;
                }
                sb.append("DAC hardware volume   ").append(hv ? "present (class feature unit)" : "none in the descriptors").append("\n");
            } else {
                sb.append("DAC hardware volume   unknown until the descriptors are read (USB DAC analyzer)\n");
            }
        } else {
            sb.append("DAC                   no USB DAC connected\n");
        }
        sb.append("\nFor a bit-perfect chain keep Aura's volume at 100 % and set the level on the DAC or amplifier. Android's own volume can still scale the signal before the DAC unless the device behaviour above says full.");
        return sb.toString();
    }

    static String live() {
        Main M = Main.I;
        Engine e = M.e;
        String in = Dac.oboeInfo(e);
        if (in.length() == 0) {
            return e.liveOut == null ? "No stream is running. Start playback to see the live output stream." : "The current output is not a native stream.";
        }
        long[] g = Lab.guard();
        Sink.Oboe o = Lab.oboe();
        StringBuilder sb = new StringBuilder(in.replace(';', '\n'));
        if (o != null) {
            sb.append("\nunderruns ").append(o.underruns());
        }
        if (g != null) {
            sb.append("\nblocks processed ").append(g[Nat.G_CHECKED]);
        }
        return sb.toString();
    }

    static String report() {
        return "AMP.C DAC output diagnostics\n\nFORMAT MATRIX\n" + matrix + "\n\nCHANNEL TEST\n" + tone + "\n\nSTABILITY\n" + soak + "\n\nVOLUME PATH\n" + volumePath() + "\n\nLIVE STREAM\n" + live();
    }

    // ------------------------------------------------------------------ screen
    static View screen() {
        final Main M = Main.I;
        final LinearLayout body = Lab.body();
        final TextView stat = Lab.text(""), mat = Lab.text(""), tn = Lab.text(""), sk = Lab.text(""), vol = Lab.text(""), lv = Lab.text(""), pr = Lab.text("");
        mat.setTypeface(android.graphics.Typeface.MONOSPACE);
        final Runnable[] refresh = {null};
        refresh[0] = new Runnable() {
            @Override
            public void run() {
                AudioDeviceInfo u = M.e.usb();
                stat.setText((u != null ? "output: USB DAC  " + u.getProductName() : "output: default (no USB DAC connected)") + "\n" + (M.e.liveOut != null ? "A track is playing: tests are locked until playback stops." : busy ? "A test is running." : "Ready. The tests open the output themselves."));
                pr.setText(prog.length() > 0 ? prog : (busy ? "working ..." : ""));
                pr.setVisibility(prog.length() > 0 || busy ? View.VISIBLE : View.GONE);
                mat.setText(matrix);
                tn.setText(tone);
                sk.setText(soak);
                vol.setText(volumePath());
                lv.setText(live());
            }
        };
        Lab.card(body, "STATUS", stat, pr, Lab.buttons(Y.btn("Cancel running test", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancel = true;
            }
        })));
        Lab.card(body, "FORMAT MATRIX", mat, Lab.buttons(Y.gbtn("Run format matrix", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runMatrix(refresh[0]);
            }
        })));
        Lab.card(body, "LEFT / RIGHT CHANNEL TEST", tn, Lab.buttons(Y.gbtn("Play channel test (quiet)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runTone(refresh[0]);
            }
        })));
        final int[] secs = {10, 30, 60};
        Lab.card(body, "STABILITY SOAK", Y.seg(new String[]{"10 s", "30 s", "60 s"}, soakSel, new Y.IntCb() {
            @Override
            public void on(int i) {
                soakSel = i;
            }
        }), sk, Lab.buttons(Y.gbtn("Run stability test (very quiet tone)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runSoak(secs[soakSel], refresh[0]);
            }
        })));
        Lab.card(body, "VOLUME PATH", vol);
        Lab.card(body, "LIVE OUTPUT STREAM", lv);
        Lab.card(body, "REPORT", Lab.buttons(Y.btn("Copy diagnostics report", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Lab.copy("AMP.C DAC diagnostics", report());
            }
        })));
        body.addView(Lab.note("Tests play very quiet tones. Keep the amplifier at a low level the first time. Results are for this DAC and this moment; run them again after changing cable, port or buffer settings."));
        return Lab.page("DAC DIAGNOSTICS", body, 500, refresh[0]);
    }
}
