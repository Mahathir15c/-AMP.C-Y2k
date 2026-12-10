package com.aura.player;

import android.media.AudioTimestamp;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 10.9 Hardware Clock Drift Monitor.
 *
 * Every 250 ms while audio is playing, the audio stream's timestamp pair (frame position, CLOCK_MONOTONIC nanoseconds) is read from Oboe
 * (AAudio getTimestamp) or AudioTrack.getTimestamp. A least-squares line through (time, frames minus the nominal rate) gives the offset of the audio
 * hardware clock against the system clock in ppm; the scatter around the line is the timestamp jitter. A 60 s window and a whole-session fit are kept.
 *
 * Honest scope: this measures the audio clock relative to Android's system clock and the jitter of Android's timestamps. It is not the DAC's electrical
 * jitter, which no Android app can observe. The monitor is static, so a theme change (Activity recreate) does not interrupt it.
 */
final class Drift {
    private Drift() {
    }

    static Handler H;
    static boolean running;
    static volatile boolean hold;
    static final int WIN = 240;               // 60 s at 250 ms
    static final double[] wx = new double[WIN], wy = new double[WIN];
    static int wn, wp;
    // whole-session sums (y is already minus the nominal frame count, which keeps the numbers small)
    static double sn, sx, sy, sxx, sxy, syy;
    static long t0 = -1, f0;
    static long lastT = -1, lastF;
    static double lastX;
    static Object lastSink;
    static int rate;
    static AudioTimestamp ATS;

    static volatile double ppmWin = Double.NaN, ppmSess = Double.NaN, jitUs = Double.NaN, jitMaxUs, winSpan, sessSpan, offsetUs;
    static volatile int samples, discont, failures;
    static volatile String source = "none", state = "idle";
    static final int HN = 300;
    static final float[] hp = new float[HN], hj = new float[HN];
    static int hn;
    static long lastHist;

