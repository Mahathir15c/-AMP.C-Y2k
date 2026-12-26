package com.aura.player;

import android.content.SharedPreferences;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.Locale;

/**
 * 15.4 Stage: state, presets, persistence and the Audio Lab screen of the 3D spatial engine (DSP lives in cpp/aura/aura_stage.h).
 * Positions are metres inside a room 8 m wide (x -4..4), 3 m high (y 0..3) and 8 m deep (z -4..4). The listener sits at (0, 1.2, 0)
 * facing +z; yaw turns right.
 */
final class Stage {
    private Stage() {
    }

    static final String[] NAMES = {"Left", "Right", "Center", "Vocal", "Ambience", "Subwoofer"};
    static final int[] COLORS = {0xFF4FA3FF, 0xFFFF6FA0, 0xFFFFA050, 0xFFFFD84A, 0xFF4FE3C1, 0xFFB07CFF};
    static final String[] PRESETS = {"Studio", "Concert", "Club", "Intimate"};

    static boolean on;
    static boolean retro = true;
    static float room = 0.25f, size = 0.5f, damp = 0.5f, spatial = 1f;
    /** x, y, z, yaw (degrees). */
    static final float[] you = {0f, 1.2f, 0f, 0f};
    /** x, y, z, gain (0..2), on (1 / 0). */
    static final float[][] src = new float[6][5];
    /** 0 = listener, 1..6 = sources. */
    static int sel = 0;
    static int preset = 0;
    private static long lastPush;

    static {
        applyPreset(0);
    }

    static boolean srcOn(int i) {
        return src[i][4] > 0.5f;
    }

    // ---------------------------------------------------------------- presets
    private static void set(int i, float x, float y, float z, float g) {
        src[i][0] = x; src[i][1] = y; src[i][2] = z; src[i][3] = g; src[i][4] = 1f;
    }

    static void applyPreset(int k) {
        preset = k;
        you[0] = 0f; you[1] = 1.2f; you[2] = 0f; you[3] = 0f;
        spatial = 1f;
        switch (k) {
            case 1:   // concert hall: wide, far, long tail
                set(0, -3.5f, 1.6f, 3.8f, 1f); set(1, 3.5f, 1.6f, 3.8f, 1f); set(2, 0f, 1.6f, 3.9f, 1f);
                set(3, 0f, 1.9f, 3.6f, 1f); set(4, 0f, 2.6f, -3f, 1.2f); set(5, 0f, 0.3f, 3.0f, 1f);
                room = 0.55f; size = 0.85f; damp = 0.35f;
                break;
            case 2:   // club: close, bass in front of you
                set(0, -1.6f, 1.2f, 2.0f, 1f); set(1, 1.6f, 1.2f, 2.0f, 1f); set(2, 0f, 1.2f, 2.4f, 1f);
                set(3, 0f, 1.6f, 2.0f, 1f); set(4, 0f, 2.4f, -1.5f, 0.8f); set(5, 0f, 0.2f, 1.2f, 1.4f);
                room = 0.30f; size = 0.45f; damp = 0.6f;
                break;
            case 3:   // intimate: everything about a metre away, almost dry
                set(0, -1.0f, 1.2f, 1.4f, 1f); set(1, 1.0f, 1.2f, 1.4f, 1f); set(2, 0f, 1.2f, 1.6f, 1f);
                set(3, 0f, 1.35f, 1.3f, 1f); set(4, 0f, 2.0f, -1.0f, 0.6f); set(5, 0f, 0.4f, 1.5f, 1f);
                room = 0.10f; size = 0.20f; damp = 0.7f;
                break;
            default:  // studio: the classic stereo triangle
                set(0, -2f, 1.2f, 3f, 1f); set(1, 2f, 1.2f, 3f, 1f); set(2, 0f, 1.2f, 3.5f, 1f);
                set(3, 0f, 1.5f, 3f, 1f); set(4, 0f, 2.2f, -2f, 1f); set(5, 0f, 0.3f, 2.5f, 1f);
                room = 0.20f; size = 0.35f; damp = 0.5f;
                break;
        }
    }

    // ---------------------------------------------------------------- persistence + engine link
    static void load(SharedPreferences sp) {
        try {
            on = sp.getBoolean("stg_on", false);
            retro = sp.getBoolean("stg_retro", true);
            preset = sp.getInt("stg_preset", 0);
            room = sp.getFloat("stg_room", 0.20f);
            size = sp.getFloat("stg_size", 0.35f);
            damp = sp.getFloat("stg_damp", 0.5f);
            spatial = sp.getFloat("stg_spatial", 1f);
            String[] u = sp.getString("stg_you", "").split(",");
            if (u.length == 4) {
                for (int i = 0; i < 4; i++) you[i] = Float.parseFloat(u[i]);
            }
            String[] a = sp.getString("stg_src", "").split(",");
            if (a.length == 30) {
                for (int i = 0; i < 6; i++) {
                    for (int k = 0; k < 5; k++) src[i][k] = Float.parseFloat(a[i * 5 + k]);
                }
            }
        } catch (Throwable t) {
            applyPreset(0);
        }
    }

