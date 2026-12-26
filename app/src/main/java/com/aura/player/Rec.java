package com.aura.player;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/**
 * 10.9 DSP Chain Reset and Automatic Recovery.
 *
 * Native side (aura_render.h guardCheck): after the float chain every block is checked for NaN / Inf, runaway values and DC runaway. With automatic
 * recovery on, the block is replaced by the unprocessed input, every DSP stage forgets its memory, and three events within five seconds latch the
 * chain into bypass until a manual reset. Java side: {@link #javaGuard} does the same for the Java filters of the Home equalizer and stereo DSP.
 * Manual reset clears the memory of every stage but keeps the settings; "restore defaults" also puts every setting back (with two-tap confirmation).
 */
final class Rec {
    private Rec() {
    }

    static final ArrayList<String> LOG = new ArrayList<String>();
    static volatile long javaEvents, javaSamples;
    static volatile long lastEventAt;
    static long[] seen = new long[16];
    static long armedAt;

    static boolean auto() {
        try {
            Main m = Main.I;
            return m == null || m.sp.getBoolean("lab_autorec", true);
        } catch (Throwable t) {
            return true;
        }
    }

    static void setAuto(boolean on) {
        Main m = Main.I;
        if (m != null) {
            m.sp.edit().putBoolean("lab_autorec", on).apply();
        }
        Sink.Oboe o = Lab.oboe();
        if (o != null && Nat.ok) {
            synchronized (o.lk) {
                if (o.h != 0) {
                    Nat.nGuardConfig(o.h, on);
                }
            }
        }
        log("automatic recovery " + (on ? "on" : "off"));
    }

    static void log(String s) {
        synchronized (LOG) {
            LOG.add(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + s);
            while (LOG.size() > 40) {
                LOG.remove(0);
            }
        }
    }

    // ------------------------------------------------------------------ Java-side guard (Home equalizer, stereo DSP, Java parametric path)
    static void javaGuard(Engine.Out out, float[] a) {
        int bad = 0;
        for (int i = 0; i < a.length; i++) {
            float x = a[i];
            if (x != x || x > 32.0f || x < -32.0f) {
                bad++;
                a[i] = 0.0f;
            }
        }
        if (bad > 0) {
            javaEvents++;
            javaSamples += bad;
            lastEventAt = System.currentTimeMillis();
            if (auto()) {
                resetJava(out);
            }
            log("Java DSP produced " + bad + " invalid samples" + (auto() ? ": silenced, filter memory cleared" : " (counted; automatic recovery is off)"));
        }
    }

    static void resetJava(Engine.Out out) {
        if (out != null) {
            Arrays.fill(out.z, 0.0);
            out.xa = 0.0f;
            out.xl = 0.0f;
            out.xr = 0.0f;
            out.ver = -1;
        }
        Px.z = new float[Px.MAXF * 16];
        Px.push();
    }

    // ------------------------------------------------------------------ polling (called from the static monitor tick)
    static void poll() {
        long[] g = Lab.guard();
        if (g == null) {
            return;
        }
        String[] kinds = {"", "non-finite samples", "runaway level", "DC runaway", "manual reset"};
        if (g[Nat.G_NONF] > seen[Nat.G_NONF]) {
            log("native DSP: " + (g[Nat.G_NONF] - seen[Nat.G_NONF]) + " block(s) with NaN/Inf");
            lastEventAt = System.currentTimeMillis();
        }
        if (g[Nat.G_OVER] > seen[Nat.G_OVER]) {
            log("native DSP: " + (g[Nat.G_OVER] - seen[Nat.G_OVER]) + " block(s) with runaway level");
            lastEventAt = System.currentTimeMillis();
        }
        if (g[Nat.G_DC] > seen[Nat.G_DC]) {
            log("native DSP: DC runaway detected");
            lastEventAt = System.currentTimeMillis();
        }
        if (g[Nat.G_AUTO_RESETS] > seen[Nat.G_AUTO_RESETS]) {
            log("automatic recovery: chain reset (" + g[Nat.G_AUTO_RESETS] + " total)");
        }
        if (g[Nat.G_LATCHED] == 1 && seen[Nat.G_LATCHED] == 0) {
            log("3 faults within 5 s: DSP latched into bypass until you reset it");
        }
        if (g[Nat.G_LATCHED] == 0 && seen[Nat.G_LATCHED] == 1) {
            log("DSP bypass released");
        }
        if (g[Nat.G_MAN_RESETS] > seen[Nat.G_MAN_RESETS]) {
            log("manual DSP reset done on the audio thread");
        }
        int k = (int) Math.max(0, Math.min(4, g[Nat.G_LAST_KIND]));
        seen = g.clone();
        if (k < 0) {
            kinds[0] = "";
        }
    }

