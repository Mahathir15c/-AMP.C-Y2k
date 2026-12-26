package com.aura.player;

import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import com.aura.player.Engine;
import com.aura.player.Scr;
import com.aura.player.Ui;
import com.aura.player.Y;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Screen builders: song lists, groups, playlists, search, queue, the Now Playing player and Home. */
public class Pl {
    static Main M() {
        return Main.I;
    }

    static int dp(float f) {
        return Y.dp(f);
    }

    static void bind(View view, final Runnable runnable, final Runnable runnable2, final BaseAdapter baseAdapter) {
        Main M = M();
        if (runnable != null) {
            M.refreshers.add(runnable);
        }
        if (runnable2 != null) {
            M.ticks.add(runnable2);
        }
        if (baseAdapter != null) {
            M.ads.add(baseAdapter);
        }
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View view2) {
            }

            @Override
            public void onViewDetachedFromWindow(View view2) {
                Main main = Main.I;
                if (main != null) {
                    main.refreshers.remove(runnable);
                    main.ticks.remove(runnable2);
                    main.ads.remove(baseAdapter);
                }
            }
        });
    }

    static Ui.Panel hdrPanel(int i) {
        return Y.panel(i, true);
    }

    /** View holder for song-list rows. */
    static class H {
        ImageView art;
        ImageView dn;
        TextView dur;
        ImageView menu;
        ImageView rm;
        TextView sub;
        TextView tag;
        TextView title;
        ImageView up;

        H() {
        }
    }

    /** Builds a song list with row actions. */
    static ListView songList(final List<Engine.T> list, final int i, Runnable runnable) {
        final Main M = M();
        final Engine engine = M.e;
        ListView listView = new ListView(M);
        listView.setDivider(null);
        listView.setVerticalScrollBarEnabled(false);
        listView.setSelector(new ColorDrawable(571750924));
        listView.setClipToPadding(false);
        listView.setPadding(0, dp(4.0f), 0, dp(4.0f));
        BaseAdapter baseAdapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return list.size();
            }

            @Override
            public Object getItem(int i2) {
                return null;
            }

            @Override
            public long getItemId(int i2) {
                return i2;
            }

            @Override
            public View getView(final int i2, View view, ViewGroup viewGroup) {
                H h;
                View view2;
                boolean z;
                String str;
                if (view == null) {
                    LinearLayout row = Y.row();
                    row.setPadding(Pl.dp(8.0f), Pl.dp(6.0f), Pl.dp(6.0f), Pl.dp(6.0f));
                    row.setDescendantFocusability(393216);
                    h = new H();
                    h.art = M.artView(46, 8.0f);
                    row.addView(h.art);
                    LinearLayout col = Y.col();
                    col.setPadding(Pl.dp(10.0f), 0, Pl.dp(6.0f), 0);
                    h.title = Y.line("", 15.0f, Y.INK, false);
                    h.title.setTypeface(Typeface.DEFAULT_BOLD);
                    h.sub = Y.line("", 12.0f, Y.INK2, false);
                    h.tag = Y.t("", 10.0f, Y.GD, true);
                    col.addView(h.title);
                    col.addView(h.sub, Y.lp(-1, -2, 2.0f));
                    row.addView(col, new LinearLayout.LayoutParams(0, -2, 1.0f));
                    h.dur = Y.t("", 12.0f, Y.INK, true);
                    row.addView(h.dur);
                    if (i == 0) {
                        h.menu = Y.ibtn("ic_dotsv", 36, null);
                        ((LinearLayout.LayoutParams) h.menu.getLayoutParams()).leftMargin = Pl.dp(6.0f);
                        row.addView(h.menu);
                    } else {
                        h.up = Y.ibtn("ic_up", 34, null);
                        h.dn = Y.ibtn("ic_down", 34, null);
                        h.rm = Y.ibtn("ic_close", 34, null);
                        ((LinearLayout.LayoutParams) h.up.getLayoutParams()).leftMargin = Pl.dp(6.0f);
                        row.addView(h.up);
                        row.addView(h.dn);
                        row.addView(h.rm);
                    }
                    row.setTag(h);
                    view2 = row;
                } else {
                    h = (H) view.getTag();
                    view2 = view;
                }
                final Engine.T t = (Engine.T) list.get(i2);
                h.title.setText(t.title);
                h.sub.setText((Main.sortM == 3 || Main.fmtF != 0) && i == 0 ? Fmt.label(t) + " · " + t.artist : t.artist + ((t.album.length() <= 0 || i != 0) ? "" : " · " + t.album));
                h.dur.setText(t.dur > 0 ? M.fmt(t.dur) : "");
                M.setArt(h.art, t, 160);
                if (i == 1) {
                    z = i2 == engine.idx;
                } else {
                    z = engine.cur() != null && engine.cur().u.equals(t.u);
                }
                Th.tc(h.title, z ? Y.GD : Y.INK);
                view2.setBackground(z ? Y.g(new int[]{856963596, 1427388940}, 8.0f, 1712601612) : null);
                if (i == 1) {
                    TextView textView = h.tag;
                    if (i2 == engine.idx) {
                        str = "▶ NOW PLAYING";
                    } else {
                        str = t.pn ? "NEXT" : "";
                    }
                    textView.setText(str);
                    h.tag.setVisibility(h.tag.getText().length() > 0 ? 0 : 8);
                    h.up.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view3) {
                        engine.move(i2, i2 - 1);
                        M.saveQueue();
                        M.redraw();
                    } });
                    h.dn.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view3) {
                        engine.move(i2, i2 + 1);
                        M.saveQueue();
                        M.redraw();
                    } });
                    h.rm.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view3) {
                        engine.removeAt(i2);
                        M.saveQueue();
                        M.redraw();
                    } });
                } else {
                    h.tag.setVisibility(8);
                    h.menu.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view3) {
                        M.songMenu(t);
                    } });
                }
                return view2;
            }
        };
        listView.setAdapter((ListAdapter) baseAdapter);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> adapterView, View view, int i2, long j) {
                if (i == 1) {
                    engine.play(i2);
                } else {
                    M.play(list, i2);
                }
            }
        });
        bind(listView, null, null, baseAdapter);
        return listView;
    }

    /** Album / artist / folder group list. */
    static View groups(final Map<String, List<Engine.T>> map, final boolean z) {
        final Main M = M();
        final ArrayList arrayList = new ArrayList(map.keySet());
        ListView listView = new ListView(M);
        listView.setDivider(null);
        listView.setVerticalScrollBarEnabled(false);
        listView.setSelector(new ColorDrawable(571750924));
        BaseAdapter baseAdapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return arrayList.size();
            }

            @Override
            public Object getItem(int i) {
                return null;
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View view, ViewGroup viewGroup) {
                H h;
                View view2;
                if (view == null) {
                    LinearLayout row = Y.row();
                    row.setPadding(Pl.dp(8.0f), Pl.dp(7.0f), Pl.dp(8.0f), Pl.dp(7.0f));
                    H h2 = new H();
                    h2.art = M.artView(50, 8.0f);
                    row.addView(h2.art);
                    LinearLayout col = Y.col();
                    col.setPadding(Pl.dp(10.0f), 0, 0, 0);
                    h2.title = Y.line("", 15.0f, Y.INK, false);
                    h2.title.setTypeface(Typeface.DEFAULT_BOLD);
                    h2.sub = Y.line("", 12.0f, Y.INK2, false);
                    col.addView(h2.title);
                    col.addView(h2.sub, Y.lp(-1, -2, 2.0f));
                    row.addView(col, new LinearLayout.LayoutParams(0, -2, 1.0f));
                    row.addView(Y.ic("ic_chev", 22, Y.INK));
                    row.setTag(h2);
                    h = h2;
                    view2 = row;
                } else {
                    h = (H) view.getTag();
                    view2 = view;
                }
                String str = (String) arrayList.get(i);
                List list = (List) map.get(str);
                h.title.setText(str);
                h.sub.setText(list.size() + (list.size() == 1 ? " track" : " tracks") + (z ? " · " + ((Engine.T) list.get(0)).artist : ""));
                M.setArt(h.art, (Engine.T) list.get(0), 160);
                return view2;
            }
        };
        listView.setAdapter((ListAdapter) baseAdapter);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> adapterView, View view, int i, long j) {
                String str = (String) arrayList.get(i);
                M.push(Pl.group(str, M.sorted((List) map.get(str))));
            }
        });
        bind(listView, null, null, baseAdapter);
        return listView;
    }

    /** Playlists screen. */
    static View playlists() {
        final Main M = M();
        LinearLayout col = Y.col();
        col.addView(Y.gbtn("+ New playlist", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Y.input("New playlist", "", new Y.StrCb() {
                @Override
                public void on(String str) {
                    if (!M.pls.containsKey(str)) {
                        M.pls.put(str, new ArrayList());
                    }
                    M.savePls();
                    M.renderLib();
                }
            });
        } }), Y.lp(-1, -2, 8.0f));
        ((LinearLayout.LayoutParams) col.getChildAt(0).getLayoutParams()).setMargins(dp(8.0f), dp(8.0f), dp(8.0f), dp(4.0f));
        final ArrayList arrayList = new ArrayList(M.pls.keySet());
        ListView listView = new ListView(M);
        listView.setDivider(null);
        listView.setSelector(new ColorDrawable(571750924));
        listView.setAdapter((ListAdapter) new BaseAdapter() {
            @Override
            public int getCount() {
                return arrayList.size();
            }

            @Override
            public Object getItem(int i) {
                return null;
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View view, ViewGroup viewGroup) {
                String str = (String) arrayList.get(i);
                LinearLayout row = Y.row();
                row.setPadding(Pl.dp(12.0f), Pl.dp(12.0f), Pl.dp(10.0f), Pl.dp(12.0f));
                row.addView(Y.ic("ic_queue", 26, Y.INK));
                LinearLayout col2 = Y.col();
                col2.setPadding(Pl.dp(12.0f), 0, 0, 0);
                col2.addView(Y.t(str, 15.0f, Y.INK, false));
                col2.addView(Y.t(M.pls.get(str).size() + " tracks", 12.0f, Y.INK2, false), Y.lp(-1, -2, 2.0f));
                row.addView(col2, new LinearLayout.LayoutParams(0, -2, 1.0f));
                row.addView(Y.ic("ic_chev", 22, Y.INK));
                return row;
            }
        });
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> adapterView, View view, int i, long j) {
                M.push(Pl.playlistScreen((String) arrayList.get(i)));
            }
        });
        if (arrayList.isEmpty()) {
            TextView t = Y.t("No playlists yet.", 14.0f, Y.INK2, true);
            t.setPadding(dp(14.0f), dp(20.0f), 0, 0);
            col.addView(t);
        } else {
            col.addView(listView, new LinearLayout.LayoutParams(-1, 0, 1.0f));
        }
        return col;
    }

    /** One group page. */
    static View group(String str, List<Engine.T> list) {
        final Main M = M();
        LinearLayout col = Y.col();
        col.addView(Y.bar(str.toUpperCase(), "ic_back", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.pop();
        } }, new View[0]));
        col.addView(playRow(list), Y.lp(-1, -2, 0.0f));
        Ui.Panel panel = Y.panel(1, false);
        panel.addView(songList(list, 0, null));
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, 0, 1.0f);
        layoutParams.setMargins(dp(8.0f), 0, dp(8.0f), dp(8.0f));
        col.addView(panel, layoutParams);
        return col;
    }

    /** Play / shuffle button row. */
    static View playRow(final List<Engine.T> list) {
        final Main M = M();
        LinearLayout row = Y.row();
        row.setPadding(dp(8.0f), dp(8.0f), dp(8.0f), dp(8.0f));
        TextView gbtn = Y.gbtn("▶ Play all", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            if (list.isEmpty()) {
                return;
            }
            M.play(list, 0);
        } });
        TextView btn = Y.btn("Shuffle", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            if (list.isEmpty()) {
                return;
            }
            ArrayList arrayList = new ArrayList(list);
            Collections.shuffle(arrayList);
            M.play(arrayList, 0);
        } });
        row.addView(gbtn, new LinearLayout.LayoutParams(0, -2, 1.0f));
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(0, -2, 1.0f);
        layoutParams.leftMargin = dp(8.0f);
        row.addView(btn, layoutParams);
        return row;
    }

    /** Click handler for the playlist overflow menu (was Pl$13). */
    static class PlaylistMenuClick implements View.OnClickListener {
        Main val$m;
        String val$name;
        List val$tracks;

        PlaylistMenuClick(String str, Main main, List list) {
            this.val$name = str;
            this.val$m = main;
            this.val$tracks = list;
        }

        @Override
        public void onClick(View view) {
            Y.list(this.val$name, new String[]{"Rename", "Delete playlist", "Remove a track…"}, new Y.IntCb() {
                @Override
                public void on(int i) {
                    if (i != 0) {
                        if (i == 1) {
                            PlaylistMenuClick.this.val$m.pls.remove(PlaylistMenuClick.this.val$name);
                            PlaylistMenuClick.this.val$m.savePls();
                            PlaylistMenuClick.this.val$m.pop();
                            PlaylistMenuClick.this.val$m.renderLib();
                            return;
                        }
                        String[] strArr = new String[PlaylistMenuClick.this.val$tracks.size()];
                        int i2 = 0;
                        while (true) {
                            int i3 = i2;
                            if (i3 >= strArr.length) {
                                Y.list("Remove which track?", strArr, new Y.IntCb() {
                                    @Override
                                    public void on(int i4) {
                                        PlaylistMenuClick.this.val$m.pls.get(PlaylistMenuClick.this.val$name).remove(((Engine.T) PlaylistMenuClick.this.val$tracks.get(i4)).u.toString());
                                        PlaylistMenuClick.this.val$m.savePls();
                                        PlaylistMenuClick.this.val$m.pop();
                                        PlaylistMenuClick.this.val$m.push(Pl.playlistScreen(PlaylistMenuClick.this.val$name));
                                    }
                                });
                                return;
                            } else {
                                strArr[i3] = ((Engine.T) PlaylistMenuClick.this.val$tracks.get(i3)).title;
                                i2 = i3 + 1;
                            }
                        }
                    } else {
                        Y.input("Rename playlist", PlaylistMenuClick.this.val$name, new Y.StrCb() {
                            @Override
                            public void on(String str) {
                                List<String> remove = PlaylistMenuClick.this.val$m.pls.remove(PlaylistMenuClick.this.val$name);
                                LinkedHashMap linkedHashMap = new LinkedHashMap();
                                for (Map.Entry<String, List<String>> entry : PlaylistMenuClick.this.val$m.pls.entrySet()) {
                                    linkedHashMap.put(entry.getKey(), entry.getValue());
                                }
                                PlaylistMenuClick.this.val$m.pls.clear();
                                PlaylistMenuClick.this.val$m.pls.putAll(linkedHashMap);
                                PlaylistMenuClick.this.val$m.pls.put(str, remove);
                                PlaylistMenuClick.this.val$m.savePls();
                                PlaylistMenuClick.this.val$m.pop();
                                PlaylistMenuClick.this.val$m.renderLib();
                            }
                        });
                    }
                }
            });
        }
    }

    /** A single playlist screen. */
    static View playlistScreen(String str) {
        final Main M = M();
        LinearLayout col = Y.col();
        List<Engine.T> resolve = M.resolve(M.pls.get(str) == null ? new ArrayList<>() : M.pls.get(str));
        col.addView(Y.bar(str.toUpperCase(), "ic_back", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.pop();
        } }, Y.ibtn("ic_dotsv", 40, new PlaylistMenuClick(str, M, resolve))));
        col.addView(playRow(resolve));
        Ui.Panel panel = Y.panel(1, false);
        panel.addView(songList(resolve, 0, null));
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, 0, 1.0f);
        layoutParams.setMargins(dp(8.0f), 0, dp(8.0f), dp(8.0f));
        col.addView(panel, layoutParams);
        return col;
    }

    /** 7.6: compact now-playing bar for pushed screens (the shell's mini player is hidden behind them). Hidden while nothing is loaded. */
    static View nowBar() {
        final Main M = M();
        final Ui.Panel bar = new Ui.Panel(M, 0, false, 10.0f);
        LinearLayout row = Y.row();
        row.setPadding(dp(8.0f), dp(6.0f), dp(6.0f), dp(8.0f));
        final ImageView art = M.artView(40, 8.0f);
        row.addView(art);
        LinearLayout tx = Y.col();
        tx.setPadding(dp(10.0f), 0, dp(6.0f), 0);
        final TextView title = Y.line("", 14.0f, Y.INK, false);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        final TextView artist = Y.line("", 12.0f, Y.INK2, false);
        tx.addView(title);
        tx.addView(artist, Y.lp(-1, -2, 1.0f));
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1.0f));
        final ImageView play = Y.ibtn("ic_pause", 38, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            M.e.toggle();
        } });
        row.addView(play);
        ImageView next = Y.ibtn("ic_next", 38, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            M.e.next();
        } });
        ((LinearLayout.LayoutParams) next.getLayoutParams()).leftMargin = dp(6.0f);
        row.addView(next);
        bar.addView(row);
        final View prog = new View(M);
        Th.bc(prog, Y.GD);
        prog.setPivotX(0.0f);
        prog.setScaleX(0.0f);
        bar.addView(prog, new FrameLayout.LayoutParams(-1, dp(3.0f), 80));
        bar.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            M.push(Pl.player());
        } });
        final Runnable upd = new java.lang.Runnable() { @Override public void run() {
            Engine.T cur = M.e.cur();
            if (cur == null) {
                bar.setVisibility(8);
                return;
            }
            bar.setVisibility(0);
            play.setImageResource(M.rid(M.e.paused ? "ic_play" : "ic_pause"));
            title.setText(cur.title);
            artist.setText(cur.artist);
            M.setArt(art, cur, 160);
        } };
        final Runnable tk = new java.lang.Runnable() { @Override public void run() {
            long d = M.e.durMs;
            prog.setScaleX(d > 0 ? Math.max(0.0f, Math.min(1.0f, ((float) M.e.posMs) / ((float) d))) : 0.0f);
        } };
        upd.run();
        bind(bar, upd, tk, null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(8.0f), 0, dp(8.0f), dp(8.0f));
        bar.setLayoutParams(lp);
        return bar;
    }

    /** Search screen. */
    static View search() {
        final Main M = M();
        LinearLayout col = Y.col();
        col.addView(Y.bar("SEARCH", "ic_back", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.pop();
        } }, new View[0]));
        final EditText editText = new EditText(M);
        editText.setHint("songs, artists, albums, playlists");
        Th.hc(editText, -2000027798);
        Th.tc(editText, Y.LF);
        editText.setTypeface(Typeface.MONOSPACE);
        editText.setSingleLine(true);
        editText.setImeOptions(3);
        Y.lcd(editText, 10.0f);
        editText.setPadding(dp(14.0f), dp(12.0f), dp(14.0f), dp(12.0f));
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
        layoutParams.setMargins(dp(10.0f), dp(10.0f), dp(10.0f), dp(6.0f));
        col.addView(editText, layoutParams);
        final LinearLayout col2 = Y.col();
        ScrollView scrollView = new ScrollView(M);
        scrollView.setVerticalScrollBarEnabled(false);
        Ui.Panel panel = Y.panel(1, false);
        col2.setPadding(0, dp(4.0f), 0, dp(10.0f));
        scrollView.addView(col2);
        panel.addView(scrollView);
        LinearLayout.LayoutParams layoutParams2 = new LinearLayout.LayoutParams(-1, 0, 1.0f);
        layoutParams2.setMargins(dp(8.0f), 0, dp(8.0f), dp(8.0f));
        col.addView(panel, layoutParams2);
        col.addView(nowBar());
        editText.addTextChangedListener(new TextWatcher() {
            @Override
            public void afterTextChanged(Editable editable) {
                Pl.fill(col2, editable.toString().trim().toLowerCase());
            }

            @Override
            public void beforeTextChanged(CharSequence charSequence, int i, int i2, int i3) {
            }

            @Override
            public void onTextChanged(CharSequence charSequence, int i, int i2, int i3) {
            }
        });
        fill(col2, "");
        col.post(new java.lang.Runnable() { @Override public void run() {
            editText.requestFocus();
            InputMethodManagerShow.show(editText);
        } });
        return col;
    }

    /** Shows the soft keyboard for a view. */
    static class InputMethodManagerShow {
        InputMethodManagerShow() {
        }

        static void show(View view) {
            try {
                ((InputMethodManager) view.getContext().getSystemService("input_method")).showSoftInput(view, 0);
            } catch (Throwable th) {
            }
        }
    }

    /** Fills search results. */
    static void fill(LinearLayout linearLayout, String str) {
        boolean z;
        boolean z2;
        boolean z3;
        boolean z4;
        boolean z5;
        boolean z6;
        boolean z7;
        final Main M = M();
        linearLayout.removeAllViews();
        if (str.length() != 0) {
            final ArrayList arrayList = new ArrayList();
            for (Engine.T t : M.lib) {
                if (t.title.toLowerCase().contains(str) || t.artist.toLowerCase().contains(str) || t.album.toLowerCase().contains(str)) {
                    arrayList.add(t);
                }
            }
            if (arrayList.isEmpty()) {
                z = false;
            } else {
                linearLayout.addView(head("SONGS (" + arrayList.size() + ")"));
                for (int i_ = 0; i_ < Math.min(30, arrayList.size()); i_++) {
                    final int i = i_;
                    Engine.T t2 = (Engine.T) arrayList.get(i);
                    linearLayout.addView(srow(t2, t2.title, t2.artist, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                        M.play(arrayList, i);
                    } }, true));
                }
                z = true;
            }
            boolean z8 = false;
            for (final Map.Entry<String, List<Engine.T>> entry : M.artists.entrySet()) {
                if (entry.getKey().toLowerCase().contains(str)) {
                    if (z8) {
                        z7 = z8;
                    } else {
                        linearLayout.addView(head("ARTISTS"));
                        z7 = true;
                    }
                    linearLayout.addView(srow(entry.getValue().get(0), entry.getKey(), entry.getValue().size() + " tracks", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                        M.push(Pl.group((String) entry.getKey(), M.sorted((List) entry.getValue())));
                    } }, false));
                    z6 = z7;
                } else {
                    z6 = z8;
                }
                z8 = z6;
            }
            boolean z9 = false;
            for (final Map.Entry<String, List<Engine.T>> entry2 : M.albums.entrySet()) {
                if (entry2.getKey().toLowerCase().contains(str)) {
                    if (z9) {
                        z5 = z9;
                    } else {
                        linearLayout.addView(head("ALBUMS"));
                        z5 = true;
                    }
                    linearLayout.addView(srow(entry2.getValue().get(0), entry2.getKey(), entry2.getValue().get(0).artist, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                        M.push(Pl.group((String) entry2.getKey(), M.sorted((List) entry2.getValue())));
                    } }, false));
                    z4 = z5;
                } else {
                    z4 = z9;
                }
                z9 = z4;
            }
            boolean z10 = false;
            for (final String str2 : M.pls.keySet()) {
                if (str2.toLowerCase().contains(str)) {
                    if (z10) {
                        z3 = z10;
                    } else {
                        linearLayout.addView(head("PLAYLISTS"));
                        z3 = true;
                    }
                    TextView btn = Y.btn(str2 + "  (" + M.pls.get(str2).size() + ")", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                        M.push(Pl.playlistScreen(str2));
                    } });
                    btn.setGravity(8388611);
                    linearLayout.addView(btn, Y.lp(-1, -2, 4.0f));
                    z2 = z3;
                } else {
                    z2 = z10;
                }
                z10 = z2;
            }
            if (z || linearLayout.getChildCount() != 0) {
                return;
            }
            TextView t3 = Y.t("No results for “" + str + "”.", 13.0f, Y.INK2, true);
            t3.setPadding(dp(14.0f), dp(14.0f), dp(14.0f), 0);
            linearLayout.addView(t3);
            return;
        }
        TextView t4 = Y.t("Type to search your library.", 13.0f, Y.INK2, true);
        t4.setPadding(dp(14.0f), dp(14.0f), dp(14.0f), 0);
        linearLayout.addView(t4);
    }

    /** Section heading. */
    static View head(String str) {
        TextView t = Y.t(str, 12.0f, Y.LF, true);
        Y.lcd(t, 6.0f);
        t.setPadding(dp(10.0f), dp(5.0f), dp(10.0f), dp(5.0f));
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
        layoutParams.setMargins(dp(8.0f), dp(8.0f), dp(8.0f), dp(2.0f));
        t.setLayoutParams(layoutParams);
        return t;
    }

    /** Song row. */
    static View srow(final Engine.T t, String str, String str2, View.OnClickListener onClickListener, boolean z) {
        final Main M = M();
        LinearLayout row = Y.row();
        row.setPadding(dp(10.0f), dp(6.0f), dp(8.0f), dp(6.0f));
        ImageView artView = M.artView(42, 8.0f);
        M.setArt(artView, t, 160);
        row.addView(artView);
        LinearLayout col = Y.col();
        col.setPadding(dp(10.0f), 0, dp(6.0f), 0);
        TextView line = Y.line(str, 15.0f, Y.INK, false);
        line.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(line);
        col.addView(Y.line(str2, 12.0f, Y.INK2, false), Y.lp(-1, -2, 2.0f));
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1.0f));
        if (z) {
            row.addView(Y.ibtn("ic_dotsv", 34, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                M.songMenu(t);
            } }));
        }
        row.setOnClickListener(onClickListener);
        return row;
    }

    /** Queue screen. */
    static View queue() {
        final Main M = M();
        final Engine engine = M.e;
        LinearLayout col = Y.col();
        col.addView(Y.bar("QUEUE", "ic_back", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.pop();
        } }, new View[0]));
        final TextView t = Y.t("", 12.0f, Y.LF, true);
        Y.lcd(t, 8.0f);
        t.setPadding(dp(12.0f), dp(9.0f), dp(12.0f), dp(9.0f));
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
        layoutParams.setMargins(dp(8.0f), dp(8.0f), dp(8.0f), dp(6.0f));
        col.addView(t, layoutParams);
        Ui.Panel panel = Y.panel(1, false);
        panel.addView(songList(engine.list, 1, null));
        LinearLayout.LayoutParams layoutParams2 = new LinearLayout.LayoutParams(-1, 0, 1.0f);
        layoutParams2.setMargins(dp(8.0f), 0, dp(8.0f), dp(6.0f));
        col.addView(panel, layoutParams2);
        Ui.Panel panel2 = Y.panel(0, true);
        LinearLayout col2 = Y.col();
        col2.setPadding(dp(10.0f), dp(12.0f), dp(10.0f), dp(10.0f));
        final Ui.Tog[] togArr = new Ui.Tog[3];
        String[] strArr = {"Shuffle", "Repeat queue", "Repeat current"};
        int i = 0;
        while (true) {
            final int i2 = i;
            if (i2 < 3) {
                LinearLayout row = Y.row();
                row.setPadding(dp(8.0f), dp(2.0f), dp(8.0f), dp(2.0f));
                row.addView(Y.t(strArr[i2], 14.0f, Y.INK, false), new LinearLayout.LayoutParams(0, -2, 1.0f));
                togArr[i2] = new Ui.Tog(M, i2 == 0 ? engine.shuffle : engine.repeat == i2, new Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        if (i2 == 0) {
                            engine.shuffle = z;
                            M.sp.edit().putBoolean("shuf", z).apply();
                            return;
                        }
                        engine.repeat = z ? i2 : 0;
                        M.sp.edit().putInt("rep", engine.repeat).apply();
                        if (i2 == 1) {
                            togArr[2].setOn(false);
                        } else {
                            togArr[1].setOn(false);
                        }
                    }
                });
                row.addView(togArr[i2]);
                col2.addView(row);
                i = i2 + 1;
            } else {
                LinearLayout row2 = Y.row();
                row2.setPadding(0, dp(8.0f), 0, 0);
                TextView btn = Y.btn("Clear", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                    engine.clearUpcoming();
                    M.saveQueue();
                    M.redraw();
                    M.flash("UPCOMING CLEARED");
                } });
                TextView btn2 = Y.btn("Save as playlist", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                    Y.input("Save queue as playlist", "Queue " + new SimpleDateFormat("MMM d").format(new Date()), new Y.StrCb() {
                        @Override
                        public void on(String str) {
                            ArrayList arrayList = new ArrayList();
                            Iterator<Engine.T> it = engine.list.iterator();
                            while (it.hasNext()) {
                                arrayList.add(it.next().u.toString());
                            }
                            M.pls.put(str, arrayList);
                            M.savePls();
                            M.flash("QUEUE SAVED");
                            M.renderLib();
                        }
                    });
                } });
                TextView btn3 = Y.btn("Shuffle order", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                    engine.shuffleUpcoming();
                    M.saveQueue();
                    M.redraw();
                } });
                row2.addView(btn, new LinearLayout.LayoutParams(0, -2, 1.0f));
                LinearLayout.LayoutParams layoutParams3 = new LinearLayout.LayoutParams(0, -2, 1.6f);
                layoutParams3.leftMargin = dp(6.0f);
                row2.addView(btn2, layoutParams3);
                LinearLayout.LayoutParams layoutParams4 = new LinearLayout.LayoutParams(0, -2, 1.3f);
                layoutParams4.leftMargin = dp(6.0f);
                row2.addView(btn3, layoutParams4);
                col2.addView(row2);
                panel2.addView(col2);
                LinearLayout.LayoutParams layoutParams5 = new LinearLayout.LayoutParams(-1, -2);
                layoutParams5.setMargins(dp(8.0f), 0, dp(8.0f), dp(8.0f));
                col.addView(panel2, layoutParams5);
                Runnable runnable = new java.lang.Runnable() { @Override public void run() {
                    Engine.T cur = engine.cur();
                    Engine.T t2 = (engine.idx < 0 || engine.idx + 1 >= engine.list.size()) ? null : engine.list.get(engine.idx + 1);
                    t.setText((cur == null ? "NOTHING PLAYING" : "NOW  " + cur.title) + (t2 != null ? "\nNEXT " + t2.title : "") + "\n" + Math.max(0, (engine.list.size() - engine.idx) - 1) + " TRACKS REMAINING");
                } };
                runnable.run();
                bind(col, runnable, null, null);
                return col;
            }
        }
    }

    /**
     * 9.7: YouTube-style progress for the Now Playing screen. Runs once per display frame (not every 120 ms): the thumb and both
     * time labels advance continuously, ease towards the real decoder position, glide to a new position after a seek
     * (notification, lock screen, prev/next, headset), and follow the finger while scrubbing.
     */
    static final class SmoothSeek implements Runnable {
        final Main M;
        final Engine e;
        final SeekBar bar;
        TextView tNow;
        TextView tLeft;
        boolean running;
        boolean dragging;
        float disp;                 // displayed position in ms
        long lastNs;
        long lastDur = -1;
        long lastSrc;
        long holdTarget;
        long holdUntil;             // uptime ms until which the decoder position is ignored after our own seek
        boolean gliding;
        float gFrom;
        long gStartNs;
        int shownNow = -1;
        int shownLeft = -1;
        int shownBar = -1;
        static final float GLIDE_MS = 260.0f;

        SmoothSeek(Main main, Engine engine, SeekBar seekBar) {
            this.M = main;
            this.e = engine;
            this.bar = seekBar;
            this.disp = (float) engine.curPos();
            seekBar.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    SmoothSeek.this.start();
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    SmoothSeek.this.running = false;
                    v.removeCallbacks(SmoothSeek.this);
                }
            });
        }

        void labels(TextView now, TextView left) {
            this.tNow = now;
            this.tLeft = left;
            render();
        }

        void start() {
            if (!this.running) {
                this.running = true;
                this.lastNs = 0L;
                this.bar.postOnAnimation(this);
            }
        }

        void startScrub() {
            this.dragging = true;
            this.gliding = false;
            this.holdUntil = 0L;
        }

        void scrub(int ms) {
            this.disp = (float) ms;
        }

        void endScrub(int ms) {
            this.dragging = false;
            this.gliding = false;
            this.disp = (float) ms;
            this.holdTarget = ms;
            this.holdUntil = android.os.SystemClock.uptimeMillis() + 1000L;   // until the decoder has applied the seek
            this.e.seek(ms);
        }

        void render() {
            long dur = Math.max(0L, this.e.durMs);
            long pos = Math.max(0L, Math.min(dur, (long) this.disp));
            int p = (int) pos;
            if (p != this.shownBar) {
                this.shownBar = p;
                this.bar.setProgress(p, false);
            }
            int sn = (int) (pos / 1000);
            if (this.tNow != null && sn != this.shownNow) {
                this.shownNow = sn;
                this.tNow.setText(this.M.fmt(sn * 1000L));
            }
            int sl = (int) ((dur - pos) / 1000);
            if (this.tLeft != null && sl != this.shownLeft) {
                this.shownLeft = sl;
                this.tLeft.setText("-" + this.M.fmt(sl * 1000L));
            }
        }

        @Override
        public void run() {
            if (!this.running || !this.bar.isAttachedToWindow()) {
                this.running = false;
                return;
            }
            try {
                step();
            } catch (Throwable th) {
            }
            if (this.dragging || this.gliding || !this.e.paused) {
                this.bar.postOnAnimation(this);
            } else {
                this.bar.postDelayed(this, 100L);
            }
        }

        void step() {
            long now = System.nanoTime();
            float dt = this.lastNs == 0 ? 0.0f : Math.min(64.0f, (now - this.lastNs) / 1000000.0f);
            this.lastNs = now;
            long dur = this.e.durMs;
            if (dur <= 0) {
                this.disp = 0.0f;
                this.lastDur = -1L;
                render();
                return;
            }
            boolean playing = !this.e.paused;
            long src = this.e.curPos();
            if (dur != this.lastDur) {              // new track: no glide, just start from its position
                this.lastDur = dur;
                this.bar.setMax((int) dur);
                this.shownBar = -1;
                this.disp = (float) src;
                this.gliding = false;
                this.holdUntil = 0L;
            } else if (this.dragging) {
                // disp is driven by the finger
            } else if (this.holdUntil > 0 && android.os.SystemClock.uptimeMillis() < this.holdUntil
                    && Math.abs(this.e.posMs - this.holdTarget) > 1200) {
                if (playing) {
                    this.disp += dt;                // keep moving from where the finger let go
                }
            } else {
                this.holdUntil = 0L;
                if (this.gliding && Math.abs(src - this.lastSrc) > 1500) {
                    this.gFrom = this.disp;         // another seek while gliding: restart the glide from here
                    this.gStartNs = now;
                }
                float err = src - this.disp;
                if (!this.gliding && Math.abs(err) > 1500.0f) {
                    this.gliding = true;
                    this.gFrom = this.disp;
                    this.gStartNs = now;
                }
                if (this.gliding) {
                    float p = Math.min(1.0f, (now - this.gStartNs) / 1000000.0f / GLIDE_MS);
                    float q = 1.0f - p;
                    float ease = 1.0f - q * q * q;
                    this.disp = this.gFrom + (src - this.gFrom) * ease;
                    if (p >= 1.0f) {
                        this.gliding = false;
                    }
                } else if (playing) {
                    this.disp += dt;                // advance with the frame clock...
                    this.disp += (src - this.disp) * Math.min(1.0f, dt * 0.008f);   // ...and ease towards the real position
                } else {
                    this.disp += err * Math.min(1.0f, dt * 0.02f);
                    if (Math.abs(src - this.disp) < 1.0f) {
                        this.disp = (float) src;
                    }
                }
            }
            this.lastSrc = src;
            if (this.disp < 0.0f) {
                this.disp = 0.0f;
            }
            if (this.disp > dur) {
                this.disp = (float) dur;
            }
            render();
        }
    }

    /** Now Playing screen. */
    /** 10.4: paints the quality badge (colour by class, dark glass behind so it reads on any cover). */
    static void applyBadge(TextView b, Qual.Tag t) {
        if (t == null || t.kind == Qual.NONE || t.text.length() == 0) {
            if (b.getVisibility() != 8) {
                b.setVisibility(8);
            }
            return;
        }
        int col;
        switch (t.kind) {
            case Qual.LOSSY:
                col = 0xFFFFB74D;
                break;
            case Qual.CD:
                col = 0xFF69F0AE;
                break;
            case Qual.BIT24:
                col = 0xFF4DD0E1;
                break;
            case Qual.HIRES:
                col = 0xFFFFD54F;
                break;
            case Qual.DSD:
                col = 0xFFCE93D8;
                break;
            default:
                col = 0xFFCFD8DC;
        }
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(0xE6101410);
        g.setCornerRadius(dp(7.0f));
        g.setStroke(Math.max(1, dp(1.0f)), col);
        b.setBackground(g);
        b.setTextColor(col);
        boolean fresh = !t.text.contentEquals(b.getText()) || b.getVisibility() != 0;
        b.setText(t.text);
        b.setVisibility(0);
        if (fresh && Mo.on()) {
            b.setAlpha(0.0f);
            b.animate().alpha(1.0f).setDuration(Mo.d(220L)).start();
        } else {
            b.setAlpha(1.0f);
        }
    }

    static View player() {
        final Main M = M();
        final Engine engine = M.e;
        LinearLayout col = Y.col();
        col.addView(Y.bar("PLAYER", "ic_down", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.pop();
        } }, Y.ibtn("ic_queue", 40, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.push(Pl.queue());
        } })));
        LinearLayout col2 = Y.col();
        col2.setPadding(dp(10.0f), dp(8.0f), dp(10.0f), dp(10.0f));
        int min = Math.min(M.scrW - dp(60.0f), (int) (M.scrH * 0.3f));
        Ui.Panel panel = Y.panel(0, true);
        panel.setPadding(dp(14.0f), dp(14.0f), dp(14.0f), dp(14.0f));
        final ImageView artView = M.artView(0, 10.0f);
        // 10.4: quality badge in the top-right corner of the cover; the holder keeps it still while the cover grows / shrinks
        FrameLayout artHolder = new FrameLayout(M);
        artHolder.setClipChildren(false);
        artHolder.addView(artView, new FrameLayout.LayoutParams(-1, -1));
        final TextView badge = new TextView(M);
        badge.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        badge.setTextSize(11.0f);
        badge.setSingleLine(true);
        badge.setLetterSpacing(0.04f);
        badge.setPadding(dp(8.0f), dp(3.0f), dp(8.0f), dp(3.0f));
        badge.setVisibility(8);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, 8388661);
        blp.setMargins(0, dp(8.0f), dp(8.0f), 0);
        artHolder.addView(badge, blp);
        panel.addView(artHolder, new FrameLayout.LayoutParams(min, min, 17));
        col2.addView(panel, new LinearLayout.LayoutParams(-1, -2));
        Ui.Panel panel2 = Y.panel(2, false);
        LinearLayout col3 = Y.col();
        col3.setPadding(dp(12.0f), dp(10.0f), dp(12.0f), dp(10.0f));
        final TextView line = Y.line("", 17.0f, Y.LF, true);
        final TextView line2 = Y.line("", 13.0f, -6567078, true);
        final TextView line3 = Y.line("", 12.0f, -8410806, true);
        col3.addView(line);
        col3.addView(line2, Y.lp(-1, -2, 3.0f));
        col3.addView(line3, Y.lp(-1, -2, 2.0f));
        final LinearLayout fmtRow = Y.row();
        fmtRow.setGravity(16);
        col3.addView(fmtRow, Y.lp(-1, -2, 6.0f));
        panel2.addView(col3);
        col2.addView(panel2, Y.lp(-1, -2, 8.0f));
        final SeekBar seekBar = new SeekBar(M);
        Y.styleSeek(seekBar);
        final SmoothSeek smooth = new SmoothSeek(M, engine, seekBar);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            int lastSec = -1;

            @Override
            public void onProgressChanged(SeekBar seekBar2, int i, boolean z) {
                if (z) {
                    smooth.scrub(i);   // 9.7: both time labels follow the finger while scrubbing
                    int sec = (int) (((long) i * Math.max(1L, engine.durMs)) / Math.max(1, seekBar2.getMax()) / 5000L);   // one tick per 5 s of music passed
                    if (sec != lastSec) {
                        lastSec = sec;
                        Hp.tick(seekBar2);
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar2) {
                lastSec = -1;
                Hp.tap(seekBar2);
                smooth.startScrub();
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar2) {
                Hp.release(seekBar2);
                smooth.endScrub(seekBar2.getProgress());
            }
        });
        LinearLayout row = Y.row();
        row.setGravity(16);
        final TextView t = Y.t("0:00", 14.0f, Y.LF, true);
        final TextView t2 = Y.t("-0:00", 14.0f, Y.LF, true);
        Y.lcd(t, 6.0f);
        Y.lcd(t2, 6.0f);
        t.setPadding(dp(8.0f), dp(4.0f), dp(8.0f), dp(4.0f));
        t2.setPadding(dp(8.0f), dp(4.0f), dp(8.0f), dp(4.0f));
        t.setMinWidth(dp(52.0f));
        t2.setMinWidth(dp(60.0f));
        t.setGravity(17);
        t2.setGravity(17);
        row.addView(t);
        row.addView(seekBar, new LinearLayout.LayoutParams(0, -2, 1.0f));
        row.addView(t2);
        smooth.labels(t, t2);
        col2.addView(row, Y.lp(-1, -2, 6.0f));
        LinearLayout row2 = Y.row();
        row2.setGravity(17);
        ImageView ibtn = Y.ibtn("ic_prev", 58, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            engine.prev();
        } });
        final ImageView ibtn2 = Y.ibtn("ic_play", 74, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Hp.confirm(view);
            engine.toggle();
        } });
        Y.green(ibtn2, 37.0f);
        ibtn2.setPadding(dp(18.0f), dp(18.0f), dp(18.0f), dp(18.0f));
        ImageView ibtn3 = Y.ibtn("ic_next", 58, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            engine.next();
        } });
        row2.addView(ibtn);
        ((LinearLayout.LayoutParams) ibtn2.getLayoutParams()).setMargins(dp(14.0f), 0, dp(14.0f), 0);
        row2.addView(ibtn2);
        row2.addView(ibtn3);
        col2.addView(row2, Y.lp(-1, -2, 10.0f));
        LinearLayout row3 = Y.row();
        row3.setGravity(17);
        final ImageView ibtn4 = Y.ibtn("ic_shuffle", 44, null);
        final ImageView ibtn5 = Y.ibtn("ic_repeat", 44, null);
        final ImageView ibtn6 = Y.ibtn("ic_star", 44, null);
        TextView btn = Y.btn("EQ", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.push(Scr.eq());
        } });
        btn.setTypeface(Typeface.MONOSPACE, 1);
        btn.setMinWidth(dp(44.0f));
        btn.setMinHeight(dp(44.0f));
        btn.setPadding(dp(10.0f), 0, dp(10.0f), 0);
        btn.getLayoutParams().height = dp(44.0f);
        ImageView ibtn7 = Y.ibtn("ic_dotsv", 44, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            if (engine.cur() != null) {
                M.songMenu(engine.cur());
            }
        } });
        ibtn4.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            engine.shuffle = !engine.shuffle;
            M.sp.edit().putBoolean("shuf", engine.shuffle).apply();
            M.refresh();
        } });
        ibtn5.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            engine.repeat = (engine.repeat + 1) % 3;
            M.sp.edit().putInt("rep", engine.repeat).apply();
            M.refresh();
        } });
        ibtn6.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Engine.T cur = engine.cur();
            if (cur == null) {
                return;
            }
            String uri = cur.u.toString();
            if (!M.fav.remove(uri)) {
                M.fav.add(uri);
            }
            M.save("fav", M.fav);
            M.refresh();
        } });
        View[] viewArr = {ibtn4, ibtn5, btn, ibtn6, ibtn7};
        int length = viewArr.length;
        int i = 0;
        while (true) {
            int i2 = i;
            if (i2 >= length) {
                col2.addView(row3, Y.lp(-1, -2, 10.0f));
                // 10.5: lyrics from the file's metadata (hidden when the track has none)
                final LyrUi.Box lyrics = new LyrUi.Box(M, engine);
                col2.addView(lyrics.view(), Y.lp(-1, -2, 10.0f));
                col2.addView(Y.rowSlider("Software volume (bypassed in bit-perfect mode)", new String[]{"%", "0"}, 100, (int) (engine.vol * 100.0f), new Scr.SoftVolumeCb(engine, M)), Y.lp(-1, -2, 8.0f));
                final Ui.Viz viz = new Ui.Viz(M, engine);
                col2.addView(viz, Y.lp(-1, dp(66.0f), 12.0f));
                viz.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                    viz.mode = 1 - viz.mode;
                    viz.invalidate();
                } });
                Ui.Panel panel3 = Y.panel(2, false);
                LinearLayout col4 = Y.col();
                col4.setPadding(dp(12.0f), dp(10.0f), dp(12.0f), dp(10.0f));
                final TextView t3 = Y.t("", 12.0f, Y.LF, true);
                t3.setLineSpacing(0.0f, 1.15f);
                final TextView t4 = Y.t("", 11.0f, -6567078, true);
                t4.setVisibility(8);
                t4.setLineSpacing(0.0f, 1.15f);
                final TextView t5 = Y.t("▾ TECHNICAL", 11.0f, -6567078, true);
                t5.setPadding(0, dp(8.0f), 0, 0);
                t5.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                    boolean z = t4.getVisibility() == 8;
                    t4.setVisibility(z ? 0 : 8);
                    t5.setText(z ? "▴ TECHNICAL" : "▾ TECHNICAL");
                } });
                col4.addView(t3);
                col4.addView(t5);
                col4.addView(t4);
                panel3.addView(col4);
                col2.addView(panel3, Y.lp(-1, -2, 10.0f));
                Runnable runnable = new java.lang.Runnable() { @Override public void run() {
                    String str;
                    int i3 = Y.GD;
                    int i4 = Y.INK;
                    Engine.T cur = engine.cur();
                    Mo.text(line, cur == null ? "NOTHING PLAYING" : cur.title);
                    Mo.text(line2, cur == null ? "" : cur.artist);
                    Mo.text(line3, (cur == null || cur.album.length() == 0) ? "" : cur.album);
                    Mo.artPulse(artView, cur != null && !engine.paused);
                    Pl.applyBadge(badge, cur == null ? Qual.EMPTY : engine.qual);
                    lyrics.bind(cur);
                    line3.setVisibility(line3.getText().length() > 0 ? 0 : 8);
                    if (cur != null) {
                        M.setArt(artView, cur, 800);
                    }
                    ibtn2.setImageResource(M.rid(engine.paused ? "ic_play" : "ic_pause"));
                    Th.cf(ibtn4, engine.shuffle ? -13731300 : -15783414);
                    ibtn5.setImageResource(M.rid(engine.repeat == 2 ? "ic_repeat1" : "ic_repeat"));
                    ImageView imageView = ibtn5;
                    if (engine.repeat <= 0) {
                        i3 = -15783414;
                    }
                    Th.cf(imageView, i3);
                    ImageView imageView2 = ibtn6;
                    if (cur != null && M.fav.contains(cur.u.toString())) {
                        i4 = -24576;
                    }
                    Th.cf(imageView2, i4);
                    // 7.7: DXD badge + container/format line for WAV-family files
                    fmtRow.removeAllViews();
                    Wav wv = cur != null ? cur.wav : null;
                    if (wv != null) {
                        if (cur.dxd && Dxd.badgeOn()) {
                            fmtRow.addView(Dxd.badge(cur.rate));
                        }
                        TextView ft = Y.t(Dxd.describe(wv), 11.0f, -8410806, true);
                        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, -2, 1.0f);
                        flp.leftMargin = (cur.dxd && Dxd.badgeOn()) ? dp(8.0f) : 0;
                        fmtRow.addView(ft, flp);
                    }
                    TextView textView = t3;
                    if (engine.path.length() == 0) {
                        str = "OUTPUT: idle";
                    } else {
                        str = engine.path.replace("\n→", "\n→") + "\nBIT-PERFECT: " + (engine.bpNote.length() > 0 ? engine.bpNote : "n/a") + "\nDSP: " + engine.proc();
                    }
                    textView.setText(str);
                    t4.setText("QUEUE   " + (engine.idx + 1) + " / " + engine.list.size() + "\nOUT RATE " + engine.rate() + " Hz\nUNDERRUNS " + engine.underruns() + "\nDSP TIME  " + String.format("%.2f", Float.valueOf(engine.dspMs)) + " ms / buffer\nREPEAT " + new String[]{"off", "queue", "track"}[engine.repeat] + "   SHUFFLE " + (engine.shuffle ? "on" : "off"));
                } };
                runnable.run();
                bind(col, runnable, null, null);
                col.addView(Y.scroll(col2), new LinearLayout.LayoutParams(-1, 0, 1.0f));
                return col;
            }
            View view = viewArr[i2];
            LinearLayout.LayoutParams layoutParams = view.getLayoutParams() instanceof LinearLayout.LayoutParams ? (LinearLayout.LayoutParams) view.getLayoutParams() : new LinearLayout.LayoutParams(-2, -2);
            layoutParams.setMargins(dp(5.0f), 0, dp(5.0f), 0);
            view.setLayoutParams(layoutParams);
            row3.addView(view);
            i = i2 + 1;
        }
    }

    /** Home screen. */
    /** 18.6: the AMP360 switch and style on the Home screen. */
    static View amp360Card(final Main M, final Engine engine) {
        Ui.Panel panel = Y.panel(3, true);
        LinearLayout col = Y.col();
        col.setPadding(dp(10.0f), dp(12.0f), dp(10.0f), dp(12.0f));
        LinearLayout head = Y.row();
        head.setGravity(16);
        head.addView(Y.t("AMP360 SPATIAL", 14.0f, Y.LF, true), new LinearLayout.LayoutParams(0, -2, 1.0f));
        final TextView state = Y.t(Amp360.on ? "ON " : "OFF ", 11.0f, Y.LF, true);
        head.addView(state);
        head.addView(new Ui.Tog(M, Amp360.on, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                state.setText(z ? "ON " : "OFF ");
                Amp360.set(z, Amp360.preset);
                if (z && !Nat.ok) {
                    M.flash("AMP360 NEEDS THE NATIVE ENGINE");
                } else if (z && engine.bp) {
                    M.flash("TURN BIT-PERFECT OFF TO HEAR AMP360");
                }
            }
        }));
        col.addView(head);
        // the header opens and closes the section; everything else goes into the body
        final View title = head.getChildAt(0);
        final LinearLayout outer = col;
        col = Y.col();
        final LinearLayout body = col;
        final Runnable fold = new Runnable() { @Override public void run() {
            boolean open = M.sp.getBoolean("a360_open", false);
            body.setVisibility(open ? android.view.View.VISIBLE : android.view.View.GONE);
            ((TextView) title).setText(open ? "AMP360 SPATIAL  \u25BE" : "AMP360 SPATIAL  \u25B8");
        } };
        head.setMinimumHeight(dp(40.0f));
        head.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            M.sp.edit().putBoolean("a360_open", !M.sp.getBoolean("a360_open", false)).apply();
            fold.run();
        } });
        fold.run();
        outer.addView(body);
        HeadTracker.watch(M);
        col.addView(Y.seg(Amp360.PRESETS, Amp360.preset, new Y.IntCb() {
            @Override
            public void on(int i) {
                Amp360.set(Amp360.on, i);
            }
        }), Y.lp(-1, -2, 8.0f));
        LinearLayout hrtf = Y.row();
        hrtf.addView(Y.btn("Load HRTF (.sofa)", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            android.content.Intent pick = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            pick.setType("*/*");
            M.startActivityForResult(pick, 11);
        } }));
        TextView builtin = Y.btn("Built-in", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            Amp360.setSofa(null);
        } });
        hrtf.addView(builtin);
        ((LinearLayout.LayoutParams) builtin.getLayoutParams()).leftMargin = dp(8.0f);
        col.addView(hrtf, Y.lp(-1, -2, 8.0f));
        final TextView[] o = new TextView[5];
        final Runnable names = new Runnable() { @Override public void run() {
            o[0].setText("Distance: " + Amp360.DISTANCES[Amp360.distance]);
            o[1].setText("Room: " + Amp360.ROOMS[Amp360.room]);
            o[2].setText("Head: " + (Amp360.headTrack ? "On" : "Off"));
            o[4].setText("Objects: " + (Amp360.fullObjects ? "Full" : "Live"));
        } };
        for (int k = 0; k < 5; k++) {
            final int which = k;
            o[k] = Y.btn(k == 3 ? "Recentre" : "", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
                if (which == 3) {
                    HeadTracker.recentre();
                    return;
                }
                Amp360.options(which == 0 ? (Amp360.distance + 1) % 3 : Amp360.distance, which == 1 ? (Amp360.room + 1) % 3 : Amp360.room,
                        which == 2 ? !Amp360.headTrack : Amp360.headTrack, which == 4 ? !Amp360.fullObjects : Amp360.fullObjects);
                names.run();
            } });
        }
        names.run();
        int[][] rows = {{0, 1}, {2, 3}, {4}};
        final View[] headRow = new View[1];
        for (int[] ids : rows) {
            LinearLayout line = Y.row();
            for (int k = 0; k < ids.length; k++) {
                line.addView(o[ids[k]]);
                if (k > 0) ((LinearLayout.LayoutParams) o[ids[k]].getLayoutParams()).leftMargin = dp(8.0f);
            }
            col.addView(line, Y.lp(-1, -2, 6.0f));
            if (ids[0] == 2) {
                headRow[0] = line;
                line.setVisibility(android.view.View.GONE);
            }
        }
        final TextView info = Y.line("", 11.0f, -6567078, true);
        col.addView(info, Y.lp(-1, -2, 6.0f));
        final TextView detail = Y.t("", 11.0f, Y.LF, false);
        detail.setTypeface(android.graphics.Typeface.MONOSPACE);
        col.addView(detail, Y.lp(-1, -2, 4.0f));
        M.ticks.add(new java.lang.Runnable() { @Override public void run() {
            String s = !Amp360.on ? "For headphones / IEMs" : engine.bp ? "Bypassed: bit-perfect is on" : Amp360.source.length() > 0 ? Amp360.source : "Ready";
            if (!s.contentEquals(info.getText())) {
                info.setText(s);
            }
            StringBuilder d = new StringBuilder("HRTF: ").append(Amp360.hrtfState);
            int tracker = HeadTracker.available() ? android.view.View.VISIBLE : android.view.View.GONE;
            if (headRow[0].getVisibility() != tracker) {
                headRow[0].setVisibility(tracker);
            }
            if (Amp360.note.length() > 0) {
                d.append("\nObjects not used: ").append(Amp360.note);
            }
            float[] l = Amp360.levels;
            if (l != null) {   // virtual speaker feeds of the renderer
                String[] n = {"L  ", "R  ", "C  ", "Lss", "Rss", "Lrs", "Rrs", "Ltf", "Rtf", "Ltr", "Rtr", "LFE"};
                for (int c = 0; c < l.length; c++) {
                    int bars = (int) Math.max(0, Math.min(20, (20 * Math.log10(l[c] + 1e-9) + 60) / 3));
                    d.append('\n').append(n[c]).append(' ');
                    for (int k = 0; k < bars; k++) {
                        d.append('|');
                    }
                }
            }
            d.append(Amp360.logText());
            if (!d.toString().contentEquals(detail.getText())) {
                detail.setText(d);
            }
        } });
        panel.addView(outer);
        return panel;
    }

    static View home() {
        final Main M = M();
        final Engine engine = M.e;
        LinearLayout col = Y.col();
        col.addView(Y.bar("AMP.C", null, null, Y.ibtn("ic_search", 40, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.push(Pl.search());
        } })));
        LinearLayout col2 = Y.col();
        col2.setPadding(dp(10.0f), dp(8.0f), dp(10.0f), dp(10.0f));
        Ui.Panel panel = Y.panel(2, true);
        LinearLayout row = Y.row();
        row.setPadding(dp(14.0f), dp(14.0f), dp(14.0f), dp(10.0f));
        final ImageView artView = M.artView(64, 8.0f);
        row.addView(artView);
        LinearLayout col3 = Y.col();
        col3.setPadding(dp(12.0f), 0, dp(8.0f), 0);
        final TextView line = Y.line("NOTHING PLAYING", 16.0f, Y.LF, true);
        final TextView line2 = Y.line("", 12.0f, -6567078, true);
        final TextView line3 = Y.line("", 11.0f, -8410806, true);
        col3.addView(line);
        col3.addView(line2, Y.lp(-1, -2, 3.0f));
        col3.addView(line3, Y.lp(-1, -2, 2.0f));
        row.addView(col3, new LinearLayout.LayoutParams(0, -2, 1.0f));
        final TextView t = Y.t("00:00", 22.0f, Y.LF, true);
        row.addView(t);
        LinearLayout col4 = Y.col();
        col4.addView(row);
        View viz = new Ui.Viz(M, engine);
        LinearLayout.LayoutParams lp = Y.lp(-1, dp(52.0f), 0.0f);
        lp.setMargins(dp(14.0f), 0, dp(14.0f), dp(12.0f));
        col4.addView(viz, lp);
        panel.addView(col4);
        panel.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            M.push(Pl.player());
        } });
        col2.addView(panel);
        Ui.Panel panel2 = Y.panel(0, true);
        LinearLayout row2 = Y.row();
        row2.setGravity(17);
        row2.setPadding(dp(10.0f), dp(10.0f), dp(10.0f), dp(10.0f));
        ImageView ibtn = Y.ibtn("ic_prev", 48, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            engine.prev();
        } });
        final ImageView ibtn2 = Y.ibtn("ic_play", 60, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            engine.toggle();
        } });
        Y.green(ibtn2, 30.0f);
        ibtn2.setPadding(dp(14.0f), dp(14.0f), dp(14.0f), dp(14.0f));
        ImageView ibtn3 = Y.ibtn("ic_next", 48, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            engine.next();
        } });
        final ImageView ibtn4 = Y.ibtn("ic_shuffle", 40, null);
        final ImageView ibtn5 = Y.ibtn("ic_repeat", 40, null);
        ibtn4.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            engine.shuffle = !engine.shuffle;
            M.sp.edit().putBoolean("shuf", engine.shuffle).apply();
            M.refresh();
        } });
        ibtn5.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            engine.repeat = (engine.repeat + 1) % 3;
            M.sp.edit().putInt("rep", engine.repeat).apply();
            M.refresh();
        } });
        View[] viewArr = {ibtn4, ibtn, ibtn2, ibtn3, ibtn5, Y.ibtn("ic_queue", 40, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                M.push(Pl.queue());
            } })};
        int length = viewArr.length;
        int i = 0;
        while (true) {
            int i2 = i;
            if (i2 >= length) {
                break;
            }
            View view = viewArr[i2];
            ((LinearLayout.LayoutParams) view.getLayoutParams()).setMargins(dp(4.0f), 0, dp(4.0f), 0);
            row2.addView(view);
            i = i2 + 1;
        }
        panel2.addView(row2);
        col2.addView(panel2, Y.lp(-1, -2, 8.0f));
        Ui.Panel panel3 = Y.panel(3, true);
        LinearLayout col5 = Y.col();
        col5.setPadding(dp(10.0f), dp(12.0f), dp(10.0f), dp(10.0f));
        LinearLayout row3 = Y.row();
        row3.setGravity(16);
        row3.addView(Y.t("EQUALIZER", 12.0f, Y.LF, true), new LinearLayout.LayoutParams(0, -2, 1.0f));
        final TextView eqState = Y.t(engine.eqOn ? "ON " : "OFF ", 11.0f, Y.LF, true);
        row3.addView(eqState);
        final Ui.Tog homeTog = new Ui.Tog(M, engine.eqOn, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                eqState.setText(z ? "ON " : "OFF ");
                engine.eqOn = z;
                M.sp.edit().putBoolean("eqOn", z).apply();
                engine.eqVer++;
                Scr.eqChanged();
            }
        });
        row3.addView(homeTog);
        TextView btn = Y.btn("Presets", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view2) {
            M.push(Scr.eq());
        } });
        ((LinearLayout.LayoutParams) btn.getLayoutParams()).leftMargin = dp(8.0f);
        row3.addView(btn);
        col5.addView(row3);
        LinearLayout row4 = Y.row();
        String[] strArr = {"31", "62", "125", "250", "500", "1K", "2K", "4K", "8K", "16K"};
        final Ui.VSlider[] vSliderArr = new Ui.VSlider[10];
        final TextView[] eqPreset = {Y.t("PRESET: " + M.sp.getString("eqn", "Custom"), 11.0f, Y.LF, true)};
        for (int i3_ = 0; i3_ < 10; i3_++) {
            final int i3 = i3_;
            LinearLayout col6 = Y.col();
            col6.setGravity(1);
            vSliderArr[i3] = new Ui.VSlider(M);
            vSliderArr[i3].set(engine.eq[i3]);
            vSliderArr[i3].cb = new Ui.VSlider.Cb() {
                @Override
                public void v(float f, boolean z) {
                    if (z) {
                        engine.eq[i3] = f;
                        engine.eqVer++;
                        Scr.saveEq();
                        M.sp.edit().putString("eqn", "Custom").apply();   // 10.9: a hand-moved slider is no longer the loaded preset
                        eqPreset[0].setText("PRESET: Custom");
                    }
                }
            };
            col6.addView(vSliderArr[i3], new LinearLayout.LayoutParams(-1, dp(104.0f)));
            col6.addView(Y.t(strArr[i3], 9.0f, Y.LF, true), Y.lp(-2, -2, 2.0f));
            row4.addView(col6, new LinearLayout.LayoutParams(0, -2, 1.0f));
        }
        col5.addView(row4, Y.lp(-1, -2, 6.0f));
        // 10.9: preset name + Reset (the Home equalizer had no reset, and preset changes made in the Presets screen never reached these sliders)
        LinearLayout row5 = Y.row();
        row5.setGravity(16);
        eqPreset[0].setPadding(dp(10.0f), dp(7.0f), dp(10.0f), dp(7.0f));
        Y.lcd(eqPreset[0], 6.0f);
        row5.addView(eqPreset[0], new LinearLayout.LayoutParams(0, -2, 1.0f));
        TextView resetBtn = Y.btn("Reset", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view2) {
            Scr.eqReset();
            M.flash("EQUALIZER RESET TO FLAT");
        } });
        ((LinearLayout.LayoutParams) resetBtn.getLayoutParams()).leftMargin = dp(8.0f);
        row5.addView(resetBtn);
        col5.addView(row5, Y.lp(-1, -2, 8.0f));
        // 11.9: Parametric EQ switch on Home, so it no longer needs a trip through DSP
        LinearLayout peqRow = Y.row();
        peqRow.setGravity(16);
        peqRow.addView(Y.t("PARAMETRIC EQ", 12.0f, Y.LF, true), new LinearLayout.LayoutParams(0, -2, 1.0f));
        final TextView peqState = Y.t(Px.on ? "ON " : "OFF ", 11.0f, Y.LF, true);
        peqRow.addView(peqState);
        final Ui.Tog peqTog = new Ui.Tog(M, Px.on, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                peqState.setText(z ? "ON " : "OFF ");
                new Px.Sw(0).on(z);
            }
        });
        peqRow.addView(peqTog);
        TextView peqEdit = Y.btn("Edit", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view2) {
            M.push(Peq.screen());
        } });
        ((LinearLayout.LayoutParams) peqEdit.getLayoutParams()).leftMargin = dp(8.0f);
        peqRow.addView(peqEdit);
        col5.addView(peqRow, Y.lp(-1, -2, 10.0f));
        // 12.5: Bluetooth shortcut, shown only while a Bluetooth output is connected
        final TextView btBtn = Y.btn("Bluetooth", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view2) {
            M.push(BtUi.screen());
        } });
        btBtn.setSingleLine(true);
        btBtn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btBtn.setVisibility(android.view.View.GONE);
        col5.addView(btBtn, Y.lp(-1, -2, 8.0f));
        M.ticks.add(new java.lang.Runnable() { @Override public void run() {
            int vis = Bt.connected() ? android.view.View.VISIBLE : android.view.View.GONE;
            if (btBtn.getVisibility() != vis) {
                btBtn.setVisibility(vis);
            }
            if (Bt.connected()) {
                String s = Bt.name() + (Bt.codecName().length() > 0 ? " · " + Bt.codecName() : "") + "  ›";
                if (!s.contentEquals(btBtn.getText())) {
                    btBtn.setText(s);
                }
            }
        } });
        // keeps the switch right when Parametric EQ is changed on its own screen or by loading a profile
        final boolean[] peqShown = {Px.on};
        M.ticks.add(new java.lang.Runnable() { @Override public void run() {
            if (peqShown[0] != Px.on) {
                peqShown[0] = Px.on;
                peqTog.setOn(Px.on);
                peqState.setText(Px.on ? "ON " : "OFF ");
            }
        } });
        panel3.addView(col5);
        col2.addView(panel3, Y.lp(-1, -2, 8.0f));
        col2.addView(amp360Card(M, engine), Y.lp(-1, -2, 8.0f));
        Scr.eqBind(col, new java.lang.Runnable() { @Override public void run() {
            for (int i7 = 0; i7 < 10; i7++) {
                vSliderArr[i7].set(engine.eq[i7]);
            }
            homeTog.setOn(engine.eqOn);
            eqState.setText(engine.eqOn ? "ON " : "OFF ");
            eqPreset[0].setText("PRESET: " + M.sp.getString("eqn", "Custom"));
        } });
        Ui.Panel panel4 = Y.panel(1, false);
        LinearLayout col7 = Y.col();
        String[][] strArr2 = {new String[]{"Library", "All songs"}, new String[]{"Playlists", ""}, new String[]{"Artists", ""}, new String[]{"Albums", ""}, new String[]{"Recently Added", "Newest first"}, new String[]{"Recently Played", "From your history"}, new String[]{"Favourites", "Starred tracks"}, new String[]{"Queue", "Up next, reorder, save"}};
        for (int i4_ = 0; i4_ < strArr2.length; i4_++) {
            final int i4 = i4_;
            if (i4 > 0) {
                col7.addView(Y.divider());
            }
            col7.addView(Y.rowNav(strArr2[i4][0], strArr2[i4][1].length() > 0 ? strArr2[i4][1] : null, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view2) {
                if (i4 != 0) {
                    if (i4 == 1) {
                        Main.libMode = 3;
                        M.show(1);
                        M.renderLib();
                        return;
                    }
                    if (i4 == 2) {
                        Main.libMode = 2;
                        M.show(1);
                        M.renderLib();
                        return;
                    }
                    if (i4 != 3) {
                        if (i4 == 4) {
                            ArrayList arrayList = new ArrayList(M.lib);
                            Collections.sort(arrayList, new Comparator<Engine.T>() {
                                @Override
                                public int compare(Engine.T t2, Engine.T t3) {
                                    return Long.compare(t3.added, t2.added);
                                }
                            });
                            M.push(Pl.group("Recently Added", arrayList.subList(0, Math.min(50, arrayList.size()))));
                            return;
                        } else if (i4 == 5) {
                            M.push(Pl.group("Recently Played", M.resolve(M.recent)));
                            return;
                        } else if (i4 == 6) {
                            M.push(Pl.group("Favourites", M.resolve(M.fav)));
                            return;
                        } else {
                            M.push(Pl.queue());
                            return;
                        }
                    }
                    Main.libMode = 1;
                    M.show(1);
                    M.renderLib();
                    return;
                }
                Main.libMode = 0;
                M.show(1);
                M.renderLib();
            } }));
        }
        panel4.addView(col7);
        col2.addView(panel4, Y.lp(-1, -2, 8.0f));
        Runnable runnable = new java.lang.Runnable() { @Override public void run() {
            int i5 = Y.GD;
            Engine.T cur = engine.cur();
            line.setText(cur == null ? "NOTHING PLAYING" : cur.title);
            line2.setText(cur == null ? "Pick a song from Library" : cur.artist);
            line3.setText(cur == null ? "" : cur.album);
            if (cur != null) {
                M.setArt(artView, cur, 160);
            } else {
                artView.setImageResource(M.rid("ic_lib"));
                Th.cf(artView, Y.INK2);
            }
            ibtn2.setImageResource(M.rid(engine.paused ? "ic_play" : "ic_pause"));
            Th.cf(ibtn4, engine.shuffle ? -13731300 : -15783414);
            ibtn5.setImageResource(M.rid(engine.repeat == 2 ? "ic_repeat1" : "ic_repeat"));
            ImageView imageView = ibtn5;
            if (engine.repeat <= 0) {
                i5 = -15783414;
            }
            Th.cf(imageView, i5);
            for (int i6 = 0; i6 < 10; i6++) {
                vSliderArr[i6].set(engine.eq[i6]);
            }
        } };
        Runnable runnable2 = new java.lang.Runnable() { @Override public void run() {
            int i5 = (int) (engine.posMs / 1000);
            t.setText(String.format("%02d:%02d", Integer.valueOf(i5 / 60), Integer.valueOf(i5 % 60)));
        } };
        runnable.run();
        bind(col, runnable, runnable2, null);
        col.addView(Y.scroll(col2), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        return col;
    }
}
