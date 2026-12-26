package com.aura.player;

import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 12.7: the Stream tab. TIDAL search and playlists through the official API with the user's own login. 13.5: playing a
 * song keeps you in AMP.C: the TIDAL app plays it in the background and AMP.C shows its own player screen ({@link SPlayer}).
 */
final class StreamUi {
    private static final int MAIN = 0, RESULTS = 1, LIST = 2, TRACK = 3, PICK = 4;
    private static LinearLayout body;
    private static int mode, back;
    private static String query = "", message = "", loaded = null;
    private static boolean busy;
    private static int source;   // 0 TIDAL, 1 Open Source
    private static int request;
    private static List<TidalJson.Item> playlists = new ArrayList<>(), rows = new ArrayList<>();
    private static TidalJson.Item list, track;

    private interface Job {
        void run() throws Exception;
    }

    static View page() {
        final Main m = Main.I;
        LinearLayout col = Y.col();
        col.addView(Y.bar("STREAM", null, null, new View[0]));
        // 13.0: one tab per source, TIDAL (official login) and Open Source (add-ons)
        col.addView(Y.seg(new String[]{"TIDAL", "Add-ons"}, source, new Y.IntCb() {
            @Override
            public void on(int i) {
                source = i;
                render();
            }
        }), Y.lp(-1, -2, 8.0f));
        body = Y.col();
        body.setPadding(Y.dp(12.0f), Y.dp(8.0f), Y.dp(12.0f), Y.dp(12.0f));
        col.addView(Y.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1.0f));
        loaded = null;
        mode = MAIN;
        render();
        final boolean[] was = {Tidal.loggedIn(m)};
        final String[] status = {Tidal.status};
        m.ticks.add(new java.lang.Runnable() {
            @Override
            public void run() {
                if (Main.tab != 3) {
                    return;
                }
                if (source == 1) {
                    OpenSourceUi.tick();
                    return;
                }
                boolean in = Tidal.loggedIn(m);
                if (in != was[0] || !status[0].equals(Tidal.status)) {
                    was[0] = in;
                    status[0] = Tidal.status;
                    mode = MAIN;
                    loaded = null;
                    message = "";
                    render();
                }
                if (in && loaded == null && !busy) {
                    loadPlaylists();
                }
            }
        });
        return col;
    }

    /** 14.7: Back steps up inside the Stream tab (add-on page -> add-on list, results -> search) before the app switches tabs. */
    static boolean back() {
        if (source == 1) {
            return OpenSourceUi.back();
        }
        if (mode != MAIN) {
            mode = MAIN;
            message = "";
            render();
            return true;
        }
        return false;
    }

    /** Runs a network job off the UI thread; only the newest request may repaint. */
    private static void work(final Job job) {
        final int id = ++request;
        busy = true;
        message = "";
        render();
        final Main m = Main.I;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = "";
                try {
                    job.run();
                } catch (Exception e) {
                    error = e.getMessage() == null ? "Network error" : e.getMessage();
                }
                final String shown = error;
                m.h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (id == request) {
                            busy = false;
                            message = shown;
                            render();
                        }
                    }
                });
            }
        }, "aura-stream").start();
    }

    private static String country() {
        String c = Tidal.country(Main.I);
        return c.length() == 2 ? c : "US";
    }

    private static void loadPlaylists() {
        loaded = "";
        work(new Job() {
            @Override
            public void run() throws Exception {
                playlists = TidalJson.playlists(Tidal.api(Main.I, "/playlists?filter%5Bowners.id%5D=me&countryCode=" + country(), null));
            }
        });
    }

    private static void search(String q) {
        query = q;
        mode = RESULTS;
        rows = new ArrayList<>();
        work(new Job() {
            @Override
            public void run() throws Exception {
                rows = TidalJson.search(Tidal.api(Main.I, "/searchResults?filter%5Bquery%5D=" + TidalPkce.enc(query)
                        + "&countryCode=" + country() + "&include=tracks,tracks.artists", null));
            }
        });
    }

    private static void openList(final TidalJson.Item p) {
        list = p;
        mode = LIST;
        rows = new ArrayList<>();
        work(new Job() {
            @Override
            public void run() throws Exception {
                List<TidalJson.Item> all = new ArrayList<>();
                String path = "/playlists/" + Uri.encode(p.id) + "/relationships/items?countryCode=" + country()
                        + "&include=items,items.artists";
                for (int page = 0; page < 5 && path.startsWith("/"); page++) {
                    JSONObject d = Tidal.api(Main.I, path, null);
                    all.addAll(TidalJson.playlistItems(d));
                    path = TidalJson.next(d);
                }
                rows = all;
            }
        });
    }

    private static void create(final String name) {
        work(new Job() {
            @Override
            public void run() throws Exception {
                JSONObject body = new JSONObject().put("data", new JSONObject().put("type", "playlists")
                        .put("attributes", new JSONObject().put("name", name).put("accessType", "UNLISTED")));
                Tidal.api(Main.I, "/playlists?countryCode=" + country(), body.toString());
                playlists = TidalJson.playlists(Tidal.api(Main.I, "/playlists?filter%5Bowners.id%5D=me&countryCode=" + country(), null));
            }
        });
    }

    private static void add(final TidalJson.Item p) {
        final TidalJson.Item t = track;
        mode = back;
        work(new Job() {
            @Override
            public void run() throws Exception {
                JSONObject body = new JSONObject().put("data", new JSONArray().put(new JSONObject().put("type", "tracks").put("id", t.id)));
                Tidal.api(Main.I, "/playlists/" + Uri.encode(p.id) + "/relationships/items?countryCode=" + country(), body.toString());
                loaded = null;   // track counts changed
                Main.I.h.post(new Runnable() {
                    @Override
                    public void run() {
                        Main.I.flash("Saved to " + p.title);
                    }
                });
            }
        });
    }

    private static View nav(String title, String sub, final Runnable r) {
        return Y.rowNav(title, sub, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                r.run();
            }
        });
    }

    private static View go(String title, String sub, final int to) {
        return nav(title, sub, new Runnable() {
            @Override
            public void run() {
                mode = to;
                message = "";
                render();
            }
        });
    }

    private static View askSearch() {
        return nav("Search TIDAL", query.length() > 0 ? "Last: " + query : "Songs and artists", new Runnable() {
            @Override
            public void run() {
                Y.input("Search TIDAL", "", new Y.StrCb() {
                    @Override
                    public void on(String s) {
                        search(s);
                    }
                });
            }
        });
    }

    private static View askCreate() {
        return nav("New playlist", "Created in your TIDAL account", new Runnable() {
            @Override
            public void run() {
                Y.input("New playlist name", "", new Y.StrCb() {
                    @Override
                    public void on(String s) {
                        create(s);
                    }
                });
            }
        });
    }

    private static List<View> trackRows(final int from) {
        List<View> l = new ArrayList<>();
        for (final TidalJson.Item t : rows) {
            l.add(nav(t.title, t.sub.length() > 0 ? t.sub : "TIDAL", new Runnable() {
                @Override
                public void run() {
                    track = t;
                    back = from;
                    mode = TRACK;
                    message = "";
                    render();
                }
            }));
        }
        if (l.isEmpty()) {
            l.add(Lab.note(busy ? "Loading..." : "No songs here."));
        }
        return l;
    }

    private static void card(String title, List<View> views) {
        Lab.card(body, title, views.toArray(new View[0]));
    }

    private static void render() {
        if (body == null || Main.I == null) {
            return;
        }
        if (source == 1) {
            OpenSourceUi.render(body);
            return;
        }
        body.removeAllViews();
        if (!Tidal.loggedIn(Main.I)) {
            Lab.card(body, "TIDAL",
                    nav("Log in with TIDAL", "Opens TIDAL’s own login page", new Runnable() {
                        @Override
                        public void run() {
                            Tidal.login(Main.I);
                        }
                    }),
                    Lab.note((Tidal.status.length() > 0 ? Tidal.status + ".\n" : "") + "Use your own TIDAL account."));
            about();
            return;
        }
        if (message.length() > 0 || busy) {
            Lab.card(body, "STATUS", Lab.note(busy ? "Loading..." : message));
        }
        List<View> v = new ArrayList<>();
        if (TidalCtl.connected() && TidalCtl.has()) {
            Lab.card(body, "NOW PLAYING", nav(TidalCtl.title(), TidalCtl.artist().length() > 0 ? TidalCtl.artist() : "TIDAL", new Runnable() {
                @Override
                public void run() {
                    Main.I.push(SPlayer.player(SPlayer.TIDAL));
                }
            }));
        }
        if (mode == MAIN) {
            card("TIDAL", java.util.Arrays.asList(askSearch(), askCreate()));
            for (final TidalJson.Item p : playlists) {
                v.add(nav(p.title, p.sub, new Runnable() {
                    @Override
                    public void run() {
                        openList(p);
                    }
                }));
            }
            if (v.isEmpty()) {
                v.add(Lab.note(busy ? "Loading..." : "No playlists yet."));
            }
            v.add(nav("Refresh", "Reload your playlists", new Runnable() {
                @Override
                public void run() {
                    loadPlaylists();
                }
            }));
            card("YOUR PLAYLISTS", v);
        } else if (mode == RESULTS) {
            card("SEARCH", java.util.Arrays.asList(go("‹ Back", "To your playlists", MAIN), askSearch()));
            card("RESULTS", trackRows(RESULTS));
        } else if (mode == LIST) {
            card("PLAYLIST", java.util.Arrays.asList(go("‹ Back", "To your playlists", MAIN),
                    nav("▶ Play", list.title, new Runnable() {
                        @Override
                        public void run() {
                            SPlayer.playTidalPlaylist(list.id, list.title);
                        }
                    })));
            card("SONGS", trackRows(LIST));
        } else if (mode == TRACK) {
            Lab.card(body, "SONG", go("‹ Back", "To the list", back),
                    Y.rowInfo("Title", track.title),
                    Y.rowInfo("Artist", track.sub.length() > 0 ? track.sub : "-"),
                    nav("▶ Play", "Full song with your subscription, here in AMP.C", new Runnable() {
                        @Override
                        public void run() {
                            SPlayer.playTidalSong(track.id, track.title, track.sub);
                        }
                    }),
                    go("Add to playlist", "Save it in your TIDAL account", PICK));
        } else {
            v.add(go("‹ Back", track.title, TRACK));
            v.add(askCreate());
            for (final TidalJson.Item p : playlists) {
                v.add(nav(p.title, p.sub, new Runnable() {
                    @Override
                    public void run() {
                        add(p);
                    }
                }));
            }
            card("ADD TO PLAYLIST", v);
        }
        about();
    }

    /** What TIDAL playback can and cannot do; kept under the controls. */
    private static void about() {
        Lab.card(body, "ABOUT TIDAL PLAYBACK", Lab.note("Online songs are played by the TIDAL app in the background and controlled from AMP.C’s own stream player, separate from your library player. AMP.C’s EQ, Parametric EQ and DSP do not apply to them. TIDAL must be installed and signed in."));
    }
}