    static void save() {
        Main m = Main.I;
        if (m == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            for (int k = 0; k < 5; k++) sb.append(i + k > 0 ? "," : "").append(src[i][k]);
        }
        m.sp.edit().putBoolean("stg_on", on).putBoolean("stg_retro", retro).putInt("stg_preset", preset).putFloat("stg_room", room)
                .putFloat("stg_size", size).putFloat("stg_damp", damp).putFloat("stg_spatial", spatial)
                .putString("stg_you", you[0] + "," + you[1] + "," + you[2] + "," + you[3]).putString("stg_src", sb.toString()).apply();
    }

    /** Sends the Stage to the native core. Called from Fx.send with the Oboe lock held. */
    static void send(long h, boolean master) {
        float[] a = new float[39];
        a[0] = on && master ? 1f : 0f;
        a[1] = room; a[2] = size; a[3] = damp; a[4] = spatial;
        a[5] = you[0]; a[6] = you[1]; a[7] = you[2]; a[8] = you[3];
        for (int i = 0; i < 6; i++) System.arraycopy(src[i], 0, a, 9 + i * 5, 5);
        Nat.nStage(h, a);
    }

    /** Parameter change: stores and pushes to the live stream; drags are throttled so the audio thread is not flooded. */
    static void touch(boolean force) {
        long now = System.currentTimeMillis();
        if (force || now - lastPush > 60) {
            lastPush = now;
            save();
            Fx.changed();
        }
    }

    // ---------------------------------------------------------------- screen
    interface F {
        void on(float v);
    }