    static void start() {
        if (running) {
            return;
        }
        running = true;
        H = new Handler(Looper.getMainLooper());
        H.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    tick();
                } catch (Throwable t) {
                    failures++;
                }
                H.postDelayed(this, 250L);
            }
        }, 250L);
    }

    static void resetSession() {
        wn = 0;
        wp = 0;
        sn = sx = sy = sxx = sxy = syy = 0.0;
        t0 = -1;
        lastT = -1;
        ppmWin = Double.NaN;
        ppmSess = Double.NaN;
        jitUs = Double.NaN;
        jitMaxUs = 0;
        winSpan = 0;
        sessSpan = 0;
        offsetUs = 0;
        samples = 0;
    }

    static void resetAll() {
        resetSession();
        hn = 0;
        discont = 0;
        failures = 0;
    }

    static void tick() {
        Rec.poll();
        Main M = Main.I;
        if (M == null || M.e == null) {
            return;
        }
        Engine e = M.e;
        Engine.Out o = e.liveOut;
        if (o == null || o.at == null) {
            state = "idle";
            lastSink = null;
            if (t0 >= 0) {
                resetSession();
            }
            return;
        }
        if (e.paused) {
            state = "paused";
            if (t0 >= 0) {
                resetSession();   // frames do not advance while paused, so the fit would be wrong
            }
            return;
        }
        if (hold) {
            state = "held";
            return;
        }
        if (o.at != lastSink) {
            resetSession();
            lastSink = o.at;
        }
        long frames, nanos;
        int sr = o.at.rate();
        if (o.at instanceof Sink.Oboe) {
            Sink.Oboe ob = (Sink.Oboe) o.at;
            long[] a;
            synchronized (ob.lk) {
                a = ob.h == 0 ? null : Nat.nTimestamp(ob.h);
            }
            if (a == null || a.length < 3 || a[0] != 0) {
                failures++;
                state = "no timestamp yet";
                return;
            }
            frames = a[1];
            nanos = a[2];
            source = "Oboe getTimestamp (CLOCK_MONOTONIC)";
        } else if (o.at instanceof Sink.Track) {
            if (ATS == null) {
                ATS = new AudioTimestamp();
            }
            if (!((Sink.Track) o.at).at.getTimestamp(ATS)) {
                failures++;
                state = "no timestamp yet";
                return;
            }
            frames = ATS.framePosition;
            nanos = ATS.nanoTime;
            source = "AudioTrack.getTimestamp (CLOCK_MONOTONIC)";
        } else {
            return;
        }
        if (sr <= 0) {
            return;
        }
        rate = sr;
        if (lastT >= 0 && nanos == lastT && frames == lastF) {
            return;   // stale pair
        }
        if (lastT >= 0) {
            double dt = (nanos - lastT) / 1e9;
            double df = frames - lastF;
            if (dt <= 0) {
                return;
            }
            double ratio = df / dt / sr;
            if (dt > 5.0 || Math.abs(ratio - 1.0) > 0.05) {
                discont++;      // seek, route change or a stalled stream: the old line no longer applies
                resetSession();
            }
        }
        lastT = nanos;
        lastF = frames;
        if (t0 < 0) {
            t0 = nanos;
            f0 = frames;
        }
        double x = (nanos - t0) / 1e9;
        lastX = x;
        double y = (frames - f0) - sr * x;
        sn += 1;
        sx += x;
        sy += y;
        sxx += x * x;
        sxy += x * y;
        syy += y * y;
        wx[wp] = x;
        wy[wp] = y;
        wp = (wp + 1) % WIN;
        if (wn < WIN) {
            wn++;
        }
        samples++;
        state = "measuring";
        compute(sr);
        long now = System.currentTimeMillis();
        if (now - lastHist >= 1000 && !Double.isNaN(ppmWin) && winSpan >= 8.0) {
            lastHist = now;
            if (hn == HN) {
                System.arraycopy(hp, 1, hp, 0, HN - 1);
                System.arraycopy(hj, 1, hj, 0, HN - 1);
                hn--;
            }
            hp[hn] = (float) ppmWin;
            hj[hn] = (float) jitUs;
            hn++;
        }
    }

    static void compute(int sr) {
        if (wn >= 12) {
            double mx = 0, my = 0;
            int start = wn < WIN ? 0 : wp;
            double xmin = Double.MAX_VALUE, xmax = -Double.MAX_VALUE;
            for (int i = 0; i < wn; i++) {
                int k = (start + i) % WIN;
                mx += wx[k];
                my += wy[k];
                xmin = Math.min(xmin, wx[k]);
                xmax = Math.max(xmax, wx[k]);
            }
            mx /= wn;
            my /= wn;
            double sxx2 = 0, sxy2 = 0;
            for (int i = 0; i < wn; i++) {
                int k = (start + i) % WIN;
                sxx2 += (wx[k] - mx) * (wx[k] - mx);
                sxy2 += (wx[k] - mx) * (wy[k] - my);
            }
            winSpan = xmax - xmin;
            if (sxx2 > 1e-9) {
                double slope = sxy2 / sxx2, ic = my - slope * mx, rs = 0;
                for (int i = 0; i < wn; i++) {
                    int k = (start + i) % WIN;
                    double res = wy[k] - (ic + slope * wx[k]);
                    rs += res * res;
                }
                jitUs = Math.sqrt(rs / wn) / sr * 1e6;
                if (jitUs > jitMaxUs) {
                    jitMaxUs = jitUs;
                }
                if (winSpan >= 8.0) {
                    ppmWin = slope / sr * 1e6;
                }
            }
        }
        double den = sn * sxx - sx * sx;
        if (sn >= 24 && den > 1e-9) {
            double slope = (sn * sxy - sx * sy) / den;
            sessSpan = lastX;
            if (sessSpan >= 20.0) {
                ppmSess = slope / sr * 1e6;
                offsetUs = ppmSess * sessSpan;
            }
        }
    }

    static int level() {
        if (Double.isNaN(ppmWin)) {
            return 0;
        }
        double a = Math.abs(ppmWin);
        return a <= 50.0 ? 1 : a <= 150.0 ? 2 : 3;
    }

    static String report() {
        StringBuilder sb = new StringBuilder("AMP.C clock drift\n");
        sb.append("state ").append(state).append(" · source ").append(source).append("\n");
        sb.append("stream rate ").append(rate).append(" Hz · samples ").append(samples).append(" · discontinuities ").append(discont).append("\n");
        sb.append("drift (60 s window) ").append(Lab.f(ppmWin, 2)).append(" ppm\n");
        sb.append("drift (session) ").append(Lab.f(ppmSess, 2)).append(" ppm over ").append(Lab.f(sessSpan, 0)).append(" s\n");
        sb.append("timestamp jitter ").append(Lab.f(jitUs, 1)).append(" us (max ").append(Lab.f(jitMaxUs, 1)).append(")\n");
        return sb.toString();
    }

    static View screen() {
        start();
        final LinearLayout body = Lab.body();
        final Lab.Verdict v = Lab.verdict();
        final TextView stats = Lab.text("");
        final Lab.Graph gp = Lab.graph("DRIFT, 60 s WINDOW", "ppm", 130);
        final Lab.Graph gj = Lab.graph("TIMESTAMP JITTER", "us", 110);
        final float[] cp = new float[HN], cj = new float[HN];
        final View[] holdBtn = {null};
        Lab.card(body, "STATUS", Lab.pad(v), stats);
        Lab.card(body, "HISTORY (last 5 minutes, one point per second)", Lab.pad(gp), Lab.pad(gj));
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                int lv = level();
                String sign = ppmWin > 0 ? "audio clock runs fast" : "audio clock runs slow";
                if (state.equals("measuring") && !Double.isNaN(ppmWin)) {
                    v.set(lv, lv == 1 ? "STABLE: " + Lab.f(ppmWin, 1) + " ppm" : lv == 2 ? "ELEVATED: " + Lab.f(ppmWin, 1) + " ppm" : "HIGH: " + Lab.f(ppmWin, 1) + " ppm",
                        sign + " against the system clock. Typical crystals are within about 50 ppm.");
                } else if (state.equals("measuring")) {
                    v.set(0, "MEASURING", "Needs about 8 seconds of steady playback for the first reading (" + Lab.f(winSpan, 0) + " s so far).");
                } else {
                    v.set(0, state.equals("held") ? "HELD" : state.equals("paused") ? "PAUSED" : state.equals("idle") ? "IDLE" : "WAITING", state.equals("idle") ? "Play a track. The monitor reads the audio stream's timestamps." : "Resumes when audio is playing.");
                }
                StringBuilder sb = new StringBuilder();
                sb.append("source        ").append(source).append("\n");
                sb.append("stream rate   ").append(rate).append(" Hz\n");
                sb.append("window drift  ").append(Lab.f(ppmWin, 2)).append(" ppm\n");
                sb.append("session drift ").append(Lab.f(ppmSess, 2)).append(" ppm  (").append(Lab.f(sessSpan, 0)).append(" s)\n");
                sb.append("accumulated   ").append(Lab.f(offsetUs / 1000.0, 3)).append(" ms since start\n");
                if (!Double.isNaN(ppmWin) && Math.abs(ppmWin) > 0.01 && rate > 0) {
                    sb.append("1 sample slip every ").append(Lab.f(1.0 / (Math.abs(ppmWin) * 1e-6 * rate), 1)).append(" s\n");
                }
                sb.append("ts jitter     ").append(Lab.f(jitUs, 1)).append(" us (max ").append(Lab.f(jitMaxUs, 1)).append(")\n");
                sb.append("samples ").append(samples).append(" · discontinuities ").append(discont).append(" · no-timestamp polls ").append(failures);
                stats.setText(sb.toString());
                int n = hn;
                System.arraycopy(hp, 0, cp, 0, n);
                System.arraycopy(hj, 0, cj, 0, n);
                gp.ref = 0.0f;
                gp.set(0, cp, n);
                gj.set(0, cj, n);
            }
        };
        Lab.card(body, "CONTROLS", Lab.buttons(
            Y.btn("Hold / resume measurement", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    hold = !hold;
                    Main.I.flash(hold ? "MEASUREMENT HELD" : "MEASUREMENT RESUMED");
                }
            }),
            Y.btn("Reset measurement and history", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    resetAll();
                    Main.I.flash("DRIFT MONITOR RESET");
                }
            }),
            Y.btn("Copy drift report", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Lab.copy("AMP.C clock drift", report());
                }
            })));
        body.addView(Lab.note("Reads the audio stream's own timestamps and compares the audio clock with Android's system clock. Both clocks have a small error of their own, so this is a relative reading. It is not the DAC's electrical jitter, which Android does not expose. Seeking, pausing or a route change restarts the fit (counted as a discontinuity)."));
        return Lab.page("CLOCK DRIFT MONITOR", body, 500, refresh);
    }
}
