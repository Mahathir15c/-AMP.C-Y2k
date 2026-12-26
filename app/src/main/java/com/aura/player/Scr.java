package com.aura.player;

import android.content.ContentValues;
import android.graphics.Bitmap;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioMixerAttributes;
import android.os.Debug;
import android.provider.MediaStore;
import android.view.Display;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.aura.player.Dsp;
import com.aura.player.Engine;
import com.aura.player.Spec;
import com.aura.player.Ui;
import com.aura.player.Y;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Settings and analysis screens (EQ, Output, DSP, Playback, Analysis, Library, Appearance & performance, Diagnostics, About). */
public class Scr {
    static final String[] PN = {"Flat", "Bass Boost", "Treble Boost", "Vocal", "Loudness", "Acoustic", "Electronic"};
    static final int[][] PV = {new int[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, new int[]{6, 5, 4, 2, 0, 0, 0, 0, 0, 0}, new int[]{0, 0, 0, 0, 0, 0, 2, 4, 5, 6}, new int[]{-2, -2, -1, 1, 3, 3, 2, 1, 0, -1}, new int[]{5, 3, 0, 0, -1, 0, -1, 0, 3, 5}, new int[]{3, 3, 2, 1, 1, 1, 2, 2, 2, 1}, new int[]{4, 3, 1, 0, -2, 2, 1, 2, 4, 5}};
    static int amode;
    public static Engine.T analyzeTrack;
    static volatile boolean busy;
    static volatile boolean cancel;
    static TextView cancelBtn;
    static Spec.Out last;
    static long lastCpu;
    static long lastWall;
    static LinearLayout res;
    static TextView status;

    static Main M() {
        return Main.I;
    }

    static int dp(float f) {
        return Y.dp(f);
    }

    /** Analysis screen. */
    static View analyze() {
        M();
        LinearLayout col = Y.col();
        col.addView(Y.bar("ANALYZE", null, null, Y.ibtn("ic_down", 40, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Scr.export();
        } })));
        LinearLayout col2 = Y.col();
        col2.setPadding(dp(10.0f), dp(8.0f), dp(10.0f), dp(6.0f));
        col2.addView(Y.seg(new String[]{"Fidelity", "Mastering", "Spectrum"}, amode, new Y.IntCb() {
            @Override
            public void on(int i) {
                Scr.amode = i;
                Scr.render();
            }
        }));
        LinearLayout row = Y.row();
        row.setPadding(0, dp(8.0f), 0, 0);
        row.addView(Y.gbtn("Analyze playing track", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            if (StreamPlayer.active()) {
                Main.I.flash("Online songs can't be analysed");
                return;
            }
            Scr.analyzeTrack = null;
            Scr.startAnalysis();
        } }), new LinearLayout.LayoutParams(0, -2, 1.0f));
        TextView btn = Y.btn("Export", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Scr.export();
        } });
        ((LinearLayout.LayoutParams) btn.getLayoutParams()).leftMargin = dp(6.0f);
        row.addView(btn);
        col2.addView(row);
        col2.addView(Y.btn("STEM Lab - separate vocals, drums, bass", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Main.I.push(StemLab.screen());
        } }), Y.lp(-1, -2, 6.0f));
        status = Y.t("", 12.0f, Y.LF, true);
        Y.lcd(status, 8.0f);
        status.setPadding(dp(10.0f), dp(8.0f), dp(10.0f), dp(8.0f));
        status.setVisibility(8);
        col2.addView(status, Y.lp(-1, -2, 8.0f));
        cancelBtn = Y.btn("Cancel analysis", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Scr.cancel = true;
        } });
        cancelBtn.setVisibility(8);
        col2.addView(cancelBtn, Y.lp(-1, -2, 6.0f));
        col.addView(col2);
        res = Y.col();
        res.setPadding(dp(8.0f), 0, dp(8.0f), dp(10.0f));
        col.addView(Y.scroll(res), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        render();
        return col;
    }

    /** Runs Spec analysis on the current track in a background thread. */
    public static void startAnalysis() {
        Main M = M();
        Engine.T cur = analyzeTrack != null ? analyzeTrack : M.e.cur();
        if (cur == null) {
            M.flash("PICK OR PLAY A TRACK FIRST");
            return;
        }
        if (!busy) {
            busy = true;
            cancel = false;
            status.setVisibility(0);
            status.setText("ANALYZING  " + cur.title + "\n0%");
            cancelBtn.setVisibility(0);
            new Thread(new AnalysisTask(M, cur)).start();
            return;
        }
        M.flash("ANALYSIS RUNNING");
    }

    /** Background task that runs the analysis (was Scr$6). */
    static class AnalysisTask implements Runnable {
        Main val$m;
        Engine.T val$t;

        AnalysisTask(Main main, Engine.T t) {
            this.val$m = main;
            this.val$t = t;
        }

        @Override
        public void run() {
            try {
                final Spec.Out run = Spec.run(this.val$m, this.val$t.u, this.val$t.title, new Spec.CB() {
                    @Override
                    public boolean cancelled() {
                        return Scr.cancel;
                    }

                    @Override
                    public void p(final int i) {
                        AnalysisTask.this.val$m.h.post(new java.lang.Runnable() { @Override public void run() {
                            if (Scr.status != null) {
                                Scr.status.setText("ANALYZING  " + AnalysisTask.this.val$t.title + "\n" + i + "%  (decoded PCM, offline)");
                            }
                        } });
                    }
                });
                this.val$m.h.post(new java.lang.Runnable() { @Override public void run() {
                    Scr.last = run;
                    Scr.busy = false;
                    Scr.status.setVisibility(8);
                    Scr.cancelBtn.setVisibility(8);
                    Scr.render();
                } });
            } catch (Throwable th) {
                this.val$m.h.post(new java.lang.Runnable() { @Override public void run() {
                    Scr.busy = false;
                    Scr.status.setText("ANALYSIS STOPPED: " + th.getMessage());
                    Scr.cancelBtn.setVisibility(8);
                } });
            }
        }
    }

    static TextView note(String str) {
        TextView t = Y.t(str, 12.0f, Y.INK2, false);
        t.setPadding(dp(12.0f), dp(6.0f), dp(12.0f), dp(8.0f));
        return t;
    }

    static Ui.Panel card(String str) {
        return Y.panel(1, false);
    }

    static void section(LinearLayout linearLayout, String str, View... viewArr) {
        if (str != null && str.length() > 0) {
            TextView t = Y.t(str, 12.0f, Y.LF, true);
            Y.lcd(t, 6.0f);
            t.setPadding(dp(10.0f), dp(5.0f), dp(10.0f), dp(5.0f));
            linearLayout.addView(t, Y.lp(-1, -2, 10.0f));
        }
        Ui.Panel panel = Y.panel(1, false);
        LinearLayout col = Y.col();
        col.setPadding(0, dp(4.0f), 0, dp(4.0f));
        for (int i = 0; i < viewArr.length; i++) {
            if (i > 0) {
                col.addView(Y.divider());
            }
            col.addView(viewArr[i]);
        }
        panel.addView(col);
        linearLayout.addView(panel, Y.lp(-1, -2, 4.0f));
    }

    static String f1(double d) {
        return (Double.isNaN(d) || d <= -199.0d) ? "—" : String.format("%.1f", Double.valueOf(d));
    }

    /** Renders analysis results. */
    static void render() {
        if (res != null) {
            res.removeAllViews();
            M();
            if (amode == 2) {   // OG67: Spectrum page has two tabs; 3D is live and needs no analysis
                res.addView(Y.seg(new String[]{"Spectrum", "Spectrum 3D"}, Spec3D.active ? 1 : 0, new Y.IntCb() {
                    @Override
                    public void on(int i) {
                        Spec3D.active = i == 1;
                        Scr.render();
                    }
                }), Y.lp(-1, -2, 4.0f));
                if (Spec3D.active) {
                    Spec3D.render(res);
                    return;
                }
            }
            if (last != null) {
                Spec.Out out = last;
                Dsp.Result result = out.r;
                TextView line = Y.line(out.title, 14.0f, Y.INK, true);
                line.setPadding(dp(4.0f), dp(10.0f), dp(4.0f), 0);
                res.addView(line);
                if (amode == 0) {
                    fidelity(out, result);
                    return;
                } else if (amode == 2) {
                    AdvUi.render(res, out);   // 10.9: whole-file spectrum, spectrogram, levels, stereo
                    return;
                } else {
                    mastering(out, result);
                    return;
                }
            }
            Ui.Panel panel = Y.panel(2, true);
            TextView t = Y.t("NO ANALYSIS YET\n\nPlay a track and press “Analyze playing track”, or use ⋮ › Analyze Audio on any song. The analysis decodes the real audio, so it works without playing the song.", 12.0f, Y.LF, true);
            t.setPadding(dp(16.0f), dp(16.0f), dp(16.0f), dp(16.0f));
            panel.addView(t);
            res.addView(panel, Y.lp(-1, -2, 8.0f));
        }
    }

    static String bitsText(Dsp.Result result) {
        return result.effBits > 0 ? result.effBits + "-bit grid" : result.effBits < 0 ? "continuous (float)" : "n/a";
    }

    /** Fidelity card. */
    static void fidelity(Spec.Out out, Dsp.Result result) {
        int i;
        Main M = M();
        Ui.Panel panel = Y.panel(2, true);
        LinearLayout col = Y.col();
        col.setPadding(dp(16.0f), dp(14.0f), dp(16.0f), dp(14.0f));
        if (result.cls == 1) {
            i = Y.LF;
        } else {
            i = result.cls == 5 ? -10934 : Y.BAD;
        }
        col.addView(Y.t(result.clsName.toUpperCase(), 15.0f, i, true));
        col.addView(Y.t("Declared: " + out.codec + " · " + (out.rate / 1000.0f) + " kHz" + (out.declBits > 0 ? " / " + out.declBits + "-bit" : ""), 12.0f, -6567078, true), Y.lp(-1, -2, 8.0f));
        col.addView(Y.t("Measured: " + bitsText(result) + " · content to " + String.format("%.1f", Float.valueOf(result.cutoff / 1000.0f)) + " kHz", 12.0f, -6567078, true), Y.lp(-1, -2, 3.0f));
        col.addView(Y.t("Indicators triggered: " + result.triggered + " of " + result.checks + " (not a probability)", 12.0f, -6567078, true), Y.lp(-1, -2, 3.0f));
        col.addView(Y.btn("How this is decided", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Y.msg("HOW THE CLASSIFICATION WORKS", "Six checks are run on the decoded audio:\n\n1 Abrupt spectral cliff below 20.5 kHz (drop of 30 dB or more across 1 kHz)\n2 Fixed frequency ceiling across the whole track\n3 Cut-off sitting on a common encoder low-pass (15.5–20 kHz)\n4 Abrupt level steps inside the spectrum\n5 Sample rate far above the content bandwidth (upsampling)\n6 Declared bit depth larger than the bits actually used\n\nThe result is a rule-based class, not a probability:\n• none triggered → No suspicious evidence\n• 1–2 weak signs → Possible lossy-source\n• 3+ signs → Strong evidence\n• check 5 or 6 → Suspicious upsampling\n• codec itself lossy → Strong evidence (certain)\n• sample rate ≤ 40 kHz or clip too short → Inconclusive\n\nLimits: a lossy file can be converted to FLAC, a 24-bit FLAC can hold 16-bit audio, and a 192 kHz file can be an upsampled 44.1 kHz source. A natural-looking spectrum never proves a lossless master.");
        } }), Y.lp(-1, -2, 10.0f));
        panel.addView(col);
        res.addView(panel, Y.lp(-1, -2, 8.0f));
        LinearLayout row = Y.row();
        row.addView(cell("BIT DEPTH", bitsText(result), result.effBits > 0 ? "decoded sample grid" : ""), new LinearLayout.LayoutParams(0, -2, 1.0f));
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(0, -2, 1.0f);
        layoutParams.leftMargin = dp(8.0f);
        row.addView(cell("BANDWIDTH", String.format("%.1f kHz", Float.valueOf(result.cutoff / 1000.0f)), "measured cut-off"), layoutParams);
        res.addView(row, Y.lp(-1, -2, 8.0f));
        LinearLayout row2 = Y.row();
        row2.addView(cell("SOUNDSTAGE", String.format("%+.2f", Double.valueOf(result.corr)), "stereo correlation"), new LinearLayout.LayoutParams(0, -2, 1.0f));
        LinearLayout.LayoutParams layoutParams2 = new LinearLayout.LayoutParams(0, -2, 1.0f);
        layoutParams2.leftMargin = dp(8.0f);
        row2.addView(cell("DC BIAS", f1(Math.max(result.dcL, result.dcR)) + " dBFS", "channel offset"), layoutParams2);
        res.addView(row2, Y.lp(-1, -2, 8.0f));
        TextView t = Y.t("SPECTRUM · avg (green) + peak-hold (white) · touch to inspect · pinch to zoom · double-tap resets", 10.0f, Y.INK2, true);
        t.setPadding(dp(4.0f), dp(10.0f), dp(4.0f), dp(4.0f));
        res.addView(t);
        Ui.SpecView specView = new Ui.SpecView(M);
        specView.data(result.avgDb, result.pkDb, out.rate);
        res.addView(specView, new LinearLayout.LayoutParams(-1, dp(250.0f)));
        TextView t2 = Y.t("SPECTROGRAM · frequency vs time (linear)", 10.0f, Y.INK2, true);
        t2.setPadding(dp(4.0f), dp(12.0f), dp(4.0f), dp(4.0f));
        res.addView(t2);
        ImageView imageView = new ImageView(M);
        imageView.setAdjustViewBounds(true);
        imageView.setImageBitmap(out.img);
        Y.lcd(imageView, 8.0f);
        res.addView(imageView, new LinearLayout.LayoutParams(-1, -2));
        res.addView(Y.btn("Save spectrogram PNG", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Scr.savePng();
        } }), Y.lp(-1, -2, 6.0f));
        long j = out.dur > 0.0d ? (long) ((out.size * 8) / out.dur) : 0L;
        LinearLayout linearLayout = res;
        View[] viewArr = new View[8];
        viewArr[0] = Y.rowInfo("Codec", out.codec);
        viewArr[1] = Y.rowInfo("Decoder", out.decoder);
        viewArr[2] = Y.rowInfo("Size", String.format("%.2f MB", Double.valueOf(out.size / 1048576.0d)));
        viewArr[3] = Y.rowInfo("Duration", M.fmt((long) (out.dur * 1000.0d)));
        viewArr[4] = Y.rowInfo("Sample rate", out.rate + " Hz");
        viewArr[5] = Y.rowInfo("Declared bit depth", out.declBits > 0 ? out.declBits + "-bit" : "not in header");
        viewArr[6] = Y.rowInfo("Channels", String.valueOf(out.ch));
        viewArr[7] = Y.rowInfo("Average bitrate", j > 0 ? (j / 1000) + " kbps" : "—");
        section(linearLayout, "FILE (declared)", viewArr);
        section(res, "MEASURED (decoded audio)", Y.rowInfo("Decoded format", out.pcm + " (decoder output)"), Y.rowInfo("Effective bit depth", bitsText(result)), Y.rowInfo("Sample peak", f1(result.samplePk) + " dBFS"), Y.rowInfo("True peak (4× oversampled)", f1(result.tp) + " dBTP"), Y.rowInfo("RMS", f1(result.rms) + " dBFS"), Y.rowInfo("Crest factor", f1(result.crest) + " dB"), Y.rowInfo("Dynamic range (approx.)", f1(result.dr) + " dB"), Y.rowInfo("Noise floor (quietest 5%)", f1(result.noiseFloor) + " dBFS"), Y.rowInfo("Level above cut-off", f1(result.spectralFloor) + " dB"), Y.rowInfo("DC offset L / R", f1(result.dcL) + " / " + f1(result.dcR) + " dBFS"), Y.rowInfo("Channel imbalance", String.format("%+.2f dB", Double.valueOf(result.imbal))), Y.rowInfo("Clipped samples", result.clip + " (" + result.runs + " runs)"), Y.rowInfo("Hard discontinuities", String.valueOf(result.jumps)), Y.rowInfo("Digital-silence blocks", String.valueOf(result.silentBlocks)));
        LinearLayout col2 = Y.col();
        col2.setPadding(dp(12.0f), dp(8.0f), dp(12.0f), dp(8.0f));
        Iterator<String> it = result.okEv.iterator();
        while (it.hasNext()) {
            col2.addView(Y.t("✓ " + it.next(), 12.0f, Y.INK, false), Y.lp(-1, -2, 4.0f));
        }
        Iterator<String> it2 = result.badEv.iterator();
        while (it2.hasNext()) {
            col2.addView(Y.t("⚠ " + it2.next(), 12.0f, -8775158, false), Y.lp(-1, -2, 4.0f));
        }
        section(res, "EVIDENCE — " + result.okEv.size() + " natural · " + result.badEv.size() + " suspect", col2);
        res.addView(note("A spectrum cannot prove the provenance of a master. These results are evidence, not a verdict."));
    }

    static View cell(String str, String str2, String str3) {
        Ui.Panel panel = Y.panel(2, false);
        LinearLayout col = Y.col();
        col.setPadding(dp(12.0f), dp(10.0f), dp(12.0f), dp(10.0f));
        col.addView(Y.t(str, 10.0f, -6567078, true));
        col.addView(Y.line(str2, 15.0f, Y.LF, true), Y.lp(-1, -2, 4.0f));
        if (str3.length() > 0) {
            col.addView(Y.t(str3, 10.0f, -8410806, true), Y.lp(-1, -2, 2.0f));
        }
        panel.addView(col);
        return panel;
    }

    /** Mastering / loudness card. */
    static void mastering(Spec.Out out, Dsp.Result result) {
        double d = M().sp.getInt("tol", 8);
        ArrayList arrayList = new ArrayList();
        ArrayList arrayList2 = new ArrayList();
        arrayList.add(new StringBuilder().append("Clipping: ").append((result.clip != 0 || result.tp > 0.0d) ? result.clip + " clipped samples (" + result.runs + " runs). True peak " + f1(result.tp) + " dBTP" + (result.tp > 0.0d ? " exceeds 0 dBTP and may clip after conversion." : ".") : "No clipped samples; true peak " + f1(result.tp) + " dBTP.").toString());
        if (result.clip > 0 || result.tp > 0.0d) {
            arrayList2.add("Check for clipping; leave 1 dB of true-peak headroom if the file will be re-encoded.");
        }
        arrayList.add("Heavily compressed or limited: " + ((result.dr > 8.0d ? 1 : (result.dr == 8.0d ? 0 : -1)) < 0 || (result.plr > 8.0d ? 1 : (result.plr == 8.0d ? 0 : -1)) < 0 ? "Possibly. DR " + f1(result.dr) + " dB, peak-to-loudness " + f1(result.plr) + " dB." : "Not obviously. DR " + f1(result.dr) + " dB, peak-to-loudness " + f1(result.plr) + " dB."));
        arrayList.add("Dynamic range unusually low: " + (result.dr < 6.0d ? "Yes (" + f1(result.dr) + " dB)." : "No (" + f1(result.dr) + " dB)."));
        arrayList.add("Loudness: " + f1(result.integ) + " LUFS" + (result.integ > -9.0d ? " — louder than common streaming targets (about -14 LUFS)." : result.integ < -20.0d ? " — quiet; playback gain will be needed." : " — within a typical range."));
        if (result.integ > -9.0d) {
            arrayList2.add("Very loud master: streaming services will turn it down; compare with a reference master.");
        }
        boolean z = result.corr < 0.2d || result.monoLoss < -3.0d || (result.blocks > 0 && result.negBlocks * 10 > result.blocks);
        arrayList.add("Possible phase problems: " + (z ? "Possibly. Correlation " + String.format("%+.2f", Double.valueOf(result.corr)) + ", mono-sum change " + f1(result.monoLoss) + " dB." : "None obvious. Correlation " + String.format("%+.2f", Double.valueOf(result.corr)) + "."));
        if (z) {
            arrayList2.add("Investigate stereo phase; check how the track sounds summed to mono.");
        }
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (true) {
            int i2 = i;
            if (i2 >= 8) {
                break;
            }
            double d2 = result.bandRel[i2] - Dsp.BREF[i2];
            if (!Double.isNaN(d2) && Math.abs(d2) > d) {
                sb.append(sb.length() > 0 ? ", " : "").append(Dsp.BAND[i2]).append(d2 > 0.0d ? " high" : " low");
                if (i2 == 1 && d2 > 0.0d) {
                    arrayList2.add("Bass is strong relative to the mids; consider a gentle low-shelf cut if it sounds boomy.");
                }
                if (i2 == 4 && d2 > 0.0d) {
                    arrayList2.add("Upper mids are prominent; review for harshness.");
                }
                if (i2 >= 6 && d2 < 0.0d) {
                    arrayList2.add("High frequencies are quiet; the track may sound dull.");
                }
            }
            i = i2 + 1;
        }
        arrayList.add("Unusual frequency balance: " + (sb.length() == 0 ? "No (all bands within ±" + ((int) d) + " dB of the reference)." : ((Object) sb) + " (outside ±" + ((int) d) + " dB of the reference)."));
        arrayList.add("Signs of poor encoding: " + (result.cls == 1 ? "None detected." : result.cls == 5 ? "Inconclusive." : "Possible; see the Fidelity tab (" + result.clsName + ")."));
        LinearLayout col = Y.col();
        col.setPadding(dp(12.0f), dp(8.0f), dp(12.0f), dp(8.0f));
        Iterator it = arrayList.iterator();
        while (it.hasNext()) {
            col.addView(Y.t("• " + ((String) it.next()), 12.0f, Y.INK, false), Y.lp(-1, -2, 5.0f));
        }
        section(res, "MASTERING REPORT", col);
        section(res, "LOUDNESS (ITU-R BS.1770 / EBU R128)", Y.rowInfo("Integrated", f1(result.integ) + " LUFS"), Y.rowInfo("Short-term max (3 s)", f1(result.shortMax) + " LUFS"), Y.rowInfo("Momentary max (400 ms)", f1(result.momMax) + " LUFS"), Y.rowInfo("Loudness range (LRA)", f1(result.lra) + " LU"), Y.rowInfo("True peak", f1(result.tp) + " dBTP"), Y.rowInfo("RMS", f1(result.rms) + " dBFS"), Y.rowInfo("Peak-to-loudness ratio", f1(result.plr) + " dB"));
        LinearLayout linearLayout = res;
        View[] viewArr = new View[5];
        viewArr[0] = Y.rowInfo("Dynamic range (approx.)", f1(result.dr) + " dB");
        viewArr[1] = Y.rowInfo("Crest factor (whole track)", f1(result.crest) + " dB");
        viewArr[2] = Y.rowInfo("Average short-block crest", f1(result.blockCrest) + " dB");
        viewArr[3] = Y.rowInfo("Transient preservation", result.blockCrest > 12.0d ? "good" : result.blockCrest > 9.0d ? "moderate" : "flattened");
        viewArr[4] = Y.rowInfo("Clipped samples", String.valueOf(result.clip));
        section(linearLayout, "DYNAMICS", viewArr);
        LinearLayout col2 = Y.col();
        col2.setPadding(dp(12.0f), dp(8.0f), dp(12.0f), dp(8.0f));
        for (int i3 = 0; i3 < 8; i3++) {
            col2.addView(bandRow(i3, result, d));
        }
        col2.addView(Y.t("Levels are average-spectrum dB relative to the midrange band. The reference is a heuristic for typical popular music (tolerance ±" + ((int) d) + " dB, adjustable in Settings › Analysis). Artistic choices are not defects.", 10.0f, Y.INK2, false), Y.lp(-1, -2, 6.0f));
        section(res, "FREQUENCY BALANCE", col2);
        LinearLayout linearLayout2 = res;
        View[] viewArr2 = new View[5];
        viewArr2[0] = Y.rowInfo("Correlation", String.format("%+.2f", Double.valueOf(result.corr)));
        viewArr2[1] = Y.rowInfo("Stereo width (side/mid)", f1(result.widthDb) + " dB");
        viewArr2[2] = Y.rowInfo("Mono compatibility", f1(result.monoLoss) + " dB vs L/R average");
        viewArr2[3] = Y.rowInfo("Channel imbalance", String.format("%+.2f dB", Double.valueOf(result.imbal)));
        viewArr2[4] = Y.rowInfo("Out-of-phase passages", result.blocks > 0 ? result.negBlocks + " of " + result.blocks + " blocks" : "—");
        section(linearLayout2, "STEREO AND PHASE", viewArr2);
        if (!arrayList2.isEmpty()) {
            LinearLayout col3 = Y.col();
            col3.setPadding(dp(12.0f), dp(8.0f), dp(12.0f), dp(8.0f));
            Iterator it2 = arrayList2.iterator();
            while (it2.hasNext()) {
                col3.addView(Y.t("→ " + ((String) it2.next()), 12.0f, Y.INK, false), Y.lp(-1, -2, 4.0f));
            }
            section(res, "OPTIONAL SUGGESTIONS", col3);
        }
        res.addView(note("Nothing here changes your file. Any corrective processing (EQ, gain) is optional and reversible."));
    }

    static View bandRow(int i, Dsp.Result result, double d) {
        LinearLayout row = Y.row();
        row.setPadding(0, dp(3.0f), 0, dp(3.0f));
        row.addView(Y.t(Dsp.BAND[i], 11.0f, Y.INK, true), new LinearLayout.LayoutParams(dp(92.0f), -2));
        double d2 = result.bandRel[i];
        boolean isNaN = Double.isNaN(d2);
        LinearLayout linearLayout = new LinearLayout(M());
        Y.lcd(linearLayout, 4.0f);
        linearLayout.setPadding(dp(2.0f), dp(2.0f), dp(2.0f), dp(2.0f));
        float max = isNaN ? 0.0f : (float) Math.max(0.02d, Math.min(1.0d, (40.0d + d2) / 60.0d));
        View view = new View(M());
        Th.bc(view, -4784325);
        View view2 = new View(M());
        linearLayout.addView(view, new LinearLayout.LayoutParams(0, dp(10.0f), max));
        linearLayout.addView(view2, new LinearLayout.LayoutParams(0, dp(10.0f), 1.0f - max));
        row.addView(linearLayout, new LinearLayout.LayoutParams(0, -2, 1.0f));
        double d3 = d2 - Dsp.BREF[i];
        String str = isNaN ? "n/a" : Math.abs(d3) <= d ? "OK" : d3 > 0.0d ? "HIGH" : "LOW";
        TextView t = Y.t(isNaN ? "—" : String.format("%+.0f dB %s", Double.valueOf(d2), str), 11.0f, (isNaN || str.equals("OK")) ? Y.INK : -8775158, true);
        t.setGravity(8388613);
        row.addView(t, new LinearLayout.LayoutParams(dp(92.0f), -2));
        return row;
    }

    /** Saves the analysis as a PNG. */
    static void savePng() {
        Main M = M();
        if (last != null) {
            try {
                ContentValues contentValues = new ContentValues();
                contentValues.put("_display_name", last.title + "-spectrogram.png");
                contentValues.put("mime_type", "image/png");
                contentValues.put("relative_path", "Pictures/AMP.C");
                OutputStream openOutputStream = M.getContentResolver().openOutputStream(M.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues));
                last.img.compress(Bitmap.CompressFormat.PNG, 100, openOutputStream);
                openOutputStream.close();
                M.flash("SAVED TO PICTURES/AMP.C");
            } catch (Exception e) {
                M.flash("SAVE FAILED");
            }
        }
    }

    /** Plain-text analysis report. */
    static String reportText() {
        Spec.Out out = last;
        Dsp.Result result = out.r;
        StringBuilder sb = new StringBuilder("AMP.C — AUDIO ANALYSIS REPORT\n" + out.title + "\n\n");
        sb.append("FIDELITY\nClassification: ").append(result.clsName).append("\nIndicators triggered: ").append(result.triggered).append(" of ").append(result.checks).append(" (rule-based, not a probability)\n");
        Iterator<String> it = result.okEv.iterator();
        while (it.hasNext()) {
            sb.append("  + ").append(it.next()).append('\n');
        }
        Iterator<String> it2 = result.badEv.iterator();
        while (it2.hasNext()) {
            sb.append("  ! ").append(it2.next()).append('\n');
        }
        sb.append("\nFILE\nCodec ").append(out.codec).append(" · decoder ").append(out.decoder).append("\nRate ").append(out.rate).append(" Hz · channels ").append(out.ch).append(" · declared bits ").append(out.declBits).append(" · decoded as ").append(out.pcm).append("\nDuration ").append(String.format("%.1f s", Double.valueOf(out.dur))).append(" · size ").append(out.size).append(" bytes\n");
        sb.append("\nMEASURED\nEffective bit depth ").append(bitsText(result)).append("\nSample peak ").append(f1(result.samplePk)).append(" dBFS · true peak ").append(f1(result.tp)).append(" dBTP · RMS ").append(f1(result.rms)).append(" dBFS\nCrest ").append(f1(result.crest)).append(" dB · DR ").append(f1(result.dr)).append(" dB · noise floor ").append(f1(result.noiseFloor)).append(" dBFS\nCut-off ").append(String.format("%.1f kHz", Float.valueOf(result.cutoff / 1000.0f))).append(" · drop ").append(String.format("%.0f dB/kHz", Float.valueOf(result.drop))).append(" · clipped ").append(result.clip).append("\n");
        sb.append("\nMASTERING\nIntegrated ").append(f1(result.integ)).append(" LUFS · LRA ").append(f1(result.lra)).append(" LU · short-term max ").append(f1(result.shortMax)).append(" · momentary max ").append(f1(result.momMax)).append("\nCorrelation ").append(String.format("%+.2f", Double.valueOf(result.corr))).append(" · width ").append(f1(result.widthDb)).append(" dB · mono change ").append(f1(result.monoLoss)).append(" dB\nBand levels relative to mids: ");
        for (int i = 0; i < 8; i++) {
            sb.append(Dsp.BAND[i]).append(' ').append(f1(result.bandRel[i])).append("  ");
        }
        sb.append("\n\nThis is a probabilistic assessment. A lossy file can be converted to FLAC and genuine lossless recordings can have limited high-frequency content.\n");
        return sb.toString();
    }

    /** Shares the analysis report. */
    static void export() {
        Main M = M();
        if (last != null) {
            try {
                ContentValues contentValues = new ContentValues();
                contentValues.put("_display_name", last.title + "-analysis-report.txt");
                contentValues.put("mime_type", "text/plain");
                contentValues.put("relative_path", "Download/AMP.C");
                OutputStream openOutputStream = M.getContentResolver().openOutputStream(M.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues));
                openOutputStream.write(reportText().getBytes("UTF-8"));
                openOutputStream.close();
                M.flash("REPORT SAVED TO DOWNLOAD/AMP.C");
                return;
            } catch (Exception e) {
                M.flash("EXPORT FAILED");
                return;
            }
        }
        M.flash("RUN AN ANALYSIS FIRST");
    }

    /** Persists the 10-band EQ. */
    public static void saveEq() {
        Main M = M();
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (true) {
            int i2 = i;
            if (i2 >= 10) {
                M.sp.edit().putString("eq", sb.toString()).apply();
                return;
            } else {
                sb.append(i2 > 0 ? "," : "").append((int) M.e.eq[i2]);
                i = i2 + 1;
            }
        }
    }

    // ---- 10.9: one shared EQ state. The Home equalizer and the Equalizer / Presets screen used to keep their own copies of the slider
    // positions, so a preset or a reset made in the Presets screen never reached the Home sliders (they only refreshed on a track change). ----
    static final ArrayList<Runnable> EQ_SYNC = new ArrayList<Runnable>();

    /** Registers a UI refresher (re-reads engine.eq, eqOn and the preset name). It is removed again when the view is detached. */
    static void eqBind(final View v, final Runnable r) {
        EQ_SYNC.add(r);
        v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View x) {
            }

            @Override
            public void onViewDetachedFromWindow(View x) {
                EQ_SYNC.remove(r);
            }
        });
    }

    /** Tells every visible EQ screen (Home sliders, Equalizer screen) to re-read the engine values. UI only; nothing is written here. */
    static void eqChanged() {
        ArrayList<Runnable> copy = new ArrayList<Runnable>(EQ_SYNC);
        for (Runnable r : copy) {
            try {
                r.run();
            } catch (Throwable t) {
                // a refresher of a screen that is going away must never break the others
            }
        }
    }

    /** Applies 10 band gains in one place: engine, saved setting, preset name, and every visible EQ screen. */
    static void eqApply(int[] gains, String name) {
        Main M = M();
        for (int i = 0; i < 10; i++) {
            M.e.eq[i] = i < gains.length ? gains[i] : 0.0f;
        }
        M.e.eqVer++;
        saveEq();
        M.sp.edit().putString("eqn", name).apply();
        eqChanged();
    }

    /** Resets the 10-band equalizer to flat (Home "Reset" button, Equalizer screen "Reset flat"). */
    static void eqReset() {
        eqApply(new int[10], "Flat");
    }

    /** Loads user EQ presets. */
    static Map<String, int[]> userPresets() {
        LinkedHashMap linkedHashMap = new LinkedHashMap();
        String string = M().sp.getString("eqp", "");
        if (string.length() != 0) {
            for (String str : string.split("\n")) {
                String[] split = str.split("\t");
                if (split.length == 2) {
                    String[] split2 = split[1].split(",");
                    int[] iArr = new int[10];
                    for (int i = 0; i < 10; i++) {
                        try {
                            iArr[i] = Integer.parseInt(split2[i]);
                        } catch (Exception e) {
                        }
                    }
                    linkedHashMap.put(split[0], iArr);
                }
            }
        }
        return linkedHashMap;
    }

    /** Saves user EQ presets. */
    static void storePresets(Map<String, int[]> map) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, int[]> entry : map.entrySet()) {
            sb.append(sb.length() > 0 ? "\n" : "").append(entry.getKey().replace('\t', ' ')).append('\t');
            for (int i2 = 0; i2 < 10; i2++) {
                sb.append(i2 > 0 ? "," : "").append(entry.getValue()[i2]);
            }
        }
        M().sp.edit().putString("eqp", sb.toString()).apply();
    }

    /** 10-band graphic EQ screen. */
    static View eq() {
        final Main M = M();
        final Engine engine = M.e;
        LinearLayout col = Y.col();
        col.addView(Y.bar("EQUALIZER", "ic_back", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.pop();
        } }, new View[0]));
        LinearLayout col2 = Y.col();
        col2.setPadding(dp(10.0f), dp(8.0f), dp(10.0f), dp(10.0f));
        Ui.Panel panel = Y.panel(0, true);
        LinearLayout col3 = Y.col();
        col3.setPadding(dp(12.0f), dp(14.0f), dp(12.0f), dp(12.0f));
        LinearLayout row = Y.row();
        row.setGravity(16);
        row.addView(Y.t("10-BAND EQ", 14.0f, Y.INK, true), new LinearLayout.LayoutParams(0, -2, 1.0f));
        row.addView(Y.t("ENABLE ", 11.0f, Y.INK, true));
        final Ui.Tog eqTog = new Ui.Tog(M, engine.eqOn, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                engine.eqOn = z;
                M.sp.edit().putBoolean("eqOn", z).apply();
                engine.eqVer++;
                Scr.eqChanged();
            }
        });
        row.addView(eqTog);
        col3.addView(row);
        final TextView t = Y.t("PRESET: " + M.sp.getString("eqn", "Custom"), 12.0f, Y.LF, true);
        Y.lcd(t, 6.0f);
        t.setPadding(dp(10.0f), dp(7.0f), dp(10.0f), dp(7.0f));
        col3.addView(t, Y.lp(-1, -2, 8.0f));
        final TextView t2 = Y.t("", 11.0f, Y.INK2, true);
        col3.addView(t2, Y.lp(-1, -2, 6.0f));
        panel.addView(col3);
        col2.addView(panel);
        Ui.Panel panel2 = Y.panel(3, true);
        LinearLayout col4 = Y.col();
        col4.setPadding(dp(8.0f), dp(16.0f), dp(8.0f), dp(12.0f));
        LinearLayout row2 = Y.row();
        String[] strArr = {"31", "62", "125", "250", "500", "1K", "2K", "4K", "8K", "16K"};
        final Ui.VSlider[] vSliderArr = new Ui.VSlider[10];
        final TextView[] textViewArr = new TextView[10];
        final Runnable runnable = new java.lang.Runnable() { @Override public void run() {
            float f = 0.0f;
            for (float f2 : engine.eq) {
                f = Math.max(f, f2);
            }
            t2.setText("AUTO HEADROOM: -" + ((int) f) + " dB (applied when EQ is on; bypassed in bit-perfect)");
        } };
        for (int i_ = 0; i_ < 10; i_++) {
            final int i = i_;
            LinearLayout col5 = Y.col();
            col5.setGravity(1);
            textViewArr[i] = Y.t(String.format("%+d", Integer.valueOf((int) engine.eq[i])), 10.0f, Y.LF, true);
            col5.addView(textViewArr[i]);
            vSliderArr[i] = new Ui.VSlider(M);
            vSliderArr[i].set(engine.eq[i]);
            vSliderArr[i].cb = new Ui.VSlider.Cb() {
                @Override
                public void v(float f, boolean z) {
                    if (z) {
                        engine.eq[i] = f;
                        engine.eqVer++;
                        textViewArr[i].setText(String.format("%+d", Integer.valueOf((int) f)));
                        Scr.saveEq();
                        M.sp.edit().putString("eqn", "Custom").apply();
                        t.setText("PRESET: Custom");
                        runnable.run();
                        Scr.eqChanged();
                    }
                }
            };
            col5.addView(vSliderArr[i], new LinearLayout.LayoutParams(-1, dp(190.0f)));
            col5.addView(Y.t(strArr[i], 10.0f, Y.LF, true), Y.lp(-2, -2, 3.0f));
            row2.addView(col5, new LinearLayout.LayoutParams(0, -2, 1.0f));
        }
        col4.addView(row2);
        col4.addView(Y.t("+12 dB … −12 dB · tap or drag a slider · double precision filters, 1 dB steps", 10.0f, -8410806, true), Y.lp(-1, -2, 6.0f));
        panel2.addView(col4);
        col2.addView(panel2, Y.lp(-1, -2, 8.0f));
        runnable.run();
        // 10.9: UI-only refresher, also called when the Home equalizer changes something (and the other way round)
        final Runnable runnable2 = new java.lang.Runnable() { @Override public void run() {
            for (int i2 = 0; i2 < 10; i2++) {
                vSliderArr[i2].set(engine.eq[i2]);
                textViewArr[i2].setText(String.format("%+d", Integer.valueOf((int) engine.eq[i2])));
            }
            eqTog.setOn(engine.eqOn);
            runnable.run();
            t.setText("PRESET: " + M.sp.getString("eqn", "Custom"));
        } };
        Scr.eqBind(col, runnable2);
        LinearLayout row3 = Y.row();
        row3.addView(Y.gbtn("Load preset", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            final Map<String, int[]> userPresets = Scr.userPresets();
            final ArrayList arrayList = new ArrayList(Arrays.asList(Scr.PN));
            arrayList.addAll(userPresets.keySet());
            Y.list("Presets", (String[]) arrayList.toArray(new String[0]), new Y.IntCb() {
                @Override
                public void on(int i2) {
                    int[] iArr = i2 < Scr.PN.length ? Scr.PV[i2] : (int[]) userPresets.get(arrayList.get(i2));
                    Scr.eqApply(iArr, (String) arrayList.get(i2));   // engine + saved values + this screen + the Home sliders
                }
            });
        } }), new LinearLayout.LayoutParams(0, -2, 1.0f));
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(0, -2, 1.0f);
        layoutParams.leftMargin = dp(6.0f);
        row3.addView(Y.btn("Save as…", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Y.input("Save preset", "My preset", new Y.StrCb() {
                @Override
                public void on(String str) {
                    Map<String, int[]> userPresets = Scr.userPresets();
                    int[] iArr = new int[10];
                    for (int i2 = 0; i2 < 10; i2++) {
                        iArr[i2] = (int) engine.eq[i2];
                    }
                    userPresets.put(str, iArr);
                    Scr.storePresets(userPresets);
                    M.sp.edit().putString("eqn", str).apply();
                    t.setText("PRESET: " + str);
                    Scr.eqChanged();
                    M.flash("PRESET SAVED");
                }
            });
        } }), layoutParams);
        col2.addView(row3, Y.lp(-1, -2, 10.0f));
        LinearLayout row4 = Y.row();
        row4.addView(Y.btn("Rename", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            final String string = M.sp.getString("eqn", "Custom");
            final Map<String, int[]> userPresets = Scr.userPresets();
            if (userPresets.containsKey(string)) {
                Y.input("Rename preset", string, new Y.StrCb() {
                    @Override
                    public void on(String str) {
                        userPresets.put(str, (int[]) userPresets.remove(string));
                        Scr.storePresets(userPresets);
                        M.sp.edit().putString("eqn", str).apply();
                        t.setText("PRESET: " + str);
                        Scr.eqChanged();
                    }
                });
            } else {
                M.flash("ONLY SAVED PRESETS CAN BE RENAMED");
            }
        } }), new LinearLayout.LayoutParams(0, -2, 1.0f));
        LinearLayout.LayoutParams layoutParams2 = new LinearLayout.LayoutParams(0, -2, 1.0f);
        layoutParams2.leftMargin = dp(6.0f);
        row4.addView(Y.btn("Delete", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            String string = M.sp.getString("eqn", "Custom");
            Map<String, int[]> userPresets = Scr.userPresets();
            if (userPresets.remove(string) == null) {
                M.flash("ONLY SAVED PRESETS CAN BE DELETED");
                return;
            }
            Scr.storePresets(userPresets);
            M.sp.edit().putString("eqn", "Custom").apply();
            t.setText("PRESET: Custom");
            Scr.eqChanged();
            M.flash("PRESET DELETED");
        } }), layoutParams2);
        LinearLayout.LayoutParams layoutParams3 = new LinearLayout.LayoutParams(0, -2, 1.0f);
        layoutParams3.leftMargin = dp(6.0f);
        row4.addView(Y.btn("Reset flat", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Scr.eqReset();
        } }), layoutParams3);
        col2.addView(row4, Y.lp(-1, -2, 8.0f));
        col2.addView(note("Need filters with frequency, gain and Q? Use DSP Studio -> Parametric EQ. This classic Equalizer is separate from the DSP Studio Graphic EQ."), Y.lp(-1, -2, 4.0f));
        col.addView(Y.scroll(col2), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        return col;
    }

    /** Settings root list. */
    static View settings() {
        final Main M = M();
        LinearLayout col = Y.col();
        col.addView(Y.bar("SETTINGS", null, null, new View[0]));
        LinearLayout col2 = Y.col();
        col2.setPadding(dp(8.0f), dp(8.0f), dp(8.0f), dp(10.0f));
        Ui.Panel panel = Y.panel(1, false);
        LinearLayout col3 = Y.col();
        // 10.2: Equalizer, Parametric EQ and DSP were removed from this list. The home-screen Equalizer is the only classic EQ; the Parametric EQ, the stereo DSP and the Graphic EQ live in the DSP Studio tab.
        final String[][] strArr = {new String[]{"Audio output & USB DAC", "Bit-perfect, volume, device capabilities"}, new String[]{"Audio Lab", "Bit-perfect verification, signal path, clock drift, integrity, DSP recovery, DAC diagnostics"}, new String[]{"Playback", "Sleep timer, gapless, focus"}, new String[]{"Analysis & visualization", "FFT size, peak-hold, reference tolerance"}, new String[]{"Library", "Rescan, hidden tracks, history"}, new String[]{"Appearance & performance", "Theme, 3D effects, profiles, refresh rate, reduce motion"}, new String[]{"Diagnostics", "Live CPU, memory, underruns, DSP time"}, new String[]{"DXD & large WAV", "352.8 kHz – 1.536 MHz, RF64 / BW64 / Wave64, badge, rate cap"}, new String[]{"TIDAL account", "Sign in with your own TIDAL account"}, new String[]{"About", "Version and what is (not) included"}, new String[]{"DAC Control Center", "Live DAC status, requested vs actual output, real controls, USB descriptors"}};
        for (int i_ = 0; i_ < strArr.length; i_++) {
            final int i = i_;
            if (i > 0) {
                col3.addView(Y.divider());
            }
            col3.addView(Y.rowNav(strArr[i][0], strArr[i][1], new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                String name = strArr[i][0];
                M.push(name.equals("TIDAL account") ? Tidal.screen() : name.equals("Audio output & USB DAC") ? Scr.outScreen() : name.equals("Audio Lab") ? Lab.hub() : name.equals("Playback") ? Scr.playbackScreen() : name.equals("Analysis & visualization") ? Scr.analysisScreen() : name.equals("Library") ? Scr.libScreen() : name.equals("Appearance & performance") ? Scr.perfScreen() : name.equals("Diagnostics") ? Scr.diagScreen() : name.equals("DXD & large WAV") ? Dxd.settings() : name.equals("DAC Control Center") ? Dac.screen() : Scr.aboutScreen());
            } }));
        }
        panel.addView(col3);
        col2.addView(panel);
        col.addView(Y.scroll(col2), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        return col;
    }

    /** Sub-screen scaffold. */
    static View sub(String str, View... viewArr) {
        final Main M = M();
        LinearLayout col = Y.col();
        col.addView(Y.bar(str, "ic_back", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.pop();
        } }, new View[0]));
        LinearLayout col2 = Y.col();
        col2.setPadding(dp(8.0f), dp(8.0f), dp(8.0f), dp(10.0f));
        Ui.Panel panel = Y.panel(1, false);
        LinearLayout col3 = Y.col();
        col3.setPadding(0, dp(4.0f), 0, dp(4.0f));
        for (int i = 0; i < viewArr.length; i++) {
            if (i > 0) {
                col3.addView(Y.divider());
            }
            col3.addView(viewArr[i]);
        }
        panel.addView(col3);
        col2.addView(panel);
        col.addView(Y.scroll(col2), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        return col;
    }

    /** Describes the USB DAC. */
    static String dacInfo() {
        Main M = M();
        AudioDeviceInfo usb = M.e.usb();
        if (usb == null) {
            return "No USB DAC connected.\nAudio uses the float32 path through Android’s mixer.";
        }
        String valueOf = String.valueOf(usb.getProductName());
        StringBuilder sb = new StringBuilder("USB DAC: " + valueOf);
        boolean z = valueOf.toUpperCase().contains("TP35") || valueOf.toUpperCase().contains("EPZ");
        if (z) {
            sb.append("\n→ EPZ TP35 Pro recognised");
        }
        sb.append("\nRates Android reports: ").append(usb.getSampleRates().length == 0 ? "not listed" : Arrays.toString(usb.getSampleRates()));
        sb.append("\nChannels: ").append(Arrays.toString(usb.getChannelCounts()));
        sb.append("\nFormats: ");
        for (int i : usb.getEncodings()) {
            sb.append(Spec.encName(i)).append("; ");
        }
        try {
            AudioManager audioManager = (AudioManager) M.getSystemService("audio");
            StringBuilder sb2 = new StringBuilder();
            for (AudioMixerAttributes audioMixerAttributes : audioManager.getSupportedMixerAttributes(usb)) {
                if (audioMixerAttributes.getMixerBehavior() == 1) {
                    sb2.append(audioMixerAttributes.getFormat().getSampleRate()).append(" Hz/").append(Spec.encName(audioMixerAttributes.getFormat().getEncoding())).append("; ");
                }
            }
            sb.append("\nBit-perfect modes: ").append(sb2.length() == 0 ? "none offered" : sb2);
        } catch (Throwable th) {
        }
        if (z) {
            sb.append("\nThe TP35 Pro advertises PCM to 32-bit/384 kHz and DSD; what Android actually exposes is listed above. Its digital filters and DAC settings are changed with WalkPlay; Android has no standard control for them, so Aura sends no commands to the DAC.");
        }
        return sb.toString();
    }

    /** Output screen. */
    static View outScreen() {
        final Main M = M();
        final Engine engine = M.e;
        final TextView t = Y.t("", 12.0f, Y.INK, true);
        t.setPadding(dp(14.0f), dp(8.0f), dp(14.0f), dp(8.0f));
        final TextView t2 = Y.t(dacInfo(), 12.0f, Y.INK, true);
        t2.setPadding(dp(14.0f), dp(8.0f), dp(14.0f), dp(8.0f));
        t2.setLineSpacing(0.0f, 1.1f);
        final TextView t3 = Y.t("", 12.0f, Y.INK, true);
        t3.setPadding(dp(14.0f), dp(8.0f), dp(14.0f), dp(8.0f));
        t3.setLineSpacing(0.0f, 1.1f);
        Runnable runnable = new java.lang.Runnable() { @Override public void run() {
            t.setText((engine.path.length() == 0 ? "OUTPUT: idle" : engine.path) + "\nBIT-PERFECT: " + (engine.bpNote.length() > 0 ? engine.bpNote : "n/a") + "\nDSP: " + engine.proc());
            t2.setText(Scr.dacInfo());
            t3.setText(engine.nativeDetails());
        } };
        android.widget.LinearLayout nativeBox = Y.col();
        nativeBox.setPadding(dp(14.0f), dp(8.0f), dp(14.0f), dp(8.0f));
        nativeBox.addView(Y.t("Output engine (native Oboe)", 15.0f, Y.INK, false));
        nativeBox.addView(Y.seg(new String[]{"Oboe (auto)", "AudioTrack"}, M.sp.getInt("native_engine", 0), new Y.IntCb() {
            @Override
            public void on(int i) {
                M.sp.edit().putInt("native_engine", i).apply();
                if (engine.cur() != null) {
                    engine.restart();
                }
            }
        }), Y.lp(-1, -2, 6.0f));
        nativeBox.addView(Y.seg(new String[]{"Low latency", "Standard", "Power saving"}, M.sp.getInt("native_perf", 0), new Y.IntCb() {
            @Override
            public void on(int i) {
                M.sp.edit().putInt("native_perf", i).apply();
                if (engine.cur() != null) {
                    engine.restart();
                }
            }
        }), Y.lp(-1, -2, 6.0f));
        nativeBox.addView(Y.rowSwitch("Request exclusive mode", M.sp.getBoolean("native_excl", false), new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                M.sp.edit().putBoolean("native_excl", z).apply();
                if (engine.cur() != null) {
                    engine.restart();
                }
            }
        }, "Only a request: Android and the DAC driver decide. The granted mode is shown below and exclusive is never claimed unless Android reports it."));
        nativeBox.addView(Y.t("Oboe plays through AAudio with a native queue, the Parametric EQ and the soft limiter run inside the audio callback. If the native engine cannot open a stream exactly as requested, Aura falls back to AudioTrack and says so in the signal path. Bit-perfect streams use the standard (non-MMAP) path and are never resampled or converted by Oboe.", 12.0f, Y.INK2, false), Y.lp(-1, -2, 4.0f));
        android.widget.LinearLayout dsdBox = Y.col();
        dsdBox.setPadding(dp(14.0f), dp(8.0f), dp(14.0f), dp(8.0f));
        dsdBox.addView(Y.t("DSD playback (DSF / DFF)", 15.0f, Y.INK, false));
        dsdBox.addView(Y.seg(new String[]{"Auto", "PCM only"}, M.sp.getInt("dsd_mode", 0), new Y.IntCb() {
            @Override
            public void on(int i) {
                M.sp.edit().putInt("dsd_mode", i).apply();
                if (engine.cur() != null) {
                    engine.restart();
                }
            }
        }), Y.lp(-1, -2, 6.0f));
        dsdBox.addView(Y.t("Auto sends DoP (DSD over PCM) when a USB DAC grants Android’s bit-perfect mixer with a 32-bit or 24-bit format at 176.4 kHz or more (DSD64), up to your maximum output rate. Otherwise, and in PCM only, the DSD is converted to PCM with a linear-phase filter and the normal EQ and DSP apply. Your DAC must support DoP; pausing or seeking can make some DACs click.", 12.0f, Y.INK2, false), Y.lp(-1, -2, 4.0f));
        View sub = sub("OUTPUT & USB DAC", Y.rowNav("DAC Control Center", "Live status, requested vs actual, controls, USB descriptors", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.push(Dac.screen());
        } }), Y.rowSwitch("Bit-perfect output (USB DAC)", engine.bp, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                engine.bp = z;
                M.sp.edit().putBoolean("bp", z).apply();
                if (engine.cur() != null) {
                    engine.restart();
                }
            }
        }, "Requests Android’s bit-perfect mixer behavior for matching USB DAC formats. The platform and DAC determine whether it is honored; DSP, EQ and software volume are bypassed while active."), Y.rowSlider("Software volume (non-bit-perfect only)", new String[]{"%", "0"}, 100, (int) (engine.vol * 100.0f), new SoftVolumeCb(engine, M)), t, t2, dsdBox, nativeBox, t3, Y.rowInfo("DSD (DSF/DFF)", "DoP or PCM conversion"), Y.rowInfo("Other formats", "whatever this phone’s decoders support"), note("DSF and uncompressed DSDIFF (DFF) are read by Aura itself. DST-compressed DFF, APE and WavPack are not supported. In bit-perfect mode and for DoP, EQ, software volume and all other processing are bypassed."));
        Pl.bind(sub, runnable, null, null);
        runnable.run();
        return sub;
    }

    /** Software volume slider callback (was Scr$23). */
    static class SoftVolumeCb implements Y.IntCb {
        Engine val$e;
        Main val$m;

        SoftVolumeCb(Engine engine, Main main) {
            this.val$e = engine;
            this.val$m = main;
        }

        @Override
        public void on(int i) {
            this.val$e.setVol(i / 100.0f);
            this.val$m.sp.edit().putInt("vol", i).apply();
        }
    }

    /** Stereo DSP screen (preamp, balance, width, mono, swap, crossfeed, polarity). Since 10.2 it is opened only from the DSP Studio tab ("Spatial / crossfeed / stereo"); the Parametric EQ is Peq. */
    static View dspScreen() {
        final Main M = M();
        final Engine engine = M.e;
        return sub("DSP", Y.rowSlider("Preamp", new String[]{"% dB", "-12"}, 18, ((int) engine.pre) + 12, new Y.IntCb() {
            @Override
            public void on(int i) {
                engine.pre = i - 12;
                M.sp.edit().putInt("pre", i).apply();
            }
        }), Y.rowSlider("Balance (L ←→ R)", new String[]{"%", "-100"}, 200, ((int) (engine.bal * 100.0f)) + 100, new Y.IntCb() {
            @Override
            public void on(int i) {
                engine.bal = (i - 100) / 100.0f;
                M.sp.edit().putInt("bal", i).apply();
            }
        }), Y.rowSlider("Stereo width", new String[]{"%", "0"}, 200, (int) (engine.width * 100.0f), new Y.IntCb() {
            @Override
            public void on(int i) {
                engine.width = i / 100.0f;
                M.sp.edit().putInt("wid", i).apply();
            }
        }), Y.rowSwitch("Mono", engine.mono, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                engine.mono = z;
                M.sp.edit().putBoolean("mono", z).apply();
            }
        }, null), Y.rowSwitch("Swap left / right", engine.swap, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                engine.swap = z;
                M.sp.edit().putBoolean("swap", z).apply();
            }
        }, null), Y.rowSwitch("Crossfeed (headphones)", engine.xfeed, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                engine.xfeed = z;
                M.sp.edit().putBoolean("xf", z).apply();
            }
        }, "Simple low-pass crossfeed at about 700 Hz."), Y.rowSwitch("Invert polarity", engine.inv, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                engine.inv = z;
                M.sp.edit().putBoolean("inv", z).apply();
            }
        }, null), note("DSP is bypassed completely in bit-perfect mode. With every control at its default it processes nothing. FIR, convolution, ReplayGain and resampling options are not in this build."));
    }

    /** Playback screen. */
    static View playbackScreen() {
        String str;
        final Main M = M();
        final Engine engine = M.e;
        final TextView t = Y.t("", 12.0f, Y.INK, true);
        t.setPadding(dp(14.0f), dp(8.0f), dp(14.0f), dp(8.0f));
        final Runnable runnable = new java.lang.Runnable() { @Override public void run() {
            t.setText(engine.sleepAt > 0 ? "SLEEP TIMER: fades out at " + new SimpleDateFormat("HH:mm").format(new Date(engine.sleepAt)) : "SLEEP TIMER: off");
        } };
        int[] iArr = {0, 15, 30, 45, 60, 120};
        View[] viewArr = new View[iArr.length + 3];
        viewArr[0] = t;
        for (int i = 0; i < iArr.length; i++) {
            final int i2 = iArr[i];
            int i3 = i + 1;
            if (i2 == 0) {
                str = "Off";
            } else if (i2 < 60) {
                str = i2 + " minutes";
            } else {
                str = (i2 / 60) + (i2 == 60 ? " hour" : " hours");
            }
            viewArr[i3] = Y.rowNav(str, null, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                engine.sleepIn(i2);
                runnable.run();
                M.flash(i2 == 0 ? "SLEEP TIMER OFF" : "SLEEPING IN " + i2 + " MIN");
            } });
        }
        viewArr[iArr.length + 1] = Y.rowInfo("Gapless", "on (same-format neighbours)");
        viewArr[iArr.length + 2] = Y.rowInfo("Audio focus", "pauses for calls and other apps");
        View sub = sub("PLAYBACK", viewArr);
        Pl.bind(sub, runnable, null, null);
        runnable.run();
        return sub;
    }

    /** Analysis settings. */
    static View analysisScreen() {
        final Main M = M();
        return sub("ANALYSIS & VISUALIZATION", Y.rowSlider("Mastering reference tolerance", new String[]{"±% dB", "3"}, 12, M.sp.getInt("tol", 8) - 3, new Y.IntCb() {
            @Override
            public void on(int i) {
                M.sp.edit().putInt("tol", i + 3).apply();
                Scr.render();
            }
        }), Y.rowNav("Live FFT size", "Currently " + Ui.fftN + " points (tap to change)", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Y.list("FFT size", new String[]{"1024", "2048", "4096"}, new Y.IntCb() {
                @Override
                public void on(int i) {
                    Ui.fftN = 1024 << i;
                    M.sp.edit().putInt("fft", Ui.fftN).apply();
                    M.flash("FFT " + Ui.fftN);
                }
            });
        } }), Y.rowSwitch("Peak-hold caps", Ui.peakHold, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                Ui.peakHold = z;
                M.sp.edit().putBoolean("ph", z).apply();
            }
        }, "Tap the live analyser on the Player screen to switch between spectrum and waveform."));
    }

    /** Library settings. */
    static View libScreen() {
        final Main M = M();
        final Main M2 = M();
        final Main M3 = M();
        final Main M4 = M();
        return sub("LIBRARY", Y.rowNav("Rescan library", M.all.size() + " files found", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.scan();
            M.flash("LIBRARY RESCANNED");
        } }), Y.rowNav("Restore removed tracks", M.hidden.size() + " hidden", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.hidden.clear();
            M.save("hid", M.hidden);
            M.index();
            M.flash("RESTORED");
        } }), Y.rowNav("Clear recently played", M.recent.size() + " entries", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.recent.clear();
            M.save("rec", M.recent);
            M.flash("HISTORY CLEARED");
        } }), Y.rowNav("Add audio files…", "Pick files outside the media library", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.pick();
        } }), Y.rowNav("Add music folder…", "Import audio and subfolders from a selected folder", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.pickFolder();
        } }), Y.rowNav("Clear imported folders", "Forget saved folder access and rescan", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.clearFolders();
        } }), Y.rowSwitch("Exclude WhatsApp audio", M4.sp.getBoolean("exclude_whatsapp", false), new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                M.sp.edit().putBoolean("exclude_whatsapp", z).apply();
                M.scan();
                M.flash("LIBRARY RESCANNED");
            }
        }, "Hide WhatsApp media from library scans"));
    }

    /** Appearance & performance (theme picker lives here). */
    static View perfScreen() {
        final Main M = M();
        LinearLayout col = Y.col();
        col.setPadding(dp(14.0f), dp(10.0f), dp(14.0f), dp(8.0f));
        col.addView(Y.t("PERFORMANCE PROFILE", 11.0f, Y.INK2, true));
        final TextView t = Y.t("", 12.0f, Y.INK, true);
        t.setPadding(dp(14.0f), dp(6.0f), dp(14.0f), dp(8.0f));
        final Runnable runnable = new java.lang.Runnable() { @Override public void run() {
            t.setText(new String[]{"Battery Saver: display capped to 60 Hz, analyser 30 fps.", "Balanced: highest refresh rate, analyser 45 fps.", "High Quality: highest refresh rate, analyser 60 fps.", "Maximum: highest refresh rate, analyser 90 fps (only if the display can show it)."}[M.sp.getInt("perf", 2)] + "\n" + Scr.hz());
        } };
        col.addView(Y.seg(new String[]{"Saver", "Balanced", "High", "Max"}, M.sp.getInt("perf", 2), new Y.IntCb() {
            @Override
            public void on(int i) {
                M.sp.edit().putInt("perf", i).apply();
                M.applyPerf();
                runnable.run();
            }
        }), Y.lp(-1, -2, 8.0f));
        runnable.run();
        return sub("APPEARANCE & PERFORMANCE", Th.picker(), Y.rowSwitch(Th.pix() ? "3D pixel depth (off = flat 2D pixels)" : "3D glossy effects", !Th.flat, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                if (Th.flat == (!z)) {
                    return;
                }
                Th.flat = !z;
                M.sp.edit().putBoolean("flat", Th.flat).commit();
                Mo.themeFade = true;
                M.recreate();
            }
        }, "On: glossy bevelled buttons and panels (themed glass in every theme). Off: flat 2D look in every theme."), col, t, Y.rowSwitch("Reduce motion", Ui.reduceMotion, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                Ui.reduceMotion = z;
                M.sp.edit().putBoolean("rm", z).apply();
            }
        }, "Turns off every animation: screen and tab slides, sliding pills, switches and press effects."), Y.rowSwitch("Haptic feedback", Hp.enabled, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                Hp.enabled = z;
                M.sp.edit().putBoolean("haptic", z).apply();
            }
        }, "Soft vibration ticks on taps, switches, sliders and play / pause. Also follows Android's own touch-feedback setting."), note("Audio always has priority over visuals: the analyser only runs while visible and never touches the audio thread."));
    }

    /** Current display refresh text. */
    static String hz() {
        try {
            Display display = M().getDisplay();
            float f = 0.0f;
            for (Display.Mode mode : display.getSupportedModes()) {
                f = Math.max(f, mode.getRefreshRate());
            }
            return "Display now " + Math.round(display.getRefreshRate()) + " Hz · supports up to " + Math.round(f) + " Hz";
        } catch (Throwable th) {
            return "";
        }
    }

    /** CPU info text. */
    static String cpu() {
        try {
            BufferedReader bufferedReader = new BufferedReader(new FileReader("/proc/self/stat"));
            String[] split = bufferedReader.readLine().split(" ");
            bufferedReader.close();
            long parseLong = Long.parseLong(split[13]) + Long.parseLong(split[14]);
            long nanoTime = System.nanoTime();
            String format = lastWall == 0 ? "…" : String.format("%.0f%%", Double.valueOf((((parseLong - lastCpu) * 1.0E7d) / (nanoTime - lastWall)) * 100.0d));
            lastCpu = parseLong;
            lastWall = nanoTime;
            return format;
        } catch (Throwable th) {
            return "n/a";
        }
    }

    /** Diagnostics screen. */
    static View diagScreen() {
        final Main M = M();
        final Engine engine = M.e;
        final TextView t = Y.t("", 13.0f, Y.LF, true);
        Y.lcd(t, 10.0f);
        t.setPadding(dp(14.0f), dp(12.0f), dp(14.0f), dp(12.0f));
        t.setLineSpacing(0.0f, 1.2f);
        Runtime.getRuntime();
        Runnable runnable = new java.lang.Runnable() { @Override public void run() {
            Runtime runtime = Runtime.getRuntime();
            t.setText("PROCESS CPU   " + Scr.cpu() + " of one core\nJAVA HEAP     " + ((runtime.totalMemory() - runtime.freeMemory()) / 1048576) + " / " + (runtime.maxMemory() / 1048576) + " MB\nNATIVE HEAP   " + (Debug.getNativeHeapAllocatedSize() / 1048576) + " MB\nDSP TIME      " + String.format("%.2f", Float.valueOf(engine.dspMs)) + " ms / buffer\nUNDERRUNS     " + engine.underruns() + "\nOUT RATE      " + engine.rate() + " Hz\nBIT-PERFECT   " + (engine.bitPerfectActive ? "active" : "no") + "\nQUEUE         " + engine.list.size() + " tracks\nLIBRARY       " + M.lib.size() + " songs\n" + Scr.hz() + "\n\nNATIVE ENGINE\n" + engine.nativeDetails());
        } };
        View sub = sub("DIAGNOSTICS", t);
        Pl.bind(sub, null, runnable, null);
        runnable.run();
        return sub;
    }

    /** About screen. */
    static View aboutScreen() {
        String ver = "";
        try {
            ver = M().getPackageManager().getPackageInfo(M().getPackageName(), 0).versionName;
        } catch (Throwable th) {
        }
        View head = Y.t("AMP.C " + ver, 16.0f, Y.LF, true);
        head.setPadding(dp(14.0f), dp(10.0f), dp(14.0f), dp(6.0f));
        TextView feats = Y.t("FEATURES ADDED\n\n" + Changelog.text(new java.util.ArrayList<Changelog.Rel>(java.util.Arrays.asList(Changelog.ALL))), 12.0f, Y.INK, false);
        feats.setPadding(dp(14.0f), dp(8.0f), dp(14.0f), dp(8.0f));
        feats.setLineSpacing(0.0f, 1.15f);
        StringBuilder sb = new StringBuilder("TECHNICAL FEATURES");
        for (String s : Changelog.TECH) {
            sb.append("\n\n• ").append(s);
        }
        TextView tech = Y.t(sb.toString(), 12.0f, Y.INK, false);
        tech.setPadding(dp(14.0f), dp(8.0f), dp(14.0f), dp(12.0f));
        tech.setLineSpacing(0.0f, 1.15f);
        View upd = Y.rowNav("App Updates", "Check for updates, auto-check, Wi-Fi only, release notes", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M().push(Upd.screen());
        } });
        return sub("ABOUT", head, upd, feats, tech);
    }
}
