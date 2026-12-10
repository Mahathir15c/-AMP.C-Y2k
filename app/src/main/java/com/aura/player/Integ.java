package com.aura.player;

import android.content.Context;
import android.net.Uri;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.security.MessageDigest;

/**
 * 10.9 Audio Integrity Analyzer.
 *
 *  LIVE: the native probe watches the real stream (clipped samples, sample-to-sample jumps, digital dropouts, DC offset, non-finite values, underrun
 *  silence). It sees exactly what is handed to the audio device.
 *  FILE: the whole file is decoded offline (same decode as the spectrum analysis) and {@link FileCheck} checks it sample by sample. For FLAC the decoded PCM
 *  is hashed with MD5 and compared with the MD5 the encoder stored in STREAMINFO, which proves the decode is bit-identical to the original audio.
 */
final class Integ {
    private Integ() {
    }

    /** FLAC STREAMINFO of the file about to be analysed (set by prepare, consumed by the next FileCheck). */
    static volatile int pBits, pCh;
    static volatile long pTotal;
    static volatile byte[] pMd5;
    /** Result of the most recent whole-file check. */
    static volatile FileCheck file;
    static volatile String fileTitle = "";

    static void prepare(Context c, Uri u) {
        pBits = 0;
        pCh = 0;
        pTotal = 0;
        pMd5 = null;
        InputStream in = null;
        try {
            in = c.getContentResolver().openInputStream(u);
            byte[] b = new byte[42];
            int n = 0;
            while (n < 42) {
                int r = in.read(b, n, 42 - n);
                if (r < 0) {
                    break;
                }
                n += r;
            }
            parseHeader(b, n);
        } catch (Throwable t) {
        }
        if (in != null) {
            try {
                in.close();
            } catch (Throwable t) {
            }
        }
    }

    /** Reads bit depth, channels, total samples and MD5 from a FLAC STREAMINFO (first 42 bytes). Leaves the fields cleared for anything else. */
    static void parseHeader(byte[] b, int n) {
        pBits = 0;
        pCh = 0;
        pTotal = 0;
        pMd5 = null;
        if (n >= 42 && b[0] == 'f' && b[1] == 'L' && b[2] == 'a' && b[3] == 'C' && (b[4] & 0x7f) == 0) {
            pBits = (((b[21] & 255) >> 4) | ((b[20] & 1) << 4)) + 1;
            pCh = ((b[20] >> 1) & 7) + 1;
            pTotal = ((long) (b[21] & 15) << 32) | ((long) (b[22] & 255) << 24) | ((b[23] & 255) << 16) | ((b[24] & 255) << 8) | (b[25] & 255);
            byte[] md = new byte[16];
            boolean any = false;
            for (int i = 0; i < 16; i++) {
                md[i] = b[26 + i];
                any |= md[i] != 0;
            }
            pMd5 = any ? md : null;
        }
    }

    /** Streaming whole-file checker, fed by Dsp.Acc.add. */
    static final class FileCheck {
        final int rate, ch;
        long frames, clipSamples, clipRuns, jumps, dropouts, nonFinite, leadSilence, trailZero, identical;
        double sumL, sumR;
        double peak;
        private final double[] prev = new double[2];
        private int zrun, runC0, runC1;
        private boolean seenSound;
        private final int zmin;
        // md5
        MessageDigest md;
        final int bits;
        final byte[] want;
        final long wantTotal;
        boolean md5Possible;
        String md5Why = "";
        private byte[] ob = new byte[8192 * 8];
        private int obn;

        FileCheck(int rate, int ch) {
            this.rate = rate;
            this.ch = Math.max(1, ch);
            this.zmin = Math.max(8, rate / 200);   // 5 ms
            this.bits = pBits;
            this.want = pMd5;
            this.wantTotal = pTotal;
            if (bits == 0) {
                md5Why = "not a FLAC file: no stored checksum to compare";
            } else if (want == null) {
                md5Why = "this FLAC file has no MD5 stored by its encoder";
            } else if (bits != 8 && bits != 16 && bits != 24) {
                md5Why = bits + "-bit FLAC MD5 is not supported by this check";
            } else if (pCh != this.ch) {
                md5Why = "decoder returned " + this.ch + " channels, the file has " + pCh;
            } else {
                try {
                    md = MessageDigest.getInstance("MD5");
                    md5Possible = true;
                } catch (Throwable t) {
                    md5Why = "MD5 not available";
                }
            }
        }