    // ------------------------------------------------------------------ actions
    /** Clears the memory (filter states, delay lines, envelopes, convolution tail) of every stage; all settings stay. */
    static void resetMemory() {
        Main M = Main.I;
        Engine.Out out = M.e.liveOut;
        resetJava(out);
        Sink.Oboe o = Lab.oboe();
        if (o != null && Nat.ok) {
            synchronized (o.lk) {
                if (o.h != 0) {
                    Nat.nResetDsp(o.h);
                }
            }
            Px.z = new float[Px.MAXF * 16];
            Px.push();
        }
        Fx.ver++;
        log("manual reset: all DSP memory cleared, settings kept");
    }

    /** Puts every DSP setting back to its default (everything off or flat) and clears the memory. */
    static void restoreDefaults() {
        Main M = Main.I;
        Engine e = M.e;
        // DSP Studio
        Fx.master = true;
        Fx.geqOn = false;
        Fx.geqPre = 0.0f;
        for (int m = 0; m < 3; m++) {
            Arrays.fill(Fx.geq[m], 0.0f);
        }
        Fx.cOn = false;
        Fx.cThr = -18f;
        Fx.cRatio = 3f;
        Fx.cKnee = 6f;
        Fx.cAtt = 10f;
        Fx.cRel = 120f;
        Fx.cMk = 0f;
        Fx.cAuto = false;
        Fx.sOn = false;
        Fx.sDrive = 6f;
        Fx.sMix = 0.5f;
        Fx.dOn = false;
        for (int i = 0; i < 4; i++) {
            float[] d = Fx.dyn[i];
            d[0] = 0;
            d[1] = 1000f * (i + 1) * (i + 1) / 2f;
            d[2] = 2f;
            d[3] = -30f;
            d[4] = 3f;
            d[5] = -6f;
            d[6] = 10f;
            d[7] = 120f;
            d[8] = 0;
        }
        Fx.limOn = false;
        Fx.limCeil = -1f;
        Fx.limRel = 120f;
        Fx.convOn = false;
        Fx.convGain = 0f;
        // Parametric EQ
        Px.apply(Px.ty, Px.fr, Px.gn, Px.qq, 0, 0.0f, true);
        Px.txt = "";
        Px.putS("px_prof", "");
        Px.on = false;
        Px.lim = false;
        Px.putB("px_on", false);
        Px.putB("px_lim", false);
        // stereo DSP
        e.pre = 0.0f;
        e.bal = 0.0f;
        e.width = 1.0f;
        e.mono = false;
        e.swap = false;
        e.xfeed = false;
        e.inv = false;
        M.sp.edit().putInt("pre", 12).putInt("bal", 100).putInt("wid", 100).putBoolean("mono", false).putBoolean("swap", false).putBoolean("xf", false).putBoolean("inv", false)
            .putBoolean("eqOn", false).apply();
        // Home equalizer: flat and off (same path as the Reset button on the Home screen, so Presets and Home stay in step)
        e.eqOn = false;
        Scr.eqReset();
        Fx.changed();
        resetMemory();
        log("all DSP settings restored to defaults (EQ flat and off, effects off, stereo neutral)");
    }

    // ------------------------------------------------------------------ state for the hub banner
    static final class State {
        int level;
        String headline = "";
        String detail = "";
    }

    static State state() {
        State s = new State();
        long[] g = Lab.guard();
        long now = System.currentTimeMillis();
        if (g == null) {
            s.level = javaEvents > 0 && now - lastEventAt < 15000 ? 2 : 0;
            s.headline = s.level == 2 ? "RECOVERED" : "IDLE";
            s.detail = "No native stream is running. Java guard events so far: " + javaEvents + ".";
            return s;
        }
        if (g[Nat.G_LATCHED] == 1) {
            s.level = 3;
            s.headline = "BYPASSED";
            s.detail = "The DSP chain was repeatedly unstable and is bypassed. Use \"Reset DSP memory now\" in DSP recovery after fixing the setting that caused it.";
        } else if (now - lastEventAt < 15000 && lastEventAt > 0) {
            s.level = 2;
            s.headline = "RECOVERED";
            s.detail = "A fault was detected and the chain was reset " + ((now - lastEventAt) / 1000) + " s ago.";
        } else {
            s.level = 1;
            s.headline = "HEALTHY";
            s.detail = g[Nat.G_CHECKED] + " blocks checked, " + (g[Nat.G_NONF] + g[Nat.G_OVER] + g[Nat.G_DC]) + " faults, " + g[Nat.G_AUTO_RESETS] + " automatic resets.";
        }
        return s;
    }

    static String kindName(long k) {
        return k == 1 ? "non-finite samples" : k == 2 ? "runaway level" : k == 3 ? "DC runaway" : k == 4 ? "manual reset" : "none";
    }