    /** Slider with decimals: value = min + progress * step. */
    static View slider(String label, final float min, final float max, final float step, float cur, final String fmt, final F cb) {
        LinearLayout col = Y.col();
        col.setPadding(Y.dp(14f), Y.dp(8f), Y.dp(14f), Y.dp(4f));
        LinearLayout row = Y.row();
        row.setGravity(16);
        TextView title = Y.t(label, 15f, Y.INK, false);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView val = Y.t("", 13f, Y.INK, true);
        row.addView(val);
        col.addView(row);
        final int n = Math.round((max - min) / step);
        SeekBar sb = new SeekBar(Main.I);
        sb.setMax(n);
        sb.setProgress(Math.max(0, Math.min(n, Math.round((cur - min) / step))));
        Y.styleSeek(sb);
        val.setText(String.format(Locale.US, fmt, min + sb.getProgress() * step));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                float v = min + p * step;
                val.setText(String.format(Locale.US, fmt, v));
                if (fromUser) {
                    cb.on(v);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                touch(true);
            }
        });
        col.addView(sb);
        return col;
    }

    static View screen() {
        final StageView view = new StageView(Main.I);
        final LinearLayout detail = Y.col();
        final LinearLayout chips = Y.col();
        final Runnable[] rebuild = new Runnable[1];

        final Runnable buildDetail = new Runnable() {
            @Override
            public void run() {
                detail.removeAllViews();
                if (sel == 0) {
                    TextView t = Y.t("You (the listener)", 15f, Y.INK, true);
                    t.setPadding(Y.dp(14f), Y.dp(8f), Y.dp(14f), 0);
                    detail.addView(t);
                    detail.addView(slider("Left - right", -4f, 4f, 0.1f, you[0], "%+.1f m", new F() { @Override public void on(float v) { you[0] = v; touch(false); view.invalidate(); } }));
                    detail.addView(slider("Height", 0f, 3f, 0.1f, you[1], "%.1f m", new F() { @Override public void on(float v) { you[1] = v; touch(false); view.invalidate(); } }));
                    detail.addView(slider("Back - front", -4f, 4f, 0.1f, you[2], "%+.1f m", new F() { @Override public void on(float v) { you[2] = v; touch(false); view.invalidate(); } }));
                    detail.addView(slider("Facing", -180f, 180f, 5f, you[3], "%+.0f deg", new F() { @Override public void on(float v) { you[3] = v; touch(false); view.invalidate(); } }));
                    return;
                }
                final int i = sel - 1;
                TextView t = Y.t(NAMES[i], 15f, Y.INK, true);
                t.setPadding(Y.dp(14f), Y.dp(8f), Y.dp(14f), 0);
                detail.addView(t);
                detail.addView(Y.rowSwitch("Source on", src[i][4] > 0.5f, new Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        src[i][4] = z ? 1f : 0f;
                        touch(true);
                        view.invalidate();
                    }
                }, i == 4 ? "Ambience is the room reverb; its position sets how wide the reverb is." : null));
                if (i != 4) {
                    detail.addView(slider("Left - right", -4f, 4f, 0.1f, src[i][0], "%+.1f m", new F() { @Override public void on(float v) { src[i][0] = v; touch(false); view.invalidate(); } }));
                    detail.addView(slider("Back - front", -4f, 4f, 0.1f, src[i][2], "%+.1f m", new F() { @Override public void on(float v) { src[i][2] = v; touch(false); view.invalidate(); } }));
                }
                detail.addView(slider("Height", 0f, 3f, 0.1f, src[i][1], "%.1f m", new F() { @Override public void on(float v) { src[i][1] = v; touch(false); view.invalidate(); } }));
                detail.addView(slider("Level", 0f, 2f, 0.05f, src[i][3], "%.0f%%", new F() { @Override public void on(float v) { src[i][3] = v; touch(false); view.invalidate(); } }));
            }
        };

        final Runnable buildChips = new Runnable() {
            @Override
            public void run() {
                chips.removeAllViews();
                chips.addView(Y.seg(new String[]{"You", "Left", "Right", "Center"}, sel <= 3 ? sel : -1, new Y.IntCb() {
                    @Override
                    public void on(int k) {
                        sel = k;
                        buildDetail.run();
                        view.invalidate();
                        rebuild[0].run();
                    }
                }), Y.lp(-1, -2, 4f));
                chips.addView(Y.seg(new String[]{"Vocal", "Ambience", "Sub"}, sel >= 4 ? sel - 4 : -1, new Y.IntCb() {
                    @Override
                    public void on(int k) {
                        sel = k + 4;
                        buildDetail.run();
                        view.invalidate();
                        rebuild[0].run();
                    }
                }), Y.lp(-1, -2, 6f));
            }
        };
        rebuild[0] = new Runnable() {
            @Override
            public void run() {
                // rebuilding the chips from inside their own click is deferred so the pill animation can finish
                chips.post(new Runnable() {
                    @Override
                    public void run() {
                        buildChips.run();
                    }
                });
            }
        };
        view.setListener(new StageView.Listener() {
            @Override
            public void onSelect(int idx) {
                buildDetail.run();
                buildChips.run();
            }

            @Override
            public void onDragEnd() {
                buildDetail.run();
            }
        });
        buildDetail.run();
        buildChips.run();

        View stageCard = view;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        LinearLayout holder = Y.col();
        holder.setPadding(Y.dp(8f), Y.dp(6f), Y.dp(8f), Y.dp(6f));
        holder.addView(stageCard, lp);

        View note = Scr.note("Needs the native engine (plays through Oboe) and is skipped in bit-perfect mode. Best with headphones. "
                + "The sound is split into six sources: Left / Right (the side signal), Center, Vocal (250 Hz - 4 kHz), Subwoofer (below 120 Hz) and "
                + "Ambience (the room). Each is rendered with ear delay, head shadow, distance and a room reverb.");

        return Scr.sub("STAGE (3D SPATIAL)",
                Y.rowSwitch("Enable Stage engine", on, new Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        on = z;
                        touch(true);
                        view.invalidate();
                    }
                }, "3D spatial audio and room acoustics"),
                holder,
                Y.seg(new String[]{"Studio", "Concert", "Club", "Intimate"}, preset, new Y.IntCb() {
                    @Override
                    public void on(int k) {
                        applyPreset(k);
                        sel = 0;
                        touch(true);
                        buildDetail.run();
                        buildChips.run();
                        view.invalidate();
                    }
                }),
                Y.seg(new String[]{"Retro display", "Modern"}, retro ? 0 : 1, new Y.IntCb() {
                    @Override
                    public void on(int k) {
                        retro = k == 0;
                        save();
                        view.invalidate();
                    }
                }),
                chips,
                detail,
                slider("3D amount", 0f, 1f, 0.05f, spatial, "%.2f", new F() { @Override public void on(float v) { spatial = v; touch(false); } }),
                slider("Room mix", 0f, 1f, 0.05f, room, "%.2f", new F() { @Override public void on(float v) { room = v; touch(false); } }),
                slider("Room size", 0f, 1f, 0.05f, size, "%.2f", new F() { @Override public void on(float v) { size = v; touch(false); } }),
                slider("Damping", 0f, 1f, 0.05f, damp, "%.2f", new F() { @Override public void on(float v) { damp = v; touch(false); } }),
                note);
    }
}