        void add(float[] a, int n) {
            final int c = ch;
            final double scale = bits == 8 ? 128.0 : bits == 16 ? 32768.0 : 8388608.0;
            final int bps = (bits + 7) / 8;
            for (int i = 0; i < n; i++) {
                float l = a[i * c], r = c > 1 ? a[i * c + 1] : l;
                if (l != l || r != r || Float.isInfinite(l) || Float.isInfinite(r)) {
                    nonFinite++;
                    continue;
                }
                frames++;
                sumL += l;
                sumR += r;
                double al = Math.abs(l), ar = Math.abs(r);
                if (al > peak) {
                    peak = al;
                }
                if (ar > peak) {
                    peak = ar;
                }
                if (al >= 0.9999 || ar >= 0.9999) {
                    clipSamples++;
                }
                runC0 = al >= 0.9999 ? runC0 + 1 : 0;
                runC1 = ar >= 0.9999 ? runC1 + 1 : 0;
                if (runC0 == 3 || runC1 == 3) {
                    clipRuns++;
                }
                if (Math.abs(l - prev[0]) > 1.2 || Math.abs(r - prev[1]) > 1.2) {
                    jumps++;
                }
                prev[0] = l;
                prev[1] = r;
                if (l == r) {
                    identical++;
                }
                if (l == 0.0f && r == 0.0f) {
                    zrun++;
                } else {
                    if (zrun >= zmin) {
                        if (seenSound) {
                            dropouts++;
                        } else {
                            leadSilence = zrun;
                        }
                    }
                    zrun = 0;
                    seenSound = true;
                }
                if (md5Possible) {
                    for (int k = 0; k < c; k++) {
                        long v = Math.round(a[i * c + k] * scale);
                        long lim = (long) scale;
                        if (v > lim - 1) {
                            v = lim - 1;
                        }
                        if (v < -lim) {
                            v = -lim;
                        }
                        if (obn + bps > ob.length) {
                            md.update(ob, 0, obn);
                            obn = 0;
                        }
                        for (int b = 0; b < bps; b++) {
                            ob[obn++] = (byte) (v >> (8 * b));
                        }
                    }
                }
            }
        }

        void finish() {
            trailZero = zrun;
            if (md5Possible && obn > 0) {
                md.update(ob, 0, obn);
                obn = 0;
            }
        }

        /** 1 match, 0 not checked, -1 mismatch. */
        int md5State() {
            if (!md5Possible) {
                return 0;
            }
            if (frames != wantTotal && wantTotal > 0) {
                return -1;
            }
            byte[] got;
            try {
                got = ((MessageDigest) md.clone()).digest();
            } catch (Throwable t) {
                return 0;
            }
            return java.util.Arrays.equals(got, want) ? 1 : -1;
        }

        String md5Got() {
            try {
                byte[] g = ((MessageDigest) md.clone()).digest();
                StringBuilder sb = new StringBuilder();
                for (byte x : g) {
                    sb.append(String.format("%02x", x & 255));
                }
                return sb.toString();
            } catch (Throwable t) {
                return "";
            }
        }

        String md5Want() {
            StringBuilder sb = new StringBuilder();
            for (byte x : want) {
                sb.append(String.format("%02x", x & 255));
            }
            return sb.toString();
        }

        int level() {
            if (nonFinite > 0 || md5State() < 0) {
                return 3;
            }
            if (jumps > 0 || dropouts > 0 || clipRuns > 0) {
                return 2;
            }
            return 1;
        }
    }

    static String fileReport(FileCheck f) {
        StringBuilder sb = new StringBuilder();
        double sec = f.frames / (double) f.rate;
        sb.append("frames ").append(f.frames).append(" (").append(Lab.f(sec, 2)).append(" s)\n");
        int m = f.md5State();
        if (!f.md5Possible) {
            sb.append("[INFO] checksum: ").append(f.md5Why).append("\n");
        } else if (m > 0) {
            sb.append("[PASS] FLAC MD5 matches: the decoded audio is bit-identical to the encoder's original (").append(f.md5Got()).append(")\n");
        } else {
            sb.append("[FAIL] FLAC MD5 differs: stored ").append(f.md5Want()).append(", decoded ").append(f.md5Got()).append(f.frames != f.wantTotal ? " (frame count " + f.frames + " vs " + f.wantTotal + ")" : "").append("\n");
        }
        sb.append(f.nonFinite > 0 ? "[FAIL] " : "[PASS] ").append("non-finite samples: ").append(f.nonFinite).append("\n");
        sb.append(f.jumps > 0 ? "[NOTE] " : "[PASS] ").append("hard jumps (more than 1.2 full-scale in one sample): ").append(f.jumps).append("\n");
        sb.append(f.dropouts > 0 ? "[NOTE] " : "[PASS] ").append("digital dropouts (5 ms or longer of exact zero inside the music): ").append(f.dropouts).append("\n");
        sb.append(f.clipRuns > 0 ? "[NOTE] " : "[PASS] ").append("clipping runs (3 or more samples at full scale): ").append(f.clipRuns).append(" (").append(f.clipSamples).append(" samples)\n");
        double dcl = f.sumL / Math.max(1, f.frames), dcr = f.sumR / Math.max(1, f.frames);
        sb.append(Math.max(Math.abs(dcl), Math.abs(dcr)) > 0.01 ? "[NOTE] " : "[PASS] ").append("DC offset L ").append(Lab.f(dcl * 100, 3)).append(" %, R ").append(Lab.f(dcr * 100, 3)).append(" %\n");
        sb.append("[INFO] leading silence ").append(Lab.f(f.leadSilence * 1000.0 / f.rate, 0)).append(" ms, trailing ").append(Lab.f(f.trailZero * 1000.0 / f.rate, 0)).append(" ms\n");
        sb.append("[INFO] left and right identical in ").append(Lab.f(100.0 * f.identical / Math.max(1, f.frames), 1)).append(" % of frames").append(f.identical == f.frames ? " (dual mono)" : "").append("\n");
        sb.append("[INFO] sample peak ").append(Lab.dbfs(f.peak)).append(" dBFS");
        return sb.toString();
    }

