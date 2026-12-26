package com.aura.player;

import android.graphics.Bitmap;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * 13.5: the Player screen for streamed songs (TIDAL and Open Source add-ons). It is built like the library Player
 * screen, without the equalizer, and it is completely separate from the library player: it never touches the library
 * queue, EQ or DSP. TIDAL songs are played by the TIDAL app and controlled from here; add-on songs play in
 * {@link StreamPlayer}. Lyrics come from LRCLIB and show exactly like the library lyrics.
 */
final class SPlayer {
    static final int TIDAL = 0, ADDON = 1;
    /** Tidal track id of the song AMP.C asked for (for "Open in TIDAL"); empty when unknown. */
    static String tidalId = "";

    private SPlayer() {
    }

    // ------------------------------------------------------------------ source switch

    private static boolean has(int s) {
        // The selected track remains present while its add-on resolves/downloads the source.
        return s == TIDAL ? TidalCtl.has() : StreamPlayer.busy();
    }

    private static String title(int s) {
        return s == TIDAL ? TidalCtl.title() : StreamPlayer.title;
    }

    private static String artist(int s) {
        return s == TIDAL ? TidalCtl.artist() : StreamPlayer.artist;
    }

    private static String album(int s) {
        return s == TIDAL ? TidalCtl.album() : StreamPlayer.info;
    }

    private static Bitmap art(int s) {
        return s == TIDAL ? TidalCtl.art() : StreamPlayer.art;
    }

    private static boolean playing(int s) {
        return s == TIDAL ? TidalCtl.playing() : StreamPlayer.playing();
    }

    private static boolean loading(int s) {
        return s == TIDAL ? TidalCtl.loading() : StreamPlayer.loading();
    }

    private static long pos(int s) {
        return s == TIDAL ? TidalCtl.pos() : StreamPlayer.pos();
    }

    private static long dur(int s) {
        return s == TIDAL ? TidalCtl.dur() : StreamPlayer.dur();
    }

    private static void seek(int s, long ms) {
        if (s == TIDAL) {
            TidalCtl.seek(ms);
        } else {
            StreamPlayer.seek((int) ms);
        }
    }

    private static String time(long ms) {
        long sec = Math.max(0, ms / 1000);
        return (sec / 60) + ":" + (sec % 60 < 10 ? "0" : "") + (sec % 60);
    }

    /** Starts a TIDAL song in the TIDAL app and opens the player screen. The library player is paused first. */
    static void playTidalSong(String id, String title, String artist) {
        Main m = Main.I;
        pauseLibrary(m);
        tidalId = id == null ? "" : id;
        TidalCtl.playSong(m, title, artist);
        m.push(player(TIDAL));
    }

    static void playTidalPlaylist(String id, String name) {
        Main m = Main.I;
        pauseLibrary(m);
        tidalId = "";
        TidalCtl.playPlaylist(m, name);
        m.push(player(TIDAL));
    }

