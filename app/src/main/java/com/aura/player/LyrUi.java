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

    static final class Box {
        final Main M;
        final Engine e;
        final LinearLayout panel;
        final TextView head;
        final ScrollView sv;
        final LinearLayout list;
        final Handler h = new Handler(Looper.getMainLooper());
        String key = "";
        LyrParse.Result res;
        TextView[] views = new TextView[0];
        int cur = -1;
        boolean attached;
        long touchAt;

        Box(Main m, Engine engine) {
            this.M = m;
            this.e = engine;
            Context cx = m;
            Ui.Panel p = Y.panel(2, false);
            panel = Y.col();
            panel.setPadding(Y.dp(12.0f), Y.dp(10.0f), Y.dp(12.0f), Y.dp(10.0f));
            head = Y.t("LYRICS", 11.0f, -6567078, true);
            panel.addView(head);
            sv = new ScrollView(cx);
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
                    if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && v.getParent() != null) {
                        v.getParent().requestDisallowInterceptTouchEvent(true);   // scroll the lyrics, not the page behind them
                    }
                    return false;
                }
            });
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
                h.postDelayed(this, 250L);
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

        void clear() {
            res = null;
            cur = -1;
            views = new TextView[0];
            list.removeAllViews();
            wrap.setVisibility(View.GONE);
        }

        void show(LyrParse.Result r) {
            list.removeAllViews();
            cur = -1;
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
                TextView tv = Y.t(l.text.length() == 0 ? " " : l.text, 15.0f, r.synced ? Y.INK2 : Y.INK, false);
                tv.setTypeface(Typeface.DEFAULT);                      // system font: has Bangla, Devanagari and Arabic / Urdu glyphs
                tv.setIncludeFontPadding(true);                         // Indic matras and Urdu marks are tall; do not clip them
                tv.setGravity(Gravity.CENTER_HORIZONTAL);
                tv.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
                tv.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);  // Urdu line right-to-left, English / Hindi / Bangla left-to-right
                tv.setLineSpacing(0.0f, 1.2f);
                tv.setPadding(0, l.text.length() == 0 ? Y.dp(4.0f) : Y.dp(5.0f), 0, l.text.length() == 0 ? Y.dp(4.0f) : Y.dp(5.0f));
                tv.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
                if (r.synced) {
                    tv.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            try {
                                e.seek(l.ms);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
                list.addView(tv);
                views[i] = tv;
            }
            head.setText(r.synced ? "LYRICS · SYNCED" : "LYRICS");
            wrap.setVisibility(View.VISIBLE);
            sv.scrollTo(0, 0);
            follow();
        }

        /** Highlights the line that matches the playback position and keeps it centred (unless the finger is on the lyrics). */
        void follow() {
            LyrParse.Result r = res;
            if (r == null || !r.synced || views.length == 0) {
                return;
            }
            long pos = e.posMs + 150;   // the line lights up a hair early, which reads better than late
            int idx = -1;
            for (int i = 0; i < r.lines.size(); i++) {
                if (r.lines.get(i).ms <= pos) {
                    idx = i;
                } else {
                    break;
                }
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
                if (SystemClock.uptimeMillis() - touchAt > 3000L) {
                    final TextView v = views[idx];
                    sv.post(new Runnable() {
                        @Override
                        public void run() {
                            int y = v.getTop() - (sv.getHeight() - v.getHeight()) / 2;
                            if (Mo.on()) {
                                sv.smoothScrollTo(0, Math.max(0, y));
                            } else {
                                sv.scrollTo(0, Math.max(0, y));
                            }
                        }
                    });
                }
            }
        }

        void style(TextView v, boolean on) {
            Th.tc(v, on ? Y.GD : Y.INK2);
            v.setTextSize(on ? 18.0f : 15.0f);
            v.setTypeface(Typeface.DEFAULT, on ? Typeface.BOLD : Typeface.NORMAL);
        }
    }
}