    // ------------------------------------------------------------------ screen
    static View screen() {
        final Main M = Main.I;
        final LinearLayout body = Lab.body();
        final Lab.Verdict lv = Lab.verdict();
        final TextView live = Lab.text(""), fileTxt = Lab.text("No file checked yet.");
        final Lab.Verdict fv = Lab.verdict();
        final TextView prog = Lab.text("");
        prog.setVisibility(View.GONE);
        Lab.card(body, "LIVE STREAM (what the audio device receives)", Lab.pad(lv), live);
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                long[] p = Lab.probe();
                if (p == null || p[Nat.P_FRAMES] <= 0) {
                    lv.set(0, "IDLE", M.e.liveOut == null ? "Play a track to watch the live stream." : "This output path has no native probe (AudioTrack).");
                    live.setText("No native stream is running.");
                    return;
                }
                int level = 1;
                String head = "CLEAN";
                if (p[Nat.P_NONF] > 0) {
                    level = 3;
                    head = "INVALID SAMPLES";
                } else if (p[Nat.P_ZFILL] > 0 || p[Nat.P_JUMPS] > 0 || p[Nat.P_ZRUNS] > 0 || p[Nat.P_CLIP] > 0) {
                    level = 2;
                    head = "EVENTS SEEN";
                }
                lv.set(level, head, p[Nat.P_FRAMES] + " frames inspected this session.");
                double dcl = p[Nat.P_DCL] / 1e6, dcr = p[Nat.P_DCR] / 1e6;
                live.setText("peak              " + Lab.dbfs(p[Nat.P_PEAK] / 1e6) + " dBFS\n"
                    + "clipped samples   " + p[Nat.P_CLIP] + "\n"
                    + "hard jumps        " + p[Nat.P_JUMPS] + "\n"
                    + "zero runs >= 5 ms " + p[Nat.P_ZRUNS] + "\n"
                    + "non-finite        " + p[Nat.P_NONF] + "\n"
                    + "underrun silence  " + p[Nat.P_ZFILL] + " frames\n"
                    + "DC offset         L " + Lab.f(dcl * 100, 3) + " %  R " + Lab.f(dcr * 100, 3) + " %\n"
                    + "(clipping and jumps can be in the recording itself; the file check below tells which)");
            }
        };
        Lab.card(body, "LIVE CONTROLS", Lab.buttons(Y.btn("Reset live counters", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Bpv.reset();
                M.flash("COUNTERS RESET");
            }
        })));
        Lab.card(body, "WHOLE-FILE CHECK (decodes the entire file)", Lab.pad(fv), fileTxt, prog, Lab.buttons(
            Y.gbtn("Check the playing track", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Engine.T t = Scr.analyzeTrack != null ? Scr.analyzeTrack : M.e.cur();
                    if (t == null) {
                        M.flash("PICK OR PLAY A TRACK FIRST");
                        return;
                    }
                    Lab.analyze(t, prog, new Runnable() {
                        @Override
                        public void run() {
                            FileCheck f = file;
                            if (f == null) {
                                return;
                            }
                            fv.set(f.level(), f.level() == 1 ? "FILE CLEAN" : f.level() == 2 ? "NOTES FOUND" : "PROBLEM FOUND", fileTitle);
                            fileTxt.setText(fileReport(f));
                        }
                    });
                }
            }),
            Y.btn("Cancel", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Scr.cancel = true;
                }
            }),
            Y.btn("Copy file report", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    FileCheck f = file;
                    Lab.copy("AMP.C integrity", f == null ? "no file checked" : fileTitle + "\n" + fileReport(f));
                }
            })));
        FileCheck f0 = file;
        if (f0 != null) {
            fv.set(f0.level(), f0.level() == 1 ? "FILE CLEAN" : f0.level() == 2 ? "NOTES FOUND" : "PROBLEM FOUND", fileTitle);
            fileTxt.setText(fileReport(f0));
        } else {
            fv.set(0, "NOT CHECKED", "Runs the real decoder over the whole file.");
        }
        body.addView(Lab.note("The file check shares its decode with the spectrum analysis, so checking a track also fills the Analyze page. FLAC files are verified against the MD5 stored by the encoder."));
        return Lab.page("AUDIO INTEGRITY", body, 500, refresh);
    }
}
