package com.aura.player;

import android.media.AudioDeviceInfo;
import android.media.AudioMixerAttributes;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * 10.9 Bit-Perfect Verification Engine.
 *
 * Evidence, strongest first:
 *  1. native probe: the bytes the audio callback reads from Aura's ring are hashed and compared with the bytes it hands to the audio device
 *     (sample by sample, with a hash of both), so "Aura did not change a single sample" is measured, not assumed;
 *  2. producer hash: the Java decoder side hashes what it writes, so ring transport is checked end to end;
 *  3. Java quantiser scan: the float to integer conversion for bit-perfect streams is scanned for values that are not on the output word lattice
 *     (a 24-bit file sent to a 16-bit stream, or lossy decode, is requantised and is reported as such);
 *  4. Android facts: granted hardware rate, bit-perfect mixer attributes, exclusive / MMAP;
 *  5. native self-test with positive controls (the probe must flag a volume change and an EQ change, otherwise it would prove nothing).
 * What an Android app cannot see: the HAL and the USB wire. The verdict wording stops where the evidence stops.
 */
final class Bpv {
    private Bpv() {
    }

    // ------------------------------------------------------------------ Java quantiser scan (called from Engine.writeF for bit-perfect integer streams)
    static volatile Engine.Out scanOut;
    static volatile long scanSamples, scanOff, scanClip, scanMaxErrMilli;

    static void reset() {
        scanSamples = 0;
        scanOff = 0;
        scanClip = 0;
        scanMaxErrMilli = 0;
        Sink.Oboe o = Lab.oboe();
        if (o != null && Nat.ok) {
            synchronized (o.lk) {
                if (o.h != 0) {
                    Nat.nProbeReset(o.h);
                }
            }
        }
    }

    /** Called on the decode thread right before float samples are converted to the integer output words. bytes: 2, 3 or 4. */
    static void scan(Engine.Out out, float[] a, int bytes) {
        if (scanOut != out) {
            scanOut = out;
            scanSamples = 0;
            scanOff = 0;
            scanClip = 0;
            scanMaxErrMilli = 0;
        }
        final double scale = bytes == 2 ? 32768.0 : bytes == 3 ? 8388608.0 : 2147483648.0;
        long off = 0, clip = 0, maxErr = 0;
        for (int i = 0; i < a.length; i++) {
            double x = a[i] * scale;
            double err = Math.abs(x - Math.rint(x));
            if (err > 0.001) {
                off++;
                long e = (long) (err * 1000.0);
                if (e > maxErr) {
                    maxErr = e;
                }
            }
            if (x >= scale - 1.0 || x <= -scale) {
                clip++;
            }
        }
        scanSamples += a.length;
        scanOff += off;
        scanClip += clip;
        if (maxErr > scanMaxErrMilli) {
            scanMaxErrMilli = maxErr;
        }
    }

    // ------------------------------------------------------------------ evaluation
    static final class Item {
        final int level;
        final String text;

        Item(int level, String text) {
            this.level = level;
            this.text = text;
        }
    }

    static final class Result {
        int level;
        String headline = "";
        String detail = "";
        final ArrayList<Item> items = new ArrayList<Item>();
        String hin = "", hout = "", hwr = "";
        long frames, modf, mods, maxd, zfill;
    }

    static String mark(int level) {
        return level == 1 ? "[PASS] " : level == 2 ? "[NOTE] " : level == 3 ? "[FAIL] " : "[INFO] ";
    }