    /** Streams and the library never play together. */
    static void pauseLibrary(Main m) {
        try {
            if (m.e != null && !m.e.paused) {
                m.e.toggle();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 14.0: the stream queue. Tap a song to play it, long-press to remove it (the playing song stays). */
    static View queue() {
        final Main M = Main.I;
        LinearLayout col = Y.col();
        col.addView(Y.bar("QUEUE", "ic_down", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.pop();
            }
        }));
        LinearLayout body = Y.col();
        body.setPadding(Y.dp(10.0f), Y.dp(8.0f), Y.dp(10.0f), Y.dp(10.0f));
        java.util.List<AddonHub.Hit> items = StreamPlayer.queueItems();
        Ui.Panel p = Y.panel(2, false);
        LinearLayout rows = Y.col();
        for (int i = 0; i < items.size(); i++) {
            final int at = i;
            AddonHub.Hit h = items.get(i);
            View r = Y.rowNavLcd((i == StreamPlayer.queueIndex() ? "\u25b6 " : "") + h.t.title, h.t.artists.length() > 0 ? h.t.artists + " \u00b7 " + h.a.m.name : h.a.m.name,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            StreamPlayer.playIndex(at);
                            M.pop();
                        }
                    });
            r.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    StreamPlayer.remove(at);
                    M.replaceTop(queue());
                    return true;
                }
            });
            rows.addView(r);
        }
        if (items.isEmpty()) {
            rows.addView(Y.rowInfoLcd("Queue", "Empty"));
        }
        p.addView(rows);
        body.addView(p);
        col.addView(Y.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        return col;
    }

    // ------------------------------------------------------------------ screen

    static View player(final int src) {
        final Main M = Main.I;
        StreamPlayer.loadPrefs();
        LinearLayout col = Y.col();
        final ImageView queueButton = Y.ibtn("ic_queue", 40, new View.OnClickListener() {
            @Override
            public void onClick(View v) { M.push(queue()); }
        });
        queueButton.setVisibility(src == ADDON ? View.VISIBLE : View.GONE);
        col.addView(Y.bar("PLAYER", "ic_down", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                M.pop();
            }
        }, queueButton));
        final LinearLayout col2 = Y.col();
        col2.setPadding(Y.dp(10.0f), Y.dp(8.0f), Y.dp(10.0f), Y.dp(10.0f));
        int min = Math.min(M.scrW - Y.dp(60.0f), (int) (M.scrH * 0.3f));
        Ui.Panel panel = Y.panel(0, true);
        panel.setPadding(Y.dp(14.0f), Y.dp(14.0f), Y.dp(14.0f), Y.dp(14.0f));
        final ImageView artView = M.artView(0, 10.0f);
        artView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        FrameLayout artHolder = new FrameLayout(M);
        artHolder.setClipChildren(false);
        artHolder.addView(artView, new FrameLayout.LayoutParams(-1, -1));
        final TextView badge = new TextView(M);
        badge.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        badge.setTextSize(11.0f);
        badge.setSingleLine(true);
        badge.setLetterSpacing(0.04f);
        badge.setPadding(Y.dp(8.0f), Y.dp(3.0f), Y.dp(8.0f), Y.dp(3.0f));
        badge.setVisibility(View.GONE);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, 8388661);
        blp.setMargins(0, Y.dp(8.0f), Y.dp(8.0f), 0);
        artHolder.addView(badge, blp);
        panel.addView(artHolder, new FrameLayout.LayoutParams(min, min, 17));
        col2.addView(panel, new LinearLayout.LayoutParams(-1, -2));

        Ui.Panel panel2 = Y.panel(2, false);
        LinearLayout col3 = Y.col();
        col3.setPadding(Y.dp(12.0f), Y.dp(10.0f), Y.dp(12.0f), Y.dp(10.0f));
        final TextView line = Y.line("", 17.0f, Y.LF, true);
        final TextView line2 = Y.line("", 13.0f, -6567078, true);
        final TextView line3 = Y.line("", 12.0f, -8410806, true);
        col3.addView(line);
        col3.addView(line2, Y.lp(-1, -2, 3.0f));
        col3.addView(line3, Y.lp(-1, -2, 2.0f));
        panel2.addView(col3);
        col2.addView(panel2, Y.lp(-1, -2, 8.0f));

        final SeekBar bar = new SeekBar(M);
        Y.styleSeek(bar);
        bar.setMax(1000);
        final boolean[] drag = {false};
        final TextView t = Y.t("0:00", 14.0f, Y.LF, true);
        final TextView t2 = Y.t("-0:00", 14.0f, Y.LF, true);
        Y.lcd(t, 6.0f);
        Y.lcd(t2, 6.0f);
        t.setPadding(Y.dp(8.0f), Y.dp(4.0f), Y.dp(8.0f), Y.dp(4.0f));
        t2.setPadding(Y.dp(8.0f), Y.dp(4.0f), Y.dp(8.0f), Y.dp(4.0f));
        t.setMinWidth(Y.dp(52.0f));
        t2.setMinWidth(Y.dp(60.0f));
        t.setGravity(17);
        t2.setGravity(17);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            int lastSec = -1;

            @Override
            public void onProgressChanged(SeekBar b, int i, boolean fromUser) {
                if (fromUser) {
                    long d = dur(src);
                    long p = d * i / 1000;
                    t.setText(time(p));
                    t2.setText("-" + time(Math.max(0, d - p)));
                    int sec = (int) (p / 5000);
                    if (sec != lastSec) {
                        lastSec = sec;
                        Hp.tick(b);
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar b) {
                drag[0] = true;
                lastSec = -1;
                Hp.tap(b);
            }

            @Override
            public void onStopTrackingTouch(SeekBar b) {
                Hp.release(b);
                seek(src, dur(src) * b.getProgress() / 1000);
                drag[0] = false;
            }
        });
        LinearLayout row = Y.row();
        row.setGravity(16);
        row.addView(t);
        row.addView(bar, new LinearLayout.LayoutParams(0, -2, 1.0f));
        row.addView(t2);
        col2.addView(row, Y.lp(-1, -2, 6.0f));

        LinearLayout row2 = Y.row();
        row2.setGravity(17);
        final ImageView prev = Y.ibtn("ic_prev", 58, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (src == TIDAL) {
                    TidalCtl.prev();
                } else {
                    StreamPlayer.prev();
                }
            }
        });
        final ImageView play = Y.ibtn("ic_play", 74, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Hp.confirm(v);
                if (src == TIDAL) {
                    if (!TidalCtl.connected()) {
                        TidalCtl.connect(M, new Runnable() {
                            @Override
                            public void run() {
                                TidalCtl.toggle();
                            }
                        });
                    } else {
                        TidalCtl.toggle();
                    }
                } else {
                    StreamPlayer.toggle();
                }
            }
        });
        Y.green(play, 37.0f);
        play.setPadding(Y.dp(18.0f), Y.dp(18.0f), Y.dp(18.0f), Y.dp(18.0f));
        final ImageView next = Y.ibtn("ic_next", 58, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (src == TIDAL) {
                    TidalCtl.next();
                } else {
                    StreamPlayer.next();
                }
            }
        });
        row2.addView(prev);
        ((LinearLayout.LayoutParams) play.getLayoutParams()).setMargins(Y.dp(14.0f), 0, Y.dp(14.0f), 0);
        row2.addView(play);
        row2.addView(next);
        col2.addView(row2, Y.lp(-1, -2, 10.0f));

        // shuffle / repeat use TIDAL's own actions and appear only when TIDAL offers them; there is no EQ button here
        LinearLayout row3 = Y.row();
        row3.setGravity(17);
        final ImageView shuffle = Y.ibtn("ic_shuffle", 44, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (src == TIDAL) {
                    TidalCtl.runCustom("shuffle");
                } else {
                    StreamPlayer.setShuffle(!StreamPlayer.shuffle);
                }
            }
        });
        final ImageView repeat = Y.ibtn("ic_repeat", 44, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (src == TIDAL) {
                    TidalCtl.runCustom("repeat");
                } else {
                    StreamPlayer.cycleRepeat();
                }
            }
        });
        final LinearLayout more = Y.col();
        more.setVisibility(View.GONE);
        final ImageView dots = Y.ibtn("ic_dotsv", 44, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                more.setVisibility(more.getVisibility() == View.GONE ? View.VISIBLE : View.GONE);
            }
        });
        row3.addView(shuffle);
        row3.addView(repeat);
        row3.addView(dots);
        ((LinearLayout.LayoutParams) repeat.getLayoutParams()).setMargins(Y.dp(12.0f), 0, Y.dp(12.0f), 0);
        col2.addView(row3, Y.lp(-1, -2, 10.0f));
        Ui.Panel mp = Y.panel(2, false);
        LinearLayout mc = Y.col();
        if (src == TIDAL) {
            mc.addView(Y.rowNavLcd("Open in TIDAL", "Shows this song inside the TIDAL app", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (tidalId.length() > 0) {
                        TidalCtl.openInTidal(M, "track", tidalId);
                    } else {
                        TidalCtl.openInTidal(M, "", "");
                    }
                }
            }));
            mc.addView(Y.rowNavLcd("Reconnect to TIDAL", "Use this if the buttons stop reacting", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    TidalCtl.disconnect();
                    TidalCtl.connect(M, null);
                }
            }));
        } else {
            mc.addView(Y.rowNavLcd("Queue", "The songs that follow in these results; tap to jump, long-press to remove", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    M.push(queue());
                }
            }));
            mc.addView(Y.rowNavLcd("Stop", "Ends this stream", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    StreamPlayer.stop();
                    M.pop();
                }
            }));
        }
        mp.addView(mc);
        more.addView(mp);
        col2.addView(more, Y.lp(-1, -2, 8.0f));

        final LyrUi.Box lyrics = new LyrUi.Box(M, new LyrUi.Clock() {
            @Override
            public boolean has() {
                return SPlayer.has(src);
            }

            @Override
            public boolean paused() {
                return !SPlayer.playing(src);
            }

            @Override
            public long pos() {
                return SPlayer.pos(src);
            }

            @Override
            public double lag() {
                return 0;
            }

            @Override
            public void seek(long ms) {
                SPlayer.seek(src, ms);
            }
        });
        col2.addView(lyrics.view(), Y.lp(-1, -2, 10.0f));
        final TextView tech = Y.t("", 12.0f, Y.LF, true);
        if (src == ADDON) {
            col2.addView(Y.rowSlider("Software volume", new String[]{"%", "0"}, 100, Math.round(StreamPlayer.vol * 100), new Y.IntCb() {
                @Override
                public void on(int i) {
                    StreamPlayer.setVol(i / 100.0f);
                }
            }), Y.lp(-1, -2, 8.0f));
            Ui.Panel techPanel = Y.panel(2, false);
            LinearLayout tc = Y.col();
            tc.setPadding(Y.dp(12.0f), Y.dp(10.0f), Y.dp(12.0f), Y.dp(10.0f));
            tech.setLineSpacing(0.0f, 1.15f);
            tc.addView(tech);
            techPanel.addView(tc);
            col2.addView(techPanel, Y.lp(-1, -2, 10.0f));
        }

        final Object[] last = new Object[3];   // artwork, title line, state
        final Runnable tick = new Runnable() {
            @Override
            public void run() {
                boolean has = has(src);
                String ti = title(src), ar = artist(src), al = album(src);
                String status = src == TIDAL ? TidalCtl.status : StreamPlayer.error;
                boolean streamBusy = src == ADDON && StreamPlayer.busy();
                Mo.text(line, has ? ti : (status.length() > 0 ? "" : (src == TIDAL ? "Waiting for TIDAL..." : "NOTHING PLAYING")));
                Mo.text(line2, has ? ar : "");
                String detail = streamBusy ? StreamPlayer.stateLabel() : (has && al.length() > 0 ? al : status);
                Mo.text(line3, detail);
                line3.setVisibility(line3.getText().length() > 0 ? View.VISIBLE : View.GONE);
                Bitmap b = art(src);
                if (b != last[0] || (b == null && artView.getDrawable() == null)) {
                    last[0] = b;
                    if (b != null) {
                        artView.setImageBitmap(b);
                    } else {
                        // Match the offline player's real cover fallback instead of leaving an empty square.
                        artView.setImageResource(M.rid("ic_lib"));
                        Th.cf(artView, Y.INK2);
                        int pad = Y.dp(10.0f);
                        artView.setPadding(pad, pad, pad, pad);
                        artView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                    }
                }
                boolean pl = playing(src);
                Mo.artPulse(artView, pl);
                Boolean was = (Boolean) last[2];
                if (was == null || was != pl) {
                    last[2] = pl;
                    play.setImageResource(M.rid(pl ? "ic_pause" : "ic_play"));
                }
                long d = dur(src), p = pos(src);
                if (!drag[0]) {
                    bar.setProgress(d > 0 ? (int) (Math.min(d, p) * 1000 / d) : 0);
                    t.setText(time(p));
                    t2.setText(d > 0 ? "-" + time(Math.max(0, d - p)) : "-0:00");
                }
                boolean tidal = src == TIDAL;
                prev.setAlpha(has ? 1.0f : 0.35f);
                next.setAlpha(has && (tidal || StreamPlayer.hasNext()) ? 1.0f : 0.35f);
                shuffle.setVisibility(tidal ? (TidalCtl.custom("shuffle") != null ? View.VISIBLE : View.GONE) : View.VISIBLE);
                repeat.setVisibility(tidal ? (TidalCtl.custom("repeat") != null ? View.VISIBLE : View.GONE) : View.VISIBLE);
                if (!tidal) {
                    shuffle.setAlpha(StreamPlayer.shuffle ? 1.0f : 0.45f);
                    repeat.setAlpha(StreamPlayer.repeat != 0 ? 1.0f : 0.45f);
                    repeat.setImageResource(M.rid(StreamPlayer.repeat == 2 ? "ic_repeat1" : "ic_repeat"));
                    Pl.applyBadge(badge, StreamPlayer.busy() ? StreamPlayer.tag : Qual.EMPTY);
                    String shownInfo = StreamPlayer.info;
                    tech.setText(has ? "SOURCE   " + shownInfo.replace(" \u00b7 ", "\nFORMAT   ") + "\nQUEUE    " + (StreamPlayer.queueIndex() + 1) + " / " + StreamPlayer.queueSize()
                            + "\nPLAYBACK Android MediaPlayer, no EQ or DSP" : "No stream is playing");
                }
                // The add-on may supply its own lyrics once the song is confirmed playable. Nothing is shown while that is
                // still being decided (resolving, or waiting on the add-on's own lyrics answer); otherwise a LRCLIB lookup
                // would start on the old title/artist and then be yanked away a moment later. One clean reveal, not a flicker.
                AddonJson.Lyrics pl2 = tidal ? null : StreamPlayer.lyrics;
                if (!tidal && StreamPlayer.resolving()) {
                    lyrics.bindStream("", "", "", 0);
                } else if (pl2 != null && has) {
                    lyrics.bindProvider(StreamPlayer.lyricsKey, pl2);   // the add-on's own lyrics come first
                } else if (!tidal && StreamPlayer.lyricsPending) {
                    lyrics.bindStream("", "", "", 0);                   // wait for the add-on's answer before looking elsewhere
                } else {
                    lyrics.bindStream(has ? ti + "|" + ar : "", ti, ar, d);
                }
            }
        };
        // runs with the app's own clock while this screen is on top; removed again when the screen closes
        col.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                if (!M.ticks.contains(tick)) {
                    M.ticks.add(tick);
                }
                if (src == TIDAL && !TidalCtl.connected()) {
                    TidalCtl.connect(M, null);
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                M.ticks.remove(tick);
            }
        });
        col.addView(Y.scroll(col2), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        tick.run();
        return col;
    }
}
