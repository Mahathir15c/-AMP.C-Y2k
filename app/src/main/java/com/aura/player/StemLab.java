package com.aura.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** OG67 STEM Lab screen. Built only from the shared Y / Scr widgets and theme tokens, so it follows every theme. */
final class StemLab {
    private StemLab() {
    }

    private static final String[] MODES = {"Low memory", "Balanced", "High quality"};

    static View screen() {
        final Main M = Main.I;
        final Context app = M.getApplicationContext();
        StemEngine.mode = M.sp.getInt("stemMode", 1);
        final LinearLayout col = Y.col();
        col.addView(Y.bar("STEM LAB", "ic_back", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.pop();
            }
        }));
        final LinearLayout body = Y.col();
        body.setPadding(Y.dp(8f), 0, Y.dp(8f), Y.dp(16f));
        col.addView(Y.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1f));
        final Runnable[] tick = new Runnable[1];
        tick[0] = new Runnable() {
            int seen = -1;
            boolean wasBusy, wasPlaying;
            TextView line, time;
            Bar bar;
            android.widget.SeekBar seek;
            boolean dragging;

            @Override
            public void run() {
                if (seen < 0 || wasBusy != StemEngine.busy || wasPlaying != StemEngine.StemPlayer.playing) {
                    wasBusy = StemEngine.busy;
                    wasPlaying = StemEngine.StemPlayer.playing;
                    body.removeAllViews();
                    line = Lab.text("");
                    time = Lab.text("");
                    bar = new Bar(M);
                    seek = new android.widget.SeekBar(M);
                    seek.setMax(1000);
                    Y.styleSeek(seek);
                    dragging = false;
                    final TextView shown = time;
                    seek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                        @Override
                        public void onProgressChanged(android.widget.SeekBar b, int p, boolean user) {
                            if (user) {
                                long all = StemEngine.StemPlayer.total;
                                shown.setText(clock(all * p / 1000) + " / " + clock(all));
                            }
                        }

                        @Override
                        public void onStartTrackingTouch(android.widget.SeekBar b) {
                            dragging = true;
                        }

                        @Override
                        public void onStopTrackingTouch(android.widget.SeekBar b) {
                            dragging = false;
                            StemEngine.StemPlayer.seek(StemEngine.StemPlayer.total * b.getProgress() / 1000);
                        }
                    });
                    build(M, app, body, line, bar, time, seek);
                }
                seen = StemEngine.version;
                line.setText(StemEngine.status.length() == 0 ? "Ready. Everything runs on this phone." : StemEngine.status);
                bar.set(StemEngine.percent);
                long t = StemEngine.busy ? 0 : StemEngine.StemPlayer.length(app), f = StemEngine.StemPlayer.frame;
                if (!dragging) {
                    time.setText(t > 0 ? clock(f) + " / " + clock(t) : "");
                    seek.setProgress(t > 0 ? (int) (f * 1000 / t) : 0);
                }
                if (col.isAttachedToWindow()) {
                    col.postDelayed(this, 300);
                }
            }
        };
        col.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                col.removeCallbacks(tick[0]);
                col.post(tick[0]);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                col.removeCallbacks(tick[0]);
                StemEngine.StemPlayer.stop();
            }
        });
        return col;
    }

    private static String clock(long frames) {
        long s = frames / StemDsp.RATE;
        return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
    }

    private static void build(final Main M, final Context app, LinearLayout body, TextView line, Bar bar, TextView time, android.widget.SeekBar seek) {
        final Engine.T cur = M.e.cur();
        if (StemEngine.busy) {
            Scr.section(body, "PROCESSING", line, Lab.pad(bar), Lab.buttons(Y.btn("Cancel", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    StemEngine.cancel();
                }
            })), Lab.note("You can leave this screen. Keep the app open until it finishes."));
            return;
        }
        Scr.section(body, "SOURCE",
            Lab.text(cur == null ? "Play a track first, then separate it here." : cur.title),
            Y.seg(MODES, StemEngine.mode, new Y.IntCb() {
                @Override
                public void on(int i) {
                    StemEngine.mode = i;
                    M.sp.edit().putInt("stemMode", i).apply();
                }
            }),
            Lab.buttons(Y.gbtn("Separate playing track", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Engine.T t = M.e.cur();
                    if (StreamPlayer.active()) {
                        M.flash("Online songs can't be separated");
                    } else if (t == null) {
                        M.flash("PICK OR PLAY A TRACK FIRST");
                    } else {
                        StemEngine.start(app, t.u, t.title);
                    }
                }
            })), line,
            Lab.note("Low memory works on 3.9 s pieces instead of 7.8 s: less RAM, but the stems can differ from Balanced. High quality overlaps the parts more and takes about 1.5 times as long. A new separation replaces the previous one."));
        final String title = StemEngine.title(app);
        if (title == null) {
            return;
        }
        LinearLayout mixer = Y.row();
        mixer.setPadding(Y.dp(6f), Y.dp(8f), Y.dp(6f), Y.dp(8f));
        for (int i = 0; i < 4; i++) {
            final int k = i;
            LinearLayout strip = Y.col();
            strip.setPadding(Y.dp(2f), 0, Y.dp(2f), 0);
            strip.addView(center(Y.t(StemEngine.NAMES[i], 11f, Y.INK, true)));
            Ui.VSlider s = new Ui.VSlider(M);
            s.min = -30f;
            s.max = 6f;
            s.thumbOnly = true;
            s.set(StemEngine.StemPlayer.db[k]);
            final TextView level = center(Y.t(level(StemEngine.StemPlayer.db[k]), 11f, Y.INK2, false));
            s.cb = new Ui.VSlider.Cb() {
                @Override
                public void v(float f, boolean done) {
                    StemEngine.StemPlayer.db[k] = f;
                    level.setText(level(f));
                }
            };
            strip.addView(s, new LinearLayout.LayoutParams(-1, Y.dp(170f)));
            strip.addView(level);
            strip.addView(toggle("Mute", StemEngine.StemPlayer.mute, k), Y.lp(-1, -2, 6f));
            strip.addView(toggle("Solo", StemEngine.StemPlayer.solo, k), Y.lp(-1, -2, 4f));
            mixer.addView(strip, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        Scr.section(body, "MIXER  -  " + title, mixer,
            Lab.buttons(Y.gbtn(StemEngine.StemPlayer.playing ? "Pause stems" : "Play stems", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (StemEngine.StemPlayer.playing) {
                        StemEngine.StemPlayer.stop();
                    } else {
                        StemEngine.StemPlayer.play(app);
                    }
                    StemEngine.version++;
                }
            }), Y.btn("Back to start", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    StemEngine.StemPlayer.stop();
                    StemEngine.StemPlayer.frame = 0;
                }
            })), seek, time);
        View[] exports = new View[4];
        for (int i = 0; i < 4; i++) {
            final int k = i;
            exports[i] = Y.btn("Export " + StemEngine.NAMES[i] + " (WAV)", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.flash("EXPORTING " + StemEngine.NAMES[k]);
                    new Thread("stemexport") {
                        @Override
                        public void run() {
                            String msg;
                            try {
                                StemEngine.export(app, k);
                                msg = StemEngine.NAMES[k] + " saved to Music/AMP.C Stems";
                            } catch (Exception e) {
                                msg = "Export failed: " + e.getMessage();
                            }
                            final String m = msg;
                            M.h.post(new Runnable() {
                                @Override
                                public void run() {
                                    M.flash(m);
                                }
                            });
                        }
                    }.start();
                }
            });
        }
        Scr.section(body, "EXPORT  -  32-bit float, 44.1 kHz", Lab.buttons(exports));
    }

    private static TextView center(TextView t) {
        t.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        t.setSingleLine(true);
        t.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return t;
    }

    private static String level(float db) {
        return db <= -30f ? "off" : (db > 0 ? "+" : "") + Math.round(db) + " dB";
    }

    private static View toggle(String label, final boolean[] state, final int k) {
        final LinearLayout box = Y.col();
        final String l = label;
        final Runnable[] draw = new Runnable[1];
        draw[0] = new Runnable() {
            @Override
            public void run() {
                box.removeAllViews();
                View.OnClickListener c = new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        state[k] = !state[k];
                        draw[0].run();
                    }
                };
                TextView b = state[k] ? Y.gbtn(l, c) : Y.btn(l, c);
                b.setPadding(0, b.getPaddingTop(), 0, b.getPaddingBottom());
                b.setSingleLine(true);
                b.setTextSize(11f);
                box.addView(b, new LinearLayout.LayoutParams(-1, -2));
            }
        };
        draw[0].run();
        return box;
    }

    /** Progress bar in theme colours. */
    static final class Bar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int pct;

        Bar(Context c) {
            super(c);
        }

        void set(int v) {
            if (v != pct) {
                pct = v;
                invalidate();
            }
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(View.MeasureSpec.getSize(w), com.aura.player.Y.dp(14f));
        }

        @Override
        protected void onDraw(Canvas cv) {
            float r = Th.pix() ? 0 : getHeight() / 2f;
            Th.pc(p, com.aura.player.Y.LB);
            cv.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, p);
            Th.onLine(p, com.aura.player.Y.LF);
            cv.drawRoundRect(0, 0, getWidth() * pct / 100f, getHeight(), r, r, p);
        }
    }
}