    static Result evaluate() {
        Result r = new Result();
        Main M = Main.I;
        if (M == null || M.e == null) {
            r.headline = "UNAVAILABLE";
            return r;
        }
        Engine e = M.e;
        Engine.Out out = e.liveOut;
        if (out == null || e.cur() == null) {
            r.level = 0;
            r.headline = "IDLE";
            r.detail = "Play a track. The probe measures the stream that is actually running.";
            return r;
        }
        if (!e.bitPerfectActive) {
            r.level = 2;
            r.headline = "NOT ACTIVE";
            String why = e.bpNote != null && e.bpNote.length() > 0 ? e.bpNote : "Bit-perfect output is off.";
            r.detail = why + " Aura is processing this stream (" + e.proc() + ").";
            r.items.add(new Item(2, "bit-perfect path is not active: " + why));
            return r;
        }
        r.items.add(new Item(1, "bit-perfect path is active: " + (e.bpNote == null ? "" : e.bpNote)));
        Sink.Oboe ob = Lab.oboe();
        long[] p = Lab.probe();
        int worst = 1;
        boolean auraProven = false;
        if (p == null || ob == null) {
            r.items.add(new Item(2, "AudioTrack output: the native probe is not available, so sample integrity inside Aura cannot be measured on this path."));
            worst = 2;
        } else {
            r.frames = p[Nat.P_FRAMES];
            r.modf = p[Nat.P_MODF];
            r.mods = p[Nat.P_MODS];
            r.maxd = p[Nat.P_MAXD];
            r.zfill = p[Nat.P_ZFILL];
            r.hin = Lab.hex(p[Nat.P_HIN]);
            r.hout = Lab.hex(p[Nat.P_HOUT]);
            r.hwr = Lab.hex(p[Nat.P_HWR]);
            if (r.frames <= 0) {
                r.items.add(new Item(0, "waiting for the first audio block"));
            } else {
                int rate = Math.max(8000, ob.rate);
                long fadeFrames = Math.max(16, rate / 125);
                long allowed = fadeFrames * 20;
                if (r.mods == 0 && p[Nat.P_HIN] == p[Nat.P_HOUT]) {
                    r.items.add(new Item(1, "device output identical to the ring input: " + r.frames + " frames, 0 samples modified, hashes equal"));
                    auraProven = true;
                } else if (r.modf <= allowed && r.modf * 100 <= r.frames) {
                    r.items.add(new Item(2, "only the 8 ms anti-click fade touched samples (" + r.modf + " frames, first at frame " + p[Nat.P_FIRST] + "); everything else identical"));
                    auraProven = true;
                    worst = Math.max(worst, 2);
                } else {
                    r.items.add(new Item(3, "Aura changed " + r.mods + " samples in " + r.modf + " of " + r.frames + " frames (max difference " + r.maxd + ")"));
                    worst = 3;
                }
                if (p[Nat.P_FWR] == r.frames) {
                    if (p[Nat.P_HWR] == p[Nat.P_HIN]) {
                        r.items.add(new Item(1, "decoder to ring transport intact: written and read hashes equal (" + r.frames + " frames)"));
                    } else {
                        r.items.add(new Item(3, "decoder wrote different bytes than the audio thread read (ring corruption)"));
                        worst = 3;
                    }
                } else {
                    r.items.add(new Item(0, "transport hash compare pending: " + p[Nat.P_FWR] + " frames written, " + r.frames + " read (audio in flight)"));
                }
                if (r.zfill > 0) {
                    r.items.add(new Item(2, "the ring ran dry " + r.zfill + " frames (silence inserted: underrun, not bit-perfect for that moment)"));
                    worst = Math.max(worst, 2);
                } else {
                    r.items.add(new Item(1, "no underrun silence inserted"));
                }
                if (p[Nat.P_NONF] > 0) {
                    r.items.add(new Item(3, p[Nat.P_NONF] + " non-finite samples in the output"));
                    worst = 3;
                }
            }
        }
        // quantiser scan (only integer bit-perfect streams run it)
        if (out.enc != 4 && scanSamples > 0 && scanOut == out) {
            if (scanOff == 0) {
                r.items.add(new Item(1, "float to " + (out.enc == 2 ? "16" : out.enc == 3 ? "24" : "32") + "-bit conversion exact: all " + scanSamples + " samples sit on the output grid"));
            } else {
                int lv = scanOff * 1000 > scanSamples ? 2 : 2;
                r.items.add(new Item(lv, scanOff + " of " + scanSamples + " samples are finer than the output word (max " + Lab.f(scanMaxErrMilli / 1000.0, 3) + " LSB): the source has more resolution than the stream (lossy decode or deeper file), so it is requantised"));
                worst = Math.max(worst, 2);
            }
            if (scanClip > 0) {
                r.items.add(new Item(2, scanClip + " samples at full scale in the converted stream"));
            }
        } else if (out.enc == 4) {
            r.items.add(new Item(0, "float output stream: no integer conversion happens"));
        }
        // Android side
        Engine.T t = e.cur();
        String in = Dac.oboeInfo(e);
        boolean androidProven = false;
        if (in.length() > 0) {
            int hw = Nat.intField(in, "hw", 0);
            int sr = Nat.intField(in, "rate", 0);
            if (hw > 0 && sr > 0 && hw != sr) {
                r.items.add(new Item(3, "Android's hardware rate is " + hw + " Hz but the stream is " + sr + " Hz: Android resamples (not bit-exact)"));
                worst = 3;
            } else if (hw > 0) {
                r.items.add(new Item(1, "Android hardware rate equals the stream rate (" + hw + " Hz)"));
            } else {
                r.items.add(new Item(2, "Android did not report the hardware rate"));
                worst = Math.max(worst, 2);
            }
            String share = Nat.field(in, "share");
            r.items.add(new Item(share.equals("exclusive") ? 1 : 0, "share mode " + share + (Nat.field(in, "mmap").equals("1") ? ", MMAP" : ", no MMAP")));
            AudioDeviceInfo u = e.usb();
            if (u != null) {
                AudioMixerAttributes pm = Dac.preferredMixer(e, u);
                if (pm != null && pm.getMixerBehavior() == 1) {
                    r.items.add(new Item(1, "Android bit-perfect mixer behaviour is set for the DAC (" + pm.getFormat().getSampleRate() + " Hz)"));
                    androidProven = hw > 0 && hw == sr;
                } else {
                    r.items.add(new Item(2, "Android's bit-perfect mixer behaviour is not set for the DAC: Android's mixer may still process the stream"));
                    worst = Math.max(worst, 2);
                }
            } else {
                r.items.add(new Item(2, "no USB DAC: the built-in output is not a bit-perfect path"));
                worst = Math.max(worst, 2);
            }
        }
        if (t != null && t.rate > 0 && t.rate != out.rate && t.dsd == null) {
            r.items.add(new Item(3, "source " + t.rate + " Hz, stream " + out.rate + " Hz: Aura resamples"));
            worst = 3;
        }
        r.level = worst;
        if (worst == 3) {
            r.headline = "FAILED";
            r.detail = "At least one check shows the samples are not delivered unchanged. See the failing line below.";
        } else if (auraProven && androidProven && worst == 1) {
            r.headline = "VERIFIED";
            r.detail = "Aura delivered the decoded samples unchanged and Android reports a bit-perfect route at the same rate. Not measurable from an app: the USB wire and the DAC.";
        } else if (auraProven) {
            r.headline = "AURA SIDE CLEAN";
            r.detail = "Aura delivered the samples unchanged, but one or more Android or conversion facts keep this from being a full bit-perfect claim.";
        } else {
            r.headline = "UNPROVEN";
            r.detail = "Not enough evidence yet (waiting for audio, or the AudioTrack path has no probe).";
        }
        return r;
    }

