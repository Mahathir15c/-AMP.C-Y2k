package com.aura.player;

import android.content.SharedPreferences;
import android.view.View;

/** 15.6 8D audio: state, presets, persistence and the Audio Lab screen (DSP in cpp/aura/aura_eight.h). */
final class Eight {
    private Eight() {
    }

    static final String[] MODES = {"Circle", "Pendulum", "Ping-pong", "Wobble", "Helix"};
    static final String[] PRESETS = {"Classic 8D", "Slow dream", "Fast spin", "Ping-pong"};

    static boolean on;
    static int mode = 0, preset = 0;
    /** seconds per turn, metres, degrees */
    static float period = 8f, radius = 1.6f, elev = 0f, amount = 1f, spread = 0.5f, bassKeep = 0.7f;
    static boolean ccw;

    static void apply(int k) {
        preset = k;
        switch (k) {
            case 1: mode = 0; period = 16f; radius = 2.4f; elev = 10f; amount = 1f; spread = 0.7f; bassKeep = 0.7f; ccw = false; break;
            case 2: mode = 0; period = 3f; radius = 1.2f; elev = 0f; amount = 1f; spread = 0.4f; bassKeep = 0.8f; ccw = false; break;
            case 3: mode = 2; period = 4f; radius = 1.6f; elev = 0f; amount = 1f; spread = 0.5f; bassKeep = 0.7f; ccw = false; break;
            default: mode = 0; period = 8f; radius = 1.6f; elev = 0f; amount = 1f; spread = 0.5f; bassKeep = 0.7f; ccw = false; break;
        }
    }

    static void load(SharedPreferences sp) {
        try {
            on = sp.getBoolean("e8_on", false);
            mode = sp.getInt("e8_mode", 0); preset = sp.getInt("e8_preset", 0);
            period = sp.getFloat("e8_period", 8f); radius = sp.getFloat("e8_radius", 1.6f); elev = sp.getFloat("e8_elev", 0f);
            amount = sp.getFloat("e8_amount", 1f); spread = sp.getFloat("e8_spread", 0.5f); bassKeep = sp.getFloat("e8_bass", 0.7f);
            ccw = sp.getBoolean("e8_ccw", false);
        } catch (Throwable t) {
            apply(0);
        }
    }

    static void save() {
        Main m = Main.I;
        if (m == null) {
            return;
        }
        m.sp.edit().putBoolean("e8_on", on).putInt("e8_mode", mode).putInt("e8_preset", preset).putFloat("e8_period", period)
                .putFloat("e8_radius", radius).putFloat("e8_elev", elev).putFloat("e8_amount", amount).putFloat("e8_spread", spread)
                .putFloat("e8_bass", bassKeep).putBoolean("e8_ccw", ccw).apply();
    }

    static void send(long h, boolean master) {
        Nat.nEight(h, new float[]{on && master ? 1f : 0f, mode, period, radius, elev, amount, spread, ccw ? -1f : 1f, bassKeep});
    }

    private static long lastPush;

    static void touch(boolean force) {
        long now = System.currentTimeMillis();
        if (force || now - lastPush > 60) {
            lastPush = now;
            save();
            Fx.changed();
        }
    }

    static View screen() {
        final OrbitView view = new OrbitView(Main.I);
        final Runnable rebuild = new Runnable() {
            @Override
            public void run() {
                Main M = Main.I;
                M.replaceTop(screen());
            }
        };
        View note = Scr.note("The mid signal orbits your head as one binaural source (ear delay, head shadow, distance, front / back colour). "
                + "The side signal stays as two softly swaying ambience sources, and the bass stays centred. Works on every file the engine decodes: "
                + "FLAC up to 32-bit / 768 kHz and DSD (it is converted to PCM while 8D is on, because DoP cannot be processed). "
                + "Best with headphones. The ring above is a preview of the orbit.");
        return Scr.sub("8D AUDIO",
                Y.rowSwitch("Enable 8D Audio", on, new Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        on = z;
                        touch(true);
                        view.invalidate();
                    }
                }, "Binaural orbital rotation effect"),
                view,
                Y.seg(new String[]{"Classic 8D", "Slow dream", "Fast spin", "Ping-pong"}, preset, new Y.IntCb() {
                    @Override
                    public void on(int k) {
                        apply(k);
                        on = true;
                        touch(true);
                        rebuild.run();
                    }
                }),
                Y.seg(new String[]{"Circle", "Pendulum", "Ping-pong"}, mode < 3 ? mode : -1, new Y.IntCb() {
                    @Override
                    public void on(int k) {
                        mode = k;
                        touch(true);
                        rebuild.run();
                    }
                }),
                Y.seg(new String[]{"Wobble", "Helix"}, mode >= 3 ? mode - 3 : -1, new Y.IntCb() {
                    @Override
                    public void on(int k) {
                        mode = k + 3;
                        touch(true);
                        rebuild.run();
                    }
                }),
                Y.seg(new String[]{"Clockwise", "Counter-clockwise"}, ccw ? 1 : 0, new Y.IntCb() {
                    @Override
                    public void on(int k) {
                        ccw = k == 1;
                        touch(true);
                    }
                }),
                Stage.slider("Speed (seconds per turn)", 1f, 40f, 0.5f, period, "%.1f s", new Stage.F() { @Override public void on(float v) { period = v; touch(false); } }),
                Stage.slider("Orbit radius", 0.5f, 4f, 0.1f, radius, "%.1f m", new Stage.F() { @Override public void on(float v) { radius = v; touch(false); view.invalidate(); } }),
                Stage.slider("Height", -30f, 60f, 1f, elev, "%.0f deg", new Stage.F() { @Override public void on(float v) { elev = v; touch(false); } }),
                Stage.slider("8D amount", 0f, 1f, 0.01f, amount, "%.2f", new Stage.F() { @Override public void on(float v) { amount = v; touch(false); } }),
                Stage.slider("Side ambience", 0f, 1f, 0.01f, spread, "%.2f", new Stage.F() { @Override public void on(float v) { spread = v; touch(false); } }),
                Stage.slider("Keep bass centred", 0f, 1f, 0.01f, bassKeep, "%.2f", new Stage.F() { @Override public void on(float v) { bassKeep = v; touch(false); } }),
                note);
    }
}
