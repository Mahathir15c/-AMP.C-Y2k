package com.aura.player;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * 10.9 Audio Lab: hub screen and the shared, theme-aware building blocks of every Lab page (page scaffold, verdict banner,
 * live graph, throttled refresh). All colours go through Th.pc / Th.tc / Th.bc, so the four themes (Green, Noir, Aqua, Egypt) apply.
 * Every reading comes from a real source (native probes, Oboe / AudioTrack timestamps, Android's device APIs); nothing is simulated.
 */
final class Lab {
    private Lab() {
    }

    // ------------------------------------------------------------------ access to the live native stream
    static Sink.Oboe oboe() {
        try {
            Main m = Main.I;
            if (m == null || m.e == null) {
                return null;
            }
            Engine.Out o = m.e.liveOut;
            if (o != null && o.at instanceof Sink.Oboe) {
                return (Sink.Oboe) o.at;
            }
        } catch (Throwable t) {
        }
        return null;
    }

    /** Native probe counters of the live stream (long[Nat.P_*]) or null when there is no native stream. */
    static long[] probe() {
        Sink.Oboe o = oboe();
        if (o == null || !Nat.ok) {
            return null;
        }
        synchronized (o.lk) {
            return o.h == 0 ? null : Nat.nProbe(o.h);
        }
    }

    static long[] guard() {
        Sink.Oboe o = oboe();
        if (o == null || !Nat.ok) {
            return null;
        }
        synchronized (o.lk) {
            return o.h == 0 ? null : Nat.nGuard(o.h);
        }
    }

    static String hex(long v) {
        return String.format(Locale.US, "%016x", v);
    }

    static String f(double d, int dec) {
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            return "-";
        }
        return String.format(Locale.US, "%." + dec + "f", d);
    }

    static String dbfs(double lin) {
        return lin <= 1e-9 ? "-inf" : f(20.0 * Math.log10(lin), 2);
    }

    static void copy(String label, String text) {
        try {
            ((ClipboardManager) Main.I.getSystemService("clipboard")).setPrimaryClip(ClipData.newPlainText(label, text));
            Main.I.flash("COPIED");
        } catch (Throwable t) {
            Main.I.flash("COPY FAILED");
        }
    }

    // ------------------------------------------------------------------ page scaffold
    /** Standard Lab page: back bar + scrolling column of section cards. refresh runs about every periodMs while the page is on screen. */
    static LinearLayout body() {
        LinearLayout c = Y.col();
        c.setPadding(Y.dp(8.0f), Y.dp(8.0f), Y.dp(8.0f), Y.dp(12.0f));
        return c;
    }

    static View page(String title, LinearLayout body, final int periodMs, final Runnable refresh) {
        final Main M = Main.I;
        LinearLayout col = Y.col();
        col.addView(Y.bar(title, "ic_back", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.pop();
            }
        }, new View[0]));
        col.addView(Y.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        if (refresh != null) {
            final long[] last = {0};
            Runnable throttled = new Runnable() {
                @Override
                public void run() {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - last[0] < periodMs) {
                        return;
                    }
                    last[0] = now;
                    try {
                        refresh.run();
                    } catch (Throwable t) {
                    }
                }
            };
            Pl.bind(col, throttled, throttled, null);
            refresh.run();
        }
        return col;
    }

    /** A titled card holding the given rows (same look as the Settings sections). */
    static void card(LinearLayout body, String title, View... rows) {
        Scr.section(body, title, rows);
    }

    static TextView text(String s) {
        TextView t = Y.t(s, 12.0f, Y.INK, true);
        t.setPadding(Y.dp(14.0f), Y.dp(8.0f), Y.dp(14.0f), Y.dp(8.0f));
        t.setLineSpacing(0.0f, 1.1f);
        return t;
    }

    static TextView note(String s) {
        return Scr.note(s);
    }

    static View gap() {
        View v = new View(Main.I);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, Y.dp(8.0f)));
        return v;
    }

    static LinearLayout buttons(View... bs) {
        LinearLayout c = Y.col();
        c.setPadding(Y.dp(12.0f), Y.dp(6.0f), Y.dp(12.0f), Y.dp(8.0f));
        for (int i = 0; i < bs.length; i++) {
            c.addView(bs[i], Y.lp(-1, -2, i == 0 ? 0.0f : 6.0f));
        }
        return c;
    }

    // ------------------------------------------------------------------ verdict banner
    /** Coloured stripe + headline + detail. Levels: 0 idle, 1 good, 2 attention, 3 problem (never colour only: the headline says it too). */
    static final class Verdict extends LinearLayout {
        final View stripe;
        final TextView head, sub;

        Verdict(Context c) {
            super(c);
            setOrientation(HORIZONTAL);
            setPadding(com.aura.player.Y.dp(12.0f), com.aura.player.Y.dp(10.0f), com.aura.player.Y.dp(12.0f), com.aura.player.Y.dp(10.0f));
            stripe = new View(c);
            Th.bc(stripe, com.aura.player.Y.S4);
            addView(stripe, new LinearLayout.LayoutParams(com.aura.player.Y.dp(6.0f), -1));
            LinearLayout col = com.aura.player.Y.col();
            col.setPadding(com.aura.player.Y.dp(10.0f), 0, 0, 0);
            head = com.aura.player.Y.t("", 15.0f, com.aura.player.Y.INK, true);
            sub = com.aura.player.Y.t("", 12.0f, com.aura.player.Y.INK2, false);
            sub.setLineSpacing(0.0f, 1.1f);
            col.addView(head);
            col.addView(sub, com.aura.player.Y.lp(-1, -2, 3.0f));
            addView(col, new LinearLayout.LayoutParams(0, -2, 1.0f));
        }

        void set(int level, String title, String detail) {
            Th.bc(stripe, level == 1 ? com.aura.player.Y.G1 : level == 2 ? com.aura.player.Y.WARN : level == 3 ? com.aura.player.Y.BAD : com.aura.player.Y.S4);
            head.setText(title);
            sub.setText(detail);
        }
    }

    static Verdict verdict() {
        return new Verdict(Main.I);
    }

    // ------------------------------------------------------------------ live graph
    /** Line graph of up to two series (oldest left, newest right) on the LCD background; fixed or automatic Y range; optional reference line. */
    static final class Graph extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        final RectF r = new RectF();
        final float[][] s = new float[2][];
        final int[] n = new int[2];
        float lo = 0.0f, hi = 1.0f;
        boolean auto = true;
        float ref = Float.NaN;
        String unit = "", caption = "";
        final int hdp;

        Graph(Context c, int hdp) {
            super(c);
            this.hdp = hdp;
        }

        void set(int idx, float[] data, int count) {
            s[idx] = data;
            n[idx] = count;
            invalidate();
        }

        void fixed(float lo, float hi) {
            this.lo = lo;
            this.hi = hi;
            auto = false;
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(View.resolveSize(com.aura.player.Y.dp(300.0f), w), com.aura.player.Y.dp(hdp));
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), pad = com.aura.player.Y.dp(8.0f), left = com.aura.player.Y.dp(44.0f), top = com.aura.player.Y.dp(18.0f), bot = com.aura.player.Y.dp(8.0f);
            r.set(pad, com.aura.player.Y.dp(4.0f), w - pad, h - com.aura.player.Y.dp(4.0f));
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            Th.pc(p, com.aura.player.Y.LB);
            float rad = com.aura.player.Y.dp(8.0f);
            cv.drawRoundRect(r, rad, rad, p);
            float mn = lo, mx = hi;
            if (auto) {
                mn = Float.MAX_VALUE;
                mx = -Float.MAX_VALUE;
                for (int k = 0; k < 2; k++) {
                    for (int i = 0; i < n[k]; i++) {
                        float v = s[k][i];
                        if (v < mn) {
                            mn = v;
                        }
                        if (v > mx) {
                            mx = v;
                        }
                    }
                }
                if (!Float.isNaN(ref)) {
                    mn = Math.min(mn, ref);
                    mx = Math.max(mx, ref);
                }
                if (mn > mx) {
                    mn = -1.0f;
                    mx = 1.0f;
                }
                float span = Math.max(mx - mn, 1e-3f);
                mn -= span * 0.15f;
                mx += span * 0.15f;
            }
            float x0 = pad + left, x1 = w - pad - com.aura.player.Y.dp(6.0f), y0 = top, y1 = h - bot - com.aura.player.Y.dp(4.0f);
            p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL));
            p.setTextSize(com.aura.player.Y.dp(10.0f));
            p.setStrokeWidth(com.aura.player.Y.dp(1.0f));
            for (int g = 0; g <= 4; g++) {
                float yy = y1 - (y1 - y0) * g / 4.0f;
                p.setStyle(Paint.Style.STROKE);
                Th.onGrid(p, com.aura.player.Y.LB2);
                cv.drawLine(x0, yy, x1, yy, p);
                p.setStyle(Paint.Style.FILL);
                Th.onText(p, com.aura.player.Y.LF);
                p.setTextAlign(Paint.Align.RIGHT);
                float val = mn + (mx - mn) * g / 4.0f;
                cv.drawText(Math.abs(mx - mn) >= 20 ? String.valueOf(Math.round(val)) : f1(val), x0 - com.aura.player.Y.dp(4.0f), yy + com.aura.player.Y.dp(3.0f), p);
            }
            p.setTextAlign(Paint.Align.LEFT);
            Th.onText(p, com.aura.player.Y.G2);
            cv.drawText(caption + (unit.length() > 0 ? "  [" + unit + "]" : ""), pad + com.aura.player.Y.dp(8.0f), com.aura.player.Y.dp(14.0f), p);
            if (!Float.isNaN(ref) && mx > mn) {
                float yy = y1 - (y1 - y0) * (ref - mn) / (mx - mn);
                if (yy >= y0 && yy <= y1) {
                    p.setStyle(Paint.Style.STROKE);
                    Th.onLine(p, com.aura.player.Y.S4);
                    cv.drawLine(x0, yy, x1, yy, p);
                }
            }
            for (int k = 0; k < 2; k++) {
                if (n[k] < 2 || s[k] == null || mx <= mn) {
                    continue;
                }
                path.reset();
                for (int i = 0; i < n[k]; i++) {
                    float xx = x0 + (x1 - x0) * i / (float) (n[k] - 1);
                    float v = Math.max(mn, Math.min(mx, s[k][i]));
                    float yy = y1 - (y1 - y0) * (v - mn) / (mx - mn);
                    if (i == 0) {
                        path.moveTo(xx, yy);
                    } else {
                        path.lineTo(xx, yy);
                    }
                }
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(com.aura.player.Y.dp(1.8f));
                p.setStrokeJoin(Paint.Join.ROUND);
                Th.onLine(p, k == 0 ? com.aura.player.Y.GD : com.aura.player.Y.WARN);
                cv.drawPath(path, p);
            }
            if (n[0] < 2 && n[1] < 2) {
                p.setStyle(Paint.Style.FILL);
                Th.onText(p, com.aura.player.Y.LF);
                p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(com.aura.player.Y.dp(11.0f));
                cv.drawText("collecting data (needs playback)", (x0 + x1) / 2, (y0 + y1) / 2, p);
            }
        }

        static String f1(float v) {
            return String.format(Locale.US, "%.1f", v);
        }
    }

    static Graph graph(String caption, String unit, int heightDp) {
        Graph g = new Graph(Main.I, heightDp);
        g.caption = caption;
        g.unit = unit;
        return g;
    }

    static View pad(View v) {
        LinearLayout c = Y.col();
        c.setPadding(Y.dp(4.0f), Y.dp(6.0f), Y.dp(4.0f), Y.dp(6.0f));
        c.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return c;
    }


    // ------------------------------------------------------------------ shared whole-file decode (feeds Spec / Adv / Integ in one pass)
    static void analyze(final Engine.T t, final TextView prog, final Runnable done) {
        final Main M = Main.I;
        if (Scr.busy) {
            M.flash("ANALYSIS RUNNING");
            return;
        }
        Scr.busy = true;
        Scr.cancel = false;
        prog.setVisibility(View.VISIBLE);
        prog.setText("Decoding " + t.title + " ... 0%");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final Spec.Out o = Spec.run(M, t.u, t.title, new Spec.CB() {
                        @Override
                        public boolean cancelled() {
                            return Scr.cancel;
                        }

                        @Override
                        public void p(final int i) {
                            M.h.post(new Runnable() {
                                @Override
                                public void run() {
                                    prog.setText("Decoding " + t.title + " ... " + i + "%  (whole file, offline)");
                                }
                            });
                        }
                    });
                    M.h.post(new Runnable() {
                        @Override
                        public void run() {
                            Scr.last = o;
                            Scr.busy = false;
                            prog.setVisibility(View.GONE);
                            done.run();
                        }
                    });
                } catch (final Throwable th) {
                    M.h.post(new Runnable() {
                        @Override
                        public void run() {
                            Scr.busy = false;
                            prog.setText("STOPPED: " + th.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    // ------------------------------------------------------------------ hub
    static View hub() {
        final Main M = Main.I;
        Drift.start();
        final LinearLayout body = body();
        final Verdict bp = verdict();
        final Verdict health = verdict();
        final TextView[] live = {null};
        final Runnable refresh = new Runnable() {
            @Override
            public void run() {
                Bpv.Result r = Bpv.evaluate();
                bp.set(r.level, "BIT-PERFECT: " + r.headline, r.detail);
                Rec.State s = Rec.state();
                health.set(s.level, "DSP HEALTH: " + s.headline, s.detail);
            }
        };
        card(body, "AT A GLANCE", pad(bp), pad(health));
        card(body, "VERIFY",
            Y.rowNav("Bit-perfect verification", "Hash and sample comparison of what Aura hands to the audio device", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.push(Bpv.screen());
                }
            }),
            Y.rowNav("Audio integrity analyzer", "Live stream checks (clipping, jumps, gaps, DC) and file check", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.push(Integ.screen());
                }
            }),
            Y.rowNav("Live signal path inspector", "Every stage from file to DAC, with what each stage does to the samples", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.push(SigPath.screen());
                }
            }));
        card(body, "BLUETOOTH",
            Y.rowNav("Bluetooth", "Device, codec, stability, per-headphone EQ, LE Audio and Auracast", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.push(BtUi.screen());
                }
            }));
        card(body, "DAC AND CLOCK",
            Y.rowNav("USB DAC capability analyzer", "Descriptor parser: formats, rates, UAC version, endpoints, clock", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.push(UsbAn.screen());
                }
            }),
            Y.rowNav("Hardware clock drift monitor", "Audio clock against the system clock, jitter, history graph", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.push(Drift.screen());
                }
            }),
            Y.rowNav("DAC output diagnostics", "Format matrix, left/right test, underrun soak, volume path", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.push(DacDx.screen());
                }
            }));
        card(body, "ANALYSIS AND RECOVERY",
            Y.rowNav("Advanced track spectrum analysis", "Whole-file spectrum, spectrogram, levels, stereo (not a live visualizer)", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.push(AdvUi.screen());
                }
            }),
            Y.rowNav("DSP chain reset and recovery", "Clear DSP memory, restore defaults, automatic recovery, event log", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.push(Rec.screen());
                }
            }));
        card(body, "DAC CONTROL CENTER",
            Y.rowNav("Open DAC Control Center", "Negotiation, controls, events", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.push(Dac.screen());
                }
            }));
        body.addView(note("Audio Lab only reports what Android, the native audio engine and the USB descriptors actually expose. When something cannot be known from an Android app, the page says so instead of guessing."));
        return page("AUDIO LAB", body, 600, refresh);
    }
}
