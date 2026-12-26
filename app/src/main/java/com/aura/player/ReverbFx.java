package com.aura.player;

import android.content.SharedPreferences;
import android.view.View;

/** 15.6 Reverb: state, presets, persistence and the Audio Lab screen of the FDN reverb (DSP in cpp/aura/aura_reverb.h). */
final class ReverbFx {
    private ReverbFx() {
    }

    static final String[] PRESETS = {"Room", "Studio", "Hall", "Cathedral", "Plate", "Dream"};
    // mix, preMs, decay, size, damp, lowRt, diff, mod, early, width, lowCut, highCut
    private static final float[][] P = {
            {0.22f, 8f, 0.8f, 0.7f, 0.60f, 1.0f, 0.60f, 0.20f, 0.70f, 0.9f, 100f, 11000f},
            {0.20f, 15f, 1.4f, 0.9f, 0.50f, 1.0f, 0.70f, 0.25f, 0.60f, 1.0f, 80f, 12000f},
            {0.28f, 28f, 2.8f, 1.3f, 0.45f, 1.1f, 0.80f, 0.35f, 0.45f, 1.1f, 80f, 11000f},
            {0.30f, 45f, 6.5f, 1.8f, 0.55f, 1.2f, 0.85f, 0.40f, 0.35f, 1.2f, 90f, 9000f},
            {0.26f, 5f, 2.0f, 0.8f, 0.25f, 0.9f, 0.95f, 0.45f, 0.00f, 1.2f, 120f, 14000f},
            {0.38f, 60f, 9.0f, 1.6f, 0.70f, 1.0f, 0.90f, 0.80f, 0.20f, 1.5f, 150f, 7000f}};

    static boolean on;
    static int preset = 2;
    static float mix, pre, decay, size, damp, lowRt, diff, mod, early, width, lowCut, highCut;

    static {
        apply(2);
    }

    static void apply(int k) {
        preset = k;
        float[] a = P[k];
        mix = a[0]; pre = a[1]; decay = a[2]; size = a[3]; damp = a[4]; lowRt = a[5]; diff = a[6]; mod = a[7]; early = a[8];
        width = a[9]; lowCut = a[10]; highCut = a[11];
    }

    static void load(SharedPreferences sp) {
        try {
            on = sp.getBoolean("rvb_on", false);
            preset = sp.getInt("rvb_preset", 2);
            mix = sp.getFloat("rvb_mix", mix); pre = sp.getFloat("rvb_pre", pre); decay = sp.getFloat("rvb_decay", decay);
            size = sp.getFloat("rvb_size", size); damp = sp.getFloat("rvb_damp", damp); lowRt = sp.getFloat("rvb_low", lowRt);
            diff = sp.getFloat("rvb_diff", diff); mod = sp.getFloat("rvb_mod", mod); early = sp.getFloat("rvb_early", early);
            width = sp.getFloat("rvb_width", width); lowCut = sp.getFloat("rvb_lc", lowCut); highCut = sp.getFloat("rvb_hc", highCut);
        } catch (Throwable t) {
            apply(2);
        }
    }

    static void save() {
        Main m = Main.I;
        if (m == null) {
            return;
        }
        m.sp.edit().putBoolean("rvb_on", on).putInt("rvb_preset", preset).putFloat("rvb_mix", mix).putFloat("rvb_pre", pre)
                .putFloat("rvb_decay", decay).putFloat("rvb_size", size).putFloat("rvb_damp", damp).putFloat("rvb_low", lowRt)
                .putFloat("rvb_diff", diff).putFloat("rvb_mod", mod).putFloat("rvb_early", early).putFloat("rvb_width", width)
                .putFloat("rvb_lc", lowCut).putFloat("rvb_hc", highCut).apply();
    }

    static void send(long h, boolean master) {
        Nat.nReverb(h, new float[]{on && master ? 1f : 0f, mix, pre, decay, size, damp, lowRt, diff, mod, early, width, lowCut, highCut});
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
        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = new Runnable() {
            @Override
            public void run() {
                // presets change every slider: rebuild the whole screen in place
                Main M = Main.I;
                M.replaceTop(screen());
            }
        };
        return Scr.sub("REVERB",
                Y.rowSwitch("Enable Reverb", on, new Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        on = z;
                        touch(true);
                    }
                }, "Acoustic space simulation: 8-line feedback delay network with modulation, early reflections and a bass / treble decay split. Runs in the native engine at the full sample rate of the file (also 24-bit / 32-bit float FLAC and DSD converted to PCM). Skipped in bit-perfect mode."),
                Y.seg(new String[]{"Room", "Studio", "Hall"}, preset < 3 ? preset : -1, new Y.IntCb() {
                    @Override
                    public void on(int k) {
                        apply(k);
                        on = true;
                        touch(true);
                        rebuild[0].run();
                    }
                }),
                Y.seg(new String[]{"Cathedral", "Plate", "Dream"}, preset >= 3 ? preset - 3 : -1, new Y.IntCb() {
                    @Override
                    public void on(int k) {
                        apply(k + 3);
                        on = true;
                        touch(true);
                        rebuild[0].run();
                    }
                }),
                Stage.slider("Mix", 0f, 1f, 0.01f, mix, "%.2f", new Stage.F() { @Override public void on(float v) { mix = v; touch(false); } }),
                Stage.slider("Decay (RT60)", 0.2f, 15f, 0.1f, decay, "%.1f s", new Stage.F() { @Override public void on(float v) { decay = v; touch(false); } }),
                Stage.slider("Pre-delay", 0f, 250f, 1f, pre, "%.0f ms", new Stage.F() { @Override public void on(float v) { pre = v; touch(false); } }),
                Stage.slider("Room size", 0.5f, 2f, 0.05f, size, "%.2fx", new Stage.F() { @Override public void on(float v) { size = v; touch(false); } }),
                Stage.slider("Damping (treble decay)", 0f, 1f, 0.01f, damp, "%.2f", new Stage.F() { @Override public void on(float v) { damp = v; touch(false); } }),
                Stage.slider("Bass decay", 0.3f, 2f, 0.05f, lowRt, "%.2fx", new Stage.F() { @Override public void on(float v) { lowRt = v; touch(false); } }),
                Stage.slider("Diffusion", 0f, 1f, 0.01f, diff, "%.2f", new Stage.F() { @Override public void on(float v) { diff = v; touch(false); } }),
                Stage.slider("Modulation", 0f, 1f, 0.01f, mod, "%.2f", new Stage.F() { @Override public void on(float v) { mod = v; touch(false); } }),
                Stage.slider("Early reflections", 0f, 1f, 0.01f, early, "%.2f", new Stage.F() { @Override public void on(float v) { early = v; touch(false); } }),
                Stage.slider("Stereo width", 0f, 1.5f, 0.05f, width, "%.2f", new Stage.F() { @Override public void on(float v) { width = v; touch(false); } }),
                Stage.slider("Wet low cut", 20f, 600f, 5f, lowCut, "%.0f Hz", new Stage.F() { @Override public void on(float v) { lowCut = v; touch(false); } }),
                Stage.slider("Wet high cut", 2000f, 20000f, 250f, highCut, "%.0f Hz", new Stage.F() { @Override public void on(float v) { highCut = v; touch(false); } }));
    }
}