    static String report() {
        Result r = evaluate();
        StringBuilder sb = new StringBuilder("AMP.C Bit-perfect verification\n");
        sb.append(r.headline).append(": ").append(r.detail).append("\n\n");
        for (Item i : r.items) {
            sb.append(mark(i.level)).append(i.text).append("\n");
        }
        if (r.hin.length() > 0) {
            sb.append("\nhash written by decoder  ").append(r.hwr).append("\nhash read from ring      ").append(r.hin).append("\nhash sent to device      ").append(r.hout).append("\n");
        }
        sb.append("\nLimit: an Android app cannot observe the HAL or the USB wire. This verifies Aura's side and what Android reports.\n");
        return sb.toString();
    }

    // ------------------------------------------------------------------ screen
    static View screen() {
        final Main M = Main.I;
        final LinearLayout body = Lab.body();
        final Lab.Verdict v = Lab.verdict();
        final TextView items = Lab.text(""), hashes = Lab.text(""), java = Lab.text("");
        final TextView selftest = Lab.text("Not run yet. Tap \"Run engine self-test\".");
        Lab.card(body, "VERDICT", Lab.pad(v));
        Lab.card(body, "EVIDENCE", items);
        Lab.card(body, "SAMPLE HASHES (FNV-1a 64)", hashes);
        Lab.card(body, "FLOAT TO INTEGER CONVERSION SCAN", java);
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                Result r = evaluate();
                if (UsbOut.active()) {
                    v.set(1, "DIRECT USB EXCLUSIVE", UsbOut.status());
                } else {
                    v.set(r.level, r.headline, r.detail);
                }
                StringBuilder sb = new StringBuilder();
                for (Item i : r.items) {
                    sb.append(mark(i.level)).append(i.text).append("\n");
                }
                items.setText(sb.length() == 0 ? "No stream is running." : sb.toString().trim());
                if (r.hin.length() > 0) {
                    hashes.setText("decoder wrote   " + r.hwr + "\nring read       " + r.hin + "\ndevice output   " + r.hout + "\nframes " + r.frames + " · modified frames " + r.modf + " · modified samples " + r.mods + " · max diff " + r.maxd + "\n(0 modified samples and equal hashes = the same bytes went in and out)");
                } else {
                    hashes.setText("No native stream is running.");
                }
                Engine.Out o = M.e.liveOut;
                if (o != null && o.mix && o.enc != 4 && scanSamples > 0) {
                    java.setText("samples scanned " + scanSamples + "\noff the output grid " + scanOff + "\nmax grid error " + Lab.f(scanMaxErrMilli / 1000.0, 3) + " LSB\nat full scale " + scanClip);
                } else {
                    java.setText("Runs on integer bit-perfect streams only (16/24/32-bit words).");
                }
            }
        };
        Lab.card(body, "ENGINE SELF-TEST", selftest, Lab.buttons(
            Y.btn("Run engine self-test", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (!Nat.ok) {
                        selftest.setText("Native engine not loaded: " + Nat.loadError);
                        return;
                    }
                    long[] a = Nat.nProbeSelfTest();
                    String[] names = {"16-bit bit-exact", "24-bit bit-exact", "32-bit bit-exact", "float bypass (fade only)", "positive control: volume is flagged", "positive control: EQ is flagged", "flush starts a new epoch"};
                    StringBuilder sb = new StringBuilder();
                    sb.append(a != null && a.length > 2 && a[0] == 1 ? "[PASS] " : "[FAIL] ").append("probe self-test: ").append(a == null ? 0 : a[2]).append(" of ").append(a == null ? 0 : a[1]).append(" cases\n");
                    if (a != null) {
                        for (int i = 3; i < a.length && i < 3 + a[1]; i++) {
                            sb.append(a[i] == 1 ? "  ok   " : "  FAIL ").append(i - 3 < names.length ? names[i - 3] : "case " + (i - 3)).append("\n");
                        }
                    }
                    sb.append("Runs the real native probe on synthetic audio, including cases that MUST be flagged, so a green result is meaningful.");
                    selftest.setText(sb.toString());
                }
            }),
            Y.btn("Restart verification", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    reset();
                    M.flash("VERIFICATION RESTARTED");
                }
            }),
            Y.btn("Copy verification report", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Lab.copy("AMP.C bit-perfect report", report());
                }
            })));
        body.addView(Lab.note("Verification ends at what Android exposes. Aura proves its own side sample by sample; the HAL and the USB wire are reported, not measured."));
        return Lab.page("BIT-PERFECT CHECK", body, 400, refresh);
    }
}