    static String logText() {
        synchronized (LOG) {
            if (LOG.isEmpty()) {
                return "no recovery events in this session";
            }
            StringBuilder sb = new StringBuilder();
            for (int i = LOG.size() - 1; i >= 0; i--) {
                sb.append(LOG.get(i)).append("\n");
            }
            return sb.toString().trim();
        }
    }

    // ------------------------------------------------------------------ screen
    static View screen() {
        final Main M = Main.I;
        final LinearLayout body = Lab.body();
        final Lab.Verdict v = Lab.verdict();
        final TextView counters = Lab.text(""), events = Lab.text(""), selftest = Lab.text("Not run yet.");
        final TextView[] confirm = {null};
        Lab.card(body, "STATE", Lab.pad(v), counters);
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                State s = state();
                v.set(s.level, s.headline, s.detail);
                long[] g = Lab.guard();
                StringBuilder sb = new StringBuilder();
                if (g == null) {
                    sb.append("native stream  not running\n");
                } else {
                    sb.append("blocks checked ").append(g[Nat.G_CHECKED]).append("\n");
                    sb.append("NaN / Inf      ").append(g[Nat.G_NONF]).append("\n");
                    sb.append("runaway level  ").append(g[Nat.G_OVER]).append("\n");
                    sb.append("DC runaway     ").append(g[Nat.G_DC]).append("\n");
                    sb.append("auto resets    ").append(g[Nat.G_AUTO_RESETS]).append("\n");
                    sb.append("manual resets  ").append(g[Nat.G_MAN_RESETS]).append("\n");
                    sb.append("last fault     ").append(kindName(g[Nat.G_LAST_KIND])).append("\n");
                    sb.append("post-chain peak ").append(Lab.f(g[Nat.G_POST_PEAK] / 1e6, 3)).append("\n");
                    sb.append("bypass latch   ").append(g[Nat.G_LATCHED] == 1 ? "ON" : "off").append("\n");
                }
                sb.append("Java DSP faults ").append(javaEvents).append(" (").append(javaSamples).append(" samples)");
                counters.setText(sb.toString());
                events.setText(logText());
            }
        };
        Lab.card(body, "AUTOMATIC RECOVERY", Y.rowSwitch("Recover automatically", auto(), new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                setAuto(z);
            }
        }, "On: a faulty block is replaced by the unprocessed signal and every DSP stage is reset; three faults within 5 s bypass the chain. Off: faults are only counted."));
        final TextView restore = Y.btn("Restore all DSP defaults", null);
        restore.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                long now = System.currentTimeMillis();
                if (now - armedAt < 4000) {
                    armedAt = 0;
                    restore.setText("Restore all DSP defaults");
                    restoreDefaults();
                    M.flash("DSP RESTORED TO DEFAULTS");
                } else {
                    armedAt = now;
                    restore.setText("Tap again to confirm");
                    restore.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (System.currentTimeMillis() - armedAt >= 3900 && armedAt != 0) {
                                armedAt = 0;
                                restore.setText("Restore all DSP defaults");
                            }
                        }
                    }, 4000L);
                }
            }
        });
        Lab.card(body, "RESET", Lab.buttons(
            Y.btn("Reset DSP memory now", new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    resetMemory();
                    M.flash("DSP MEMORY CLEARED");
                }
            }),
            restore));
        Lab.card(body, "SELF-TEST (REAL NATIVE CHAIN)", selftest, Lab.buttons(Y.btn("Run recovery self-test", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (!Nat.ok) {
                    selftest.setText("Native engine not loaded: " + Nat.loadError);
                    return;
                }
                long[] a = Nat.nGuardSelfTest();
                String[] names = {"NaN is caught, output stays finite", "event counted and chain reset", "sound returns after recovery", "runaway level is caught", "three faults latch bypass", "manual reset releases the latch", "negative control: recovery off does not hide a fault"};
                StringBuilder sb = new StringBuilder();
                sb.append(a != null && a.length > 2 && a[0] == 1 ? "[PASS] " : "[FAIL] ").append("recovery self-test: ").append(a == null ? 0 : a[2]).append(" of ").append(a == null ? 0 : a[1]).append(" cases\n");
                if (a != null) {
                    for (int i = 3; i < a.length && i < 3 + a[1]; i++) {
                        sb.append(a[i] == 1 ? "  ok   " : "  FAIL ").append(i - 3 < names.length ? names[i - 3] : "case " + (i - 3)).append("\n");
                    }
                }
                sb.append("Injects a real fault into a real native chain on synthetic audio. It does not touch the stream you are listening to.");
                selftest.setText(sb.toString());
            }
        })));
        Lab.card(body, "EVENT LOG", events);
        body.addView(Lab.note("Reset keeps your settings and only clears filter and effect memory. Restore defaults changes settings: EQ flat and off, parametric EQ off, effects off, stereo neutral. Convolution impulse responses stay loaded but switched off."));
        return Lab.page("DSP RECOVERY", body, 400, refresh);
    }
}
