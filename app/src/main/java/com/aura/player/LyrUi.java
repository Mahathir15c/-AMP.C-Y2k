package com.aura.player;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.FileInputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 10.5: lyrics panel on the Player screen. Appears only when the playing file has lyrics in its metadata (see {@link LyrParse}).
 * Synced lyrics (LRC time tags / ID3 SYLT) highlight the current line and scroll with the music; tap a line to jump there.
 * Plain lyrics are shown as text. Bangla, Hindi, English and Urdu: lines are centred and each line picks its own text direction
 * (Urdu reads right-to-left). File reading runs on a private thread, never on the UI or audio threads.
 */
final class LyrUi {
    private LyrUi() {
    }

    private static final ExecutorService EX = Executors.newSingleThreadExecutor();

    /** 13.5: where the lyrics take their position from: the library engine, or a streamed song (TIDAL / add-on). */
    interface Clock {
        boolean has();

        boolean paused();

        /** Position of the music in ms. */
        long pos();

        /** How far the speaker is behind {@link #pos()}, in ms. */
        double lag();

        void seek(long ms);
    }

    static final class Box {
        final Main M;
        final Engine e;
        final Clock clk;
        final LinearLayout panel;
        final TextView head;
        final ScrollView sv;
        final LinearLayout list;
        final Handler h = new Handler(Looper.getMainLooper());
        String key = "";
        LyrParse.Result res;
        TextView[] views = new TextView[0];
        int cur = -1;
        int picked = -1;
        long pickedAt;
        boolean attached, browsing;
        long touchAt, progUntil;
        TextView offTv, nowTv;
        long lagAt;
        double lagMs;

        /** Small tappable header control, themed like the rest of the panel. */
        TextView ctl(String txt) {
            TextView t = Y.t(txt, 11.0f, Y.LF, true);
            t.setPadding(Y.dp(9.0f), Y.dp(5.0f), Y.dp(9.0f), Y.dp(5.0f));
            return t;
        }

        int offset() {
            return M.sp.getInt("lyr_off", 0);
        }

        void setOffset(int ms) {
            ms = Math.max(-2000, Math.min(2000, ms));
            M.sp.edit().putInt("lyr_off", ms).apply();
            offTv.setText(ms == 0 ? "SYNC 0 ms" : "SYNC " + (ms > 0 ? "+" : "") + ms + " ms");
            cur = -2;      // force the highlight to be recomputed with the new offset
            follow();
        }

        /** Output latency of the native stream (the decoder runs ahead of the speaker by this much). Refreshed every 3 s. */
        double lag() {
            long now = SystemClock.uptimeMillis();
            if (now - lagAt > 3000L) {
                lagAt = now;
                double v = 0;
                try {
                    Sink.Oboe o = Lab.oboe();
                    if (o != null) {
                        String lat = Nat.field(o.info(), "lat");
                        if (lat.length() > 0) {
                            v = Math.max(0, Math.min(400, Double.parseDouble(lat)));
                        }
                    }
                } catch (Throwable ignored) {
                }
                lagMs = v;
            }
            return lagMs;
        }

        Box(Main m, Engine engine) {
            this(m, engine, null);
        }

        /** 13.5: lyrics box for a streamed song; fill it with {@link #bindStream}. */
        Box(Main m, Clock clock) {
            this(m, null, clock);
        }

        private Box(Main m, Engine engine, Clock clock) {
            this.M = m;
            this.e = engine;
            this.clk = clock != null ? clock : new Clock() {
                @Override
                public boolean has() {
                    return Box.this.e.cur() != null;
                }

                @Override
                public boolean paused() {
                    return Box.this.e.paused;
                }

                @Override
                public long pos() {
                    return Box.this.e.curPos();
                }

                @Override
                public double lag() {
                    return Box.this.lag();
                }

                @Override
                public void seek(long ms) {
                    Box.this.e.seek(ms);
                }
            };
            Context cx = m;
            Ui.Panel p = Y.panel(2, false);
            panel = Y.col();
            panel.setPadding(Y.dp(12.0f), Y.dp(10.0f), Y.dp(12.0f), Y.dp(10.0f));
            head = Y.t("LYRICS", 11.0f, -6567078, true);
            LinearLayout hrow = Y.row();
            hrow.setGravity(Gravity.CENTER_VERTICAL);
            hrow.addView(head, new LinearLayout.LayoutParams(0, -2, 1.0f));
            offTv = ctl("SYNC 0 ms");
            offTv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setOffset(0);
                }
            });
            TextView minus = ctl("\u2212");
            minus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setOffset(offset() - 100);
                }
            });
            TextView plus = ctl("+");
            plus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setOffset(offset() + 100);
                }
            });
            nowTv = ctl("NOW");
            nowTv.setVisibility(View.GONE);
            nowTv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    browsing = false;
                    touchAt = 0;
                    nowTv.setVisibility(View.GONE);
                    centre(cur, false);
                }
            });
            hrow.addView(nowTv);
            hrow.addView(minus);
            hrow.addView(offTv);
            hrow.addView(plus);
            panel.addView(hrow);
            sv = new ScrollView(cx) {
                @Override
                public boolean dispatchTouchEvent(MotionEvent ev) {
                    // 11.1: a finger that starts on a lyric line is consumed by that line, so the old listener on this view never saw
                    // the DOWN and the page behind stole the drag. Claim the gesture here, before any child sees it.
                    int a = ev.getActionMasked();
                    if (a == MotionEvent.ACTION_DOWN) {
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        touchAt = SystemClock.uptimeMillis();
                    } else if (a == MotionEvent.ACTION_MOVE) {
                        touchAt = SystemClock.uptimeMillis();
                        browsing = true;
                        if (res != null && res.synced) {
                            nowTv.setVisibility(View.VISIBLE);
                        }
                    } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                        touchAt = SystemClock.uptimeMillis();
                    }
                    return super.dispatchTouchEvent(ev);
                }
            };
            sv.setVerticalScrollBarEnabled(false);
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            list = new LinearLayout(cx);
            list.setOrientation(LinearLayout.VERTICAL);
            sv.addView(list, new ScrollView.LayoutParams(-1, -2));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, Math.min(Y.dp(240.0f), m.scrH / 3));
            slp.topMargin = Y.dp(6.0f);
            panel.addView(sv, slp);
            p.addView(panel);
            wrap = p;
            wrap.setVisibility(View.GONE);
            sv.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v, MotionEvent ev) {
                    touchAt = SystemClock.uptimeMillis();
                    int a = ev.getActionMasked();
                    if (a == MotionEvent.ACTION_DOWN && v.getParent() != null) {
                        v.getParent().requestDisallowInterceptTouchEvent(true);   // scroll the lyrics, not the page behind them
                    }
                    if (a == MotionEvent.ACTION_MOVE) {
                        browsing = true;
                        if (res != null && res.synced) {
                            nowTv.setVisibility(View.VISIBLE);
                        }
                    }
                    return false;
                }
            });
            sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
                @Override
                public void onScrollChange(View v, int x, int y, int ox, int oy) {
                    if (SystemClock.uptimeMillis() > progUntil) {      // the user (finger or fling) moved it, not the follower
                        touchAt = SystemClock.uptimeMillis();
                        browsing = true;
                        if (res != null && res.synced) {
                            nowTv.setVisibility(View.VISIBLE);
                        }
                    }
                }
            });
            offTv.setText(offset() == 0 ? "SYNC 0 ms" : "SYNC " + (offset() > 0 ? "+" : "") + offset() + " ms");
            wrap.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    attached = true;
                    h.removeCallbacks(tick);
                    h.post(tick);
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    attached = false;
                    h.removeCallbacks(tick);
                }
            });
        }

        final View wrap;

        View view() {
            return wrap;
        }

        final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!attached) {
                    return;
                }
                try {
                    follow();
                } catch (Throwable ignored) {
                }
                h.postDelayed(this, (clk.paused() || !clk.has()) ? 250L : 70L);
            }
        };

        /** Called whenever the engine reports a change: loads the lyrics of a new track in the background. */
        void bind(final Engine.T t) {
            if (t == null || t.u == null) {
                key = "";
                clear();
                return;
            }
            final String k = t.u.toString();
            if (k.equals(key)) {
                return;
            }
            key = k;
            clear();
            EX.execute(new Runnable() {
                @Override
                public void run() {
                    LyrParse.Result r = null;
                    ParcelFileDescriptor pfd = null;
                    try {
                        pfd = M.getContentResolver().openFileDescriptor(t.u, "r");
                        if (pfd != null) {
                            FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
                            r = LyrParse.read(in.getChannel());
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        try {
                            if (pfd != null) {
                                pfd.close();
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    final LyrParse.Result fr = r;
                    h.post(new Runnable() {
                        @Override
                        public void run() {
                            if (k.equals(key)) {
                                show(fr);
                            }
                        }
                    });
                }
            });
        }

        /** 13.5: loads the lyrics of a streamed song (from LRCLIB) when {@code k} is new; otherwise does nothing. */
        void bindStream(final String k, final String title, final String artist, final long durMs) {
            if (k == null || k.length() == 0 || title == null || title.length() == 0) {
                if (key.length() > 0) {
                    key = "";
                    clear();
                }
                return;
            }
            if (k.equals(key)) {
                return;
            }
            key = k;
            clear();
            EX.execute(new Runnable() {
                @Override
                public void run() {
                    final LyrParse.Result fr = Lrclib.find(title, artist, durMs);
                    h.post(new Runnable() {
                        @Override
                        public void run() {
                            if (k.equals(key)) {
                                show(fr);
                            }
                        }
                    });
                }
            });
        }

        /** 14.0: shows lyrics an add-on supplied (time-stamped LRC when it has them, otherwise plain text). */
        void bindProvider(String k, AddonJson.Lyrics l) {
            String pk = "P:" + k;
            if (pk.equals(key)) {
                return;
            }
            key = pk;
            clear();
            show(LyrParse.fromText(l.synced.length() > 0 ? l.synced : l.plain));
        }

        void clear() {
            res = null;
            cur = -1;
            picked = -1;
            browsing = false;
            views = new TextView[0];
            list.removeAllViews();
            wrap.setVisibility(View.GONE);
        }

        void show(LyrParse.Result r) {
            list.removeAllViews();
            cur = -1;
            picked = -1;
            browsing = false;
            nowTv.setVisibility(View.GONE);
            boolean any = false;
            if (r != null) {
                for (LyrParse.Line l : r.lines) {
                    if (l.text.trim().length() > 0) {
                        any = true;
                        break;
                    }
                }
            }
            if (!any) {
                clear();
                return;
            }
            res = r;
            views = new TextView[r.lines.size()];
            for (int i = 0; i < views.length; i++) {
                final LyrParse.Line l = r.lines.get(i);
                TextView tv = Y.t(l.text.length() == 0 ? " " : l.text, 15.0f, r.synced ? (Y.LF & 0x00FFFFFF) | 0xA8000000 : Y.LF, false);
                tv.setTypeface(Typeface.DEFAULT);                      // system font: has Bangla, Devanagari and Arabic / Urdu glyphs
                tv.setIncludeFontPadding(true);                         // Indic matras and Urdu marks are tall; do not clip them
                tv.setGravity(Gravity.CENTER_HORIZONTAL);
                tv.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
                tv.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);  // Urdu line right-to-left, English / Hindi / Bangla left-to-right
                tv.setLineSpacing(0.0f, 1.2f);
                tv.setPadding(0, l.text.length() == 0 ? Y.dp(4.0f) : Y.dp(5.0f), 0, l.text.length() == 0 ? Y.dp(4.0f) : Y.dp(5.0f));
                tv.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
                final int li = i;
                tv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        pick(li);
                        if (res != null && res.synced) {
                            try {
                                clk.seek(Math.max(0L, l.ms));       // jump to exactly this part of the song
                                browsing = false;
                                touchAt = 0;
                                nowTv.setVisibility(View.GONE);
                                cur = -2;
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                });
                tv.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        pick(li);
                        try {
                            android.content.ClipboardManager cm = (android.content.ClipboardManager) M.getSystemService(Context.CLIPBOARD_SERVICE);
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("lyrics", l.text));
                            M.flash("LINE COPIED");
                        } catch (Throwable ignored) {
                        }
                        return true;
                    }
                });
                list.addView(tv);
                views[i] = tv;
            }
            head.setText(r.synced ? "LYRICS \u00b7 SYNCED" : "LYRICS");
            offTv.setVisibility(r.synced ? View.VISIBLE : View.GONE);
            boolean wasHidden = wrap.getVisibility() != View.VISIBLE;
            wrap.setVisibility(View.VISIBLE);
            if (wasHidden) {
                Mo.reveal(wrap);   // one smooth fade-in when lyrics appear, instead of popping on/off
            }
            sv.scrollTo(0, 0);
            follow();
        }

        /** Marks the line the user tapped (a soft background) so a part of the song can be picked while scrolling freely. */
        void pick(int i) {
            if (picked >= 0 && picked < views.length) {
                views[picked].setBackgroundColor(0);
            }
            picked = i;
            pickedAt = SystemClock.uptimeMillis();
            if (i >= 0 && res != null && !res.synced) {
                h.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (picked >= 0 && SystemClock.uptimeMillis() - pickedAt >= 3000L) {
                            pick(-1);
                        }
                    }
                }, 3000L);
            }
            if (i >= 0 && i < views.length) {
                views[i].setBackgroundColor((Y.GD & 0x00FFFFFF) | 0x33000000);
            }
        }

        void centre(int idx, boolean smooth) {
            if (idx < 0 || idx >= views.length) {
                return;
            }
            final TextView v = views[idx];
            final boolean sm = smooth && Mo.on();
            sv.post(new Runnable() {
                @Override
                public void run() {
                    int y = Math.max(0, v.getTop() - (sv.getHeight() - v.getHeight()) / 2);
                    progUntil = SystemClock.uptimeMillis() + (sm ? 450L : 120L);
                    if (sm) {
                        sv.smoothScrollTo(0, y);
                    } else {
                        sv.scrollTo(0, y);
                    }
                }
            });
        }

        /** Highlights the line that matches what is audible right now and keeps it centred (unless the user is browsing). */
        void follow() {
            LyrParse.Result r = res;
            if (r == null || !r.synced || views.length == 0) {
                return;
            }
            // curPos() is the decoder position (a pending seek counts at once); the speaker is lag() behind it.
            long pos = clk.pos() - (long) (clk.paused() ? 0.0 : clk.lag()) + offset() + 40;
            int lo = 0, hi = r.lines.size() - 1, idx = -1;
            while (lo <= hi) {                       // last line whose time stamp is <= pos
                int mid = (lo + hi) >>> 1;
                if (r.lines.get(mid).ms <= pos) {
                    idx = mid;
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            long now = SystemClock.uptimeMillis();
            if (browsing && now - touchAt > 4000L) {
                browsing = false;                    // the user stopped browsing: come back to the music
                nowTv.setVisibility(View.GONE);
                centre(idx < 0 ? cur : idx, true);
            }
            // 11.9: the tapped-line highlight goes away once the song has moved off that line
            if (picked >= 0 && idx != picked && now - pickedAt > 1500L) {
                pick(-1);
            }
            if (idx == cur) {
                return;
            }
            if (cur >= 0 && cur < views.length) {
                style(views[cur], false);
            }
            cur = idx;
            if (idx >= 0) {
                style(views[idx], true);
                if (!browsing) {
                    centre(idx, true);
                }
            }
        }

        void style(TextView v, boolean on) {
            Th.tc(v, on ? Y.LF : (Y.LF & 0x00FFFFFF) | 0xA8000000);
            v.setTextSize(on ? 18.0f : 15.0f);
            v.setTypeface(Typeface.DEFAULT, on ? Typeface.BOLD : Typeface.NORMAL);
        }
    }
}
