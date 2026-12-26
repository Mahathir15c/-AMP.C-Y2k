package com.aura.player;

import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/**
 * Stream > Add-ons (13.6: the universal add-on host). Add-ons of any installed protocol adapter, repositories, discovery,
 * playlists, unified search and playback through the stream Player screen.
 * Built from the shared themed rows, so every theme styles it like the rest of AMP.C.
 */
final class OpenSourceUi {
    private static final int MAIN = 0, PREVIEW = 1, ADDON = 2, RESULTS = 3, TRACK = 4, REMOVE = 5, REPOS = 6, REPO = 7, PLAYLISTS = 8, LOG = 9;

    private interface Job {
        void run() throws Exception;
    }

    private static LinearLayout body;
    private static int mode, request, seenVersion = -1;
    private static String message = "", query = "", current = "";
    private static boolean busy;
    private static AddonHub.Preview preview;
    private static List<AddonHub.Hit> hits = new ArrayList<>();
    private static AddonHub.Hit hit;
    private static int resultsBack = MAIN;
    private static List<AddonRepo.Entry> repoEntries = new ArrayList<>();
    private static List<AddonJson.Playlist> playlistList = new ArrayList<>();
    private static String repoName = "";
    private static TextView timeView;
    private static int lastMode = -1;
    private static LinearLayout miniHost;
    private static TextView miniTime;
    private static View miniDone, miniRest;
    private static String shownError = "";
    /** 14.0: the source chosen next to the search bar: an add-on's address, or "" for all enabled add-ons. */
    private static String source = "";

    /** 14.7: repaint from outside (after the Google sign-in page closes). */
    static void refresh() {
        if (Main.I != null) {
            Main.I.h.post(new Runnable() {
                @Override
                public void run() {
                    paint();
                }
            });
        }
    }

    /** 14.7: Back goes one step up inside Add-ons (add-on page -> list) instead of leaving the Stream tab. Returns true when it handled the press. */
    static boolean back() {
        if (mode == MAIN) {
            return false;
        }
        int to = MAIN;
        if (mode == REMOVE || mode == LOG) {
            to = ADDON;
        } else if (mode == RESULTS) {
            to = resultsBack;
        } else if (mode == REPO) {
            to = REPOS;
        }
        mode = to;
        message = "";
        paint();
        return true;
    }

    /** 14.7: the YouTube account card: Google sign-in, guest, sign out. */
    private static void account() {
        List<View> r = new ArrayList<>();
        r.add(Y.rowInfo("Status", YtAuth.status()));
        if (!YtAuth.signedIn()) {
            r.add(nav("Sign in with Google", "Opens Google's own page. AMP.C never sees your password", new Runnable() {
                @Override
                public void run() {
                    YtAuth.signIn();
                }
            }));
            r.add(nav(YtAuth.guest() ? "● Guest (no sign-in)" : "Continue as guest", "Use YouTube without an account", new Runnable() {
                @Override
                public void run() {
                    YtAuth.setGuest(true);
                    StreamPlayer.error = "";
                    message = "";
                    paint();
                }
            }));
        } else {
            r.add(nav("Sign out", "Forgets the Google session on this phone", new Runnable() {
                @Override
                public void run() {
                    YtAuth.signOut();
                    paint();
                }
            }));
        }
        Lab.card(body, "YOUTUBE ACCOUNT", r.toArray(new View[0]));
    }

    static void render(LinearLayout into) {
        body = into;
        paint();
    }

    /** Called about 8 times a second while the tab is open: only the small now-playing bar is updated, never the whole screen. */
    static void tick() {
        if (body == null) {
            return;
        }
        if (!shownError.equals(StreamPlayer.error)) {
            paint();
            return;
        }
        if (seenVersion != StreamPlayer.version) {
            seenVersion = StreamPlayer.version;
            fillMini();
        } else {
            miniProgress();
        }
    }

    /** Turns an all-caps status label ("DOWNLOADING 41% (3.2 MB)…") into normal sentence case for the small text under the title. */
    private static String sentence(String s) {
        if (s.length() == 0) {
            return "Working\u2026";
        }
        return Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(java.util.Locale.US);
    }

    private static String time(int ms) {
        int s = Math.max(0, ms / 1000);
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    private static void work(final Job job) {
        final int id = ++request;
        busy = true;
        message = "";
        paint();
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
                            paint();
                        }
                    }
                });
            }
        }, "aura-addon").start();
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
                paint();
            }
        });
    }

    private static String or(String s, String other) {
        return s == null || s.length() == 0 ? other : s;
    }

    private static String join(java.util.Collection<String> c) {
        StringBuilder b = new StringBuilder();
        for (String s : c) {
            b.append(b.length() > 0 ? ", " : "").append(s);
        }
        return b.length() == 0 ? "-" : b.toString();
    }

    // ------------------------------------------------------------------ network jobs

    private static String problems(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String x : l) {
            b.append(b.length() > 0 ? "\n" : "").append(x);
        }
        return b.toString();
    }

    private static void addFromInput(final String input) {
        work(new Job() {
            @Override
            public void run() throws Exception {
                preview = AddonHub.inspect(input);
                mode = PREVIEW;
            }
        });
    }

    private static void test(final AddonStore.Addon a) {
        work(new Job() {
            @Override
            public void run() throws Exception {
                throw new Exception(problems(AddonHub.test(a)));   // shown in the status card
            }
        });
    }

    private static void addRepo(final String input) {
        work(new Job() {
            @Override
            public void run() throws Exception {
                repoEntries = AddonRepo.add(input);
                repoName = AddonRepo.label(input);
                repoUrl = input;
                repoCat = 0;
                repoQuery = "";
                mode = REPO;
            }
        });
    }

    private static void openRepo(final AddonRepo.Repo r) {
        work(new Job() {
            @Override
            public void run() throws Exception {
                repoEntries = AddonRepo.fetch(r.url);
                repoCounts.put(r.url, repoEntries.size());
                for (AddonRepo.Entry e : repoEntries) {
                    e.repos.add(AddonRepo.label(r.url));
                    e.unsupported = AddonRepo.cached(e);
                }
                repoName = AddonRepo.label(r.url);
                repoUrl = r.url;
                repoCat = 0;
                repoQuery = "";
                mode = REPO;
            }
        });
    }

    private static void openPlaylists(final AddonStore.Addon a) {
        work(new Job() {
            @Override
            public void run() throws Exception {
                playlistList = AddonHub.playlists(a);
                mode = PLAYLISTS;
            }
        });
    }

    private static void openPlaylist(final AddonStore.Addon a, final AddonJson.Playlist p) {
        work(new Job() {
            @Override
            public void run() throws Exception {
                List<AddonHub.Hit> found = new ArrayList<>();
                for (AddonJson.Track t : AddonHub.playlistTracks(a, p.id)) {
                    AddonHub.Hit h = new AddonHub.Hit();
                    h.a = a;
                    h.t = t;
                    found.add(h);
                }
                hits = found;
                query = p.title;
                resultsBack = PLAYLISTS;
                mode = RESULTS;
            }
        });
    }

    private static void search(final String q) {
        query = q;
        mode = RESULTS;
        resultsBack = MAIN;
        hits = new ArrayList<>();
        work(new Job() {
            @Override
            public void run() throws Exception {
                AddonHub.Outcome o = AddonHub.search(q, AddonStore.find(source));
                hits = o.hits;
                if (!o.problems.isEmpty()) {
                    throw new Exception(problems(o.problems));
                }
            }
        });
    }

    /** Plays the song and queues the songs after it, so Next goes to the next result. */
    private static void play(final AddonHub.Hit h) {
        int at = Math.max(0, hits.indexOf(h));
        StreamPlayer.playQueue(Main.I, hits.isEmpty() ? java.util.Collections.singletonList(h) : hits, hits.isEmpty() ? 0 : at);
        Main.I.push(SPlayer.player(SPlayer.ADDON));
    }

    // ------------------------------------------------------------------ screens

    private static void paint() {
        if (body == null || Main.I == null) {
            return;
        }
        seenVersion = StreamPlayer.version;
        shownError = StreamPlayer.error;
        timeView = null;
        body.removeAllViews();
        if (lastMode != mode) {
            lastMode = mode;
            Mo.reveal(body);
        }
        miniHost = Y.col();
        body.addView(miniHost, new LinearLayout.LayoutParams(-1, -2));
        fillMini();
        if (busy || message.length() > 0) {
            Lab.card(body, "", Lab.note(busy ? "Working\u2026" : message));
        }
        if (StreamPlayer.error.length() > 0) {
            Lab.card(body, "", Lab.note(StreamPlayer.error));
            if (StreamPlayer.error.toLowerCase(java.util.Locale.US).contains("sign in") && !YtAuth.signedIn()) {
                account();
            }
        }
        if (mode == PREVIEW && preview != null) {
            preview();
        } else if (mode == ADDON && AddonStore.find(current) != null) {
            addon(AddonStore.find(current));
        } else if (mode == REMOVE && AddonStore.find(current) != null && !AddonStore.find(current).isYoutube()) {
            AddonStore.Addon a = AddonStore.find(current);
            Lab.card(body, "REMOVE ADD-ON", Lab.note("Remove " + a.m.name + " and its saved sign-in from this phone?"),
                    nav("Yes, remove", "This cannot be undone", new Runnable() {
                        @Override
                        public void run() {
                            AddonStore.remove(current);
                            mode = MAIN;
                            paint();
                        }
                    }), go("Cancel", "", ADDON));
        } else if (mode == LOG && AddonStore.find(current) != null) {
            log(AddonStore.find(current));
        } else if (mode == REPOS) {
            repos();
        } else if (mode == REPO) {
            repo();
        } else if (mode == PLAYLISTS && AddonStore.find(current) != null) {
            playlists(AddonStore.find(current));
        } else if (mode == RESULTS) {
            results();
        } else if (mode == TRACK && hit != null) {
            track();
        } else {
            mode = MAIN;
            main();
        }
        // the explanation sits under the controls so the screen opens on what you can do
        Lab.card(body, "ABOUT ADD-ONS", Lab.note("Add-ons are music services that plug into AMP.C through an adapter for their protocol. Their songs play in the stream Player, "
                + "separate from your library player. EQ and DSP do not apply, and online songs cannot be analysed. "
                + "Only add services you are allowed to use; AMP.C never bypasses a service’s sign-in or licence."));
    }

    /** The compact now-playing bar at the top: artwork, title, play/pause and a thin progress line. Tapping it opens the full player. */
    private static void fillMini() {
        if (miniHost == null) {
            return;
        }
        miniHost.removeAllViews();
        miniTime = null;
        miniDone = null;
        miniRest = null;
        if (!StreamPlayer.active()) {
            return;
        }
        LinearLayout row = Y.row();
        row.setGravity(16);
        row.setPadding(Y.dp(10.0f), Y.dp(8.0f), Y.dp(8.0f), Y.dp(6.0f));
        ImageView art = new ImageView(Main.I);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (StreamPlayer.art != null) {
            art.setImageBitmap(StreamPlayer.art);
        } else {
            art.setImageResource(Main.I.rid("ic_wave"));
            Th.cf(art, Y.INK2);
            art.setPadding(Y.dp(10.0f), Y.dp(10.0f), Y.dp(10.0f), Y.dp(10.0f));
        }
        Y.dark(art, 8.0f);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(Y.dp(46.0f), Y.dp(46.0f));
        ap.setMargins(0, 0, Y.dp(10.0f), 0);
        row.addView(art, ap);
        LinearLayout col = Y.col();
        col.addView(Y.line(or(StreamPlayer.title, "\u2026"), 15.0f, Y.INK, false));
        col.addView(Y.line(or(StreamPlayer.artist, "-") + (StreamPlayer.info.length() > 0 ? " \u00b7 " + StreamPlayer.info : ""), 12.0f, Y.INK2, false));
        miniTime = Y.t(StreamPlayer.resolving() ? sentence(StreamPlayer.stateLabel()) : StreamPlayer.loading() ? "Loading\u2026" : time(StreamPlayer.pos()) + " / " + time(StreamPlayer.dur()), 11.0f, Y.INK2, false);
        col.addView(miniTime);
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1.0f));
        View prev = Y.ibtn("ic_prev", 40, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StreamPlayer.prev();
            }
        });
        View play = Y.ibtn(StreamPlayer.playing() ? "ic_pause" : "ic_play", 44, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StreamPlayer.toggle();
            }
        });
        View next = Y.ibtn("ic_next", 40, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StreamPlayer.next();
            }
        });
        for (View b : new View[]{prev, play, next}) {
            LinearLayout.LayoutParams bp = (LinearLayout.LayoutParams) b.getLayoutParams();
            bp.setMargins(Y.dp(4.0f), 0, 0, 0);
            row.addView(b, bp);
        }
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Main.I.push(SPlayer.player(SPlayer.ADDON));
            }
        });
        LinearLayout line = Y.row();
        miniDone = new View(Main.I);
        Th.bc(miniDone, Y.G2);
        miniRest = new View(Main.I);
        Th.bc(miniRest, 856963596);
        line.addView(miniDone, new LinearLayout.LayoutParams(0, Y.dp(3.0f), 0.0f));
        line.addView(miniRest, new LinearLayout.LayoutParams(0, Y.dp(3.0f), 1.0f));
        LinearLayout card = Y.col();
        card.addView(row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(Y.dp(10.0f), 0, Y.dp(10.0f), Y.dp(8.0f));
        card.addView(line, lp);
        Ui.Panel panel = Y.panel(1, false);
        panel.addView(card);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
        pp.setMargins(0, Y.dp(4.0f), 0, Y.dp(4.0f));
        miniHost.addView(panel, pp);
        Mo.rise(panel, 8.0f, 220);
        miniProgress();
    }

    private static void miniProgress() {
        if (miniDone == null || !StreamPlayer.active()) {
            return;
        }
        int d = Math.max(1, StreamPlayer.dur()), p = Math.max(0, Math.min(d, StreamPlayer.pos()));
        LinearLayout.LayoutParams a = (LinearLayout.LayoutParams) miniDone.getLayoutParams();
        LinearLayout.LayoutParams b = (LinearLayout.LayoutParams) miniRest.getLayoutParams();
        if (Math.abs(a.weight - p) > 400 || b.weight != (float) (d - p)) {
            a.weight = p;
            b.weight = d - p;
            miniDone.setLayoutParams(a);
            miniRest.setLayoutParams(b);
        }
        if (miniTime != null) {
            if (StreamPlayer.resolving()) {
                miniTime.setText(sentence(StreamPlayer.stateLabel()));
            } else if (!StreamPlayer.loading()) {
                miniTime.setText(time(StreamPlayer.pos()) + " / " + time(StreamPlayer.dur()));
            }
        }
    }

    private static TextView centered(String s, float size, int color) {
        TextView t = Y.t(s, size, color, false);
        t.setGravity(17);
        t.setPadding(Y.dp(14.0f), Y.dp(3.0f), Y.dp(14.0f), Y.dp(3.0f));
        return t;
    }

    /** One of the equal-width player buttons. */
    private static void key(LinearLayout row, String label, final Runnable r) {
        TextView b = Y.btn(label, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                r.run();
            }
        });
        b.setSingleLine(true);
        b.setPadding(Y.dp(2.0f), Y.dp(11.0f), Y.dp(2.0f), Y.dp(11.0f));
        LinearLayout.LayoutParams lp = Y.wt(1.0f);
        lp.setMargins(Y.dp(3.0f), 0, Y.dp(3.0f), 0);
        row.addView(b, lp);
    }

    /** 14.0: the search bar, with the source selector on its left. The selector lists the enabled add-ons that can search. */
    private static View searchBar() {
        source = "";
        final List<AddonStore.Addon> ok = new ArrayList<>();
        for (AddonStore.Addon a : new ArrayList<AddonStore.Addon>()) {
            if (a.enabled && a.m.caps.contains("search")) {
                ok.add(a);
            }
        }
        AddonStore.Addon cur = AddonStore.find(source);
        if (cur == null || !ok.contains(cur)) {
            source = "";
            cur = null;
        }
        String label = cur == null ? "All" : cur.m.name.length() > 12 ? cur.m.name.substring(0, 11) + "…" : cur.m.name;
        LinearLayout row = Y.row();
        row.setGravity(16);
        TextView sel = Y.btn(label + " ▾", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String[] names = new String[ok.size() + 1];
                names[0] = "All enabled add-ons";
                for (int i = 0; i < ok.size(); i++) {
                    names[i + 1] = ok.get(i).m.name;
                }
                Y.list("Search in", names, new Y.IntCb() {
                    @Override
                    public void on(int i) {
                        source = i == 0 ? "" : ok.get(i - 1).base;
                        paint();
                    }
                });
            }
        });
        // 15.0: the source selector is gone; YouTube is the only source
        final EditText et = new EditText(Main.I);
        et.setSingleLine(true);
        et.setHint("Search music");
        et.setText(query);
        et.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        Th.tc(et, Y.LF);
        Th.hc(et, -2000027798);
        Y.lcd(et, 8.0f);
        et.setPadding(Y.dp(12.0f), Y.dp(10.0f), Y.dp(12.0f), Y.dp(10.0f));
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int action, android.view.KeyEvent ev) {
                String q = v.getText().toString().trim();
                if (action == EditorInfo.IME_ACTION_SEARCH && q.length() > 0) {
                    InputMethodManager im = (InputMethodManager) Main.I.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                    im.hideSoftInputFromWindow(v.getWindowToken(), 0);
                    search(q);
                    return true;
                }
                return false;
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1.0f);
        lp.setMargins(Y.dp(8.0f), 0, 0, 0);
        row.addView(et, lp);
        return row;
    }

    /** Extensions shipped inside the app (assets/ampc/ext/*): installable without any server. */
    private static void bundled() {
        List<View> l = new ArrayList<>();
        try {
            String[] dirs = Main.I.getAssets().list("ampc/ext");
            for (final String d : dirs == null ? new String[0] : dirs) {
                try {
                    JSONObject m = new JSONObject(new String(JsPackage.source.read("asset://" + d + "/manifest.json", JsPackage.MAX_MANIFEST), "UTF-8"));
                    final String base = "asset://" + d;
                    AddonStore.Addon have = AddonStore.find(base);
                    String state = have == null ? "Not installed" : JsPackage.newer(have.m.version, m.optString("version", "")) ? "Installed " + have.m.version + " · update available" : "Installed";
                    l.add(nav(m.optString("name", d) + " " + m.optString("version", ""), state + " · " + m.optString("description", ""), new Runnable() {
                        @Override
                        public void run() {
                            addFromInput(base);
                        }
                    }));
                } catch (Exception ignored) {
                    // a folder without a readable manifest is not listed
                }
            }
        } catch (Exception ignored) {
        }
        if (!l.isEmpty()) {
            Lab.card(body, "BUNDLED EXTENSIONS", l.toArray(new View[0]));
        }
    }

    private static void main() {
        View bar = searchBar();
        bar.setPadding(Y.dp(10.0f), Y.dp(10.0f), Y.dp(10.0f), Y.dp(10.0f));
        Lab.card(body, "", bar);
        // 15.0: no add-on can be added, installed or browsed any more. YouTube is the only source, and it is built in.
        Lab.card(body, "YOUTUBE", Lab.note("YouTube is built in and always on: search above, tap a song to play it. Pick the audio quality below; it applies from the next song."));
        YtQuickAdapter.loadMode(Main.I);
        List<View> yq = new ArrayList<>();
        for (final String[] k : YtQuickAdapter.MODES) {
            yq.add(nav((YtQuickAdapter.mode.equals(k[0]) ? "\u25cf " : "\u25cb ") + k[1], k[2], new Runnable() {
                @Override
                public void run() {
                    YtQuickAdapter.setMode(Main.I, k[0]);
                    paint();
                }
            }));
        }
        Lab.card(body, "AUDIO QUALITY", yq.toArray(new View[0]));
        account();
    }

    private static void info(List<View> rows, AddonJson.Manifest m) {
        rows.add(Y.rowInfo("Name", m.name));
        rows.add(Y.rowInfo("Version", or(m.version, "-")));
        rows.add(Y.rowInfo("Protocol", m.protocol.equals("ampc-js") ? (m.format.equals("musicfree") ? "JavaScript (MusicFree format)" : (m.format.equals("spotiflac") ? "SpotiFLAC .sflx (QuickJS compatibility)" : "JavaScript extension")) : m.protocol));
        if (m.author.length() > 0) {
            rows.add(Y.rowInfo("Author", m.author));
        }
        if (m.description.length() > 0) {
            rows.add(Lab.note(m.description));
        }
        rows.add(Y.rowInfo("Can do", join(m.caps)));
        rows.add(Y.rowInfo("Formats", join(m.formats)));
        rows.add(Y.rowInfo("Sign-in", m.auth.type.equals("none") ? "None" : m.auth.type));
        for (AddonJson.Quality q : m.qualities) {
            rows.add(Y.rowInfo("Quality", q.describe()));
        }
    }

    private static void preview() {
        final AddonHub.Preview p = preview;
        List<View> rows = new ArrayList<>();
        info(rows, p.m);
        rows.add(Y.rowInfo("Address", p.base));
        if (p.base.startsWith("http://")) {
            rows.add(Lab.note("This address is not encrypted. That is fine on your own network."));
        }
        Lab.card(body, "NEW ADD-ON", rows.toArray(new View[0]));
        List<View> perm = new ArrayList<>();
        for (String line : AddonPerm.describe(p.m, p.base)) {
            perm.add(Lab.note(line));
        }
        Lab.card(body, "PERMISSIONS", perm.toArray(new View[0]));
        AddonStore.Addon old = AddonStore.find(p.base);
        if (old != null && p.m.protocol.equals("ampc-js")) {
            List<String> more = JsPerm.added(old.m, p.m);
            Lab.card(body, "UPDATE", Lab.note("Installed " + or(old.m.version, "?") + " → " + or(p.m.version, "?")
                    + (more.isEmpty() ? ". No new permissions." : ". NEW PERMISSIONS: " + join(more) + ". Saving grants them.")));
        }
        StringBuilder b = new StringBuilder();
        for (String s : p.report) {
            b.append(b.length() > 0 ? "\n" : "").append(s);
        }
        Lab.card(body, "TEST", Lab.note(b.toString()));
        Lab.card(body, "SAVE",
                nav(AddonStore.find(p.base) != null ? "Allow and update" : "Allow and save", AdapterRegistry.compat(p.m) != null ? "Not compatible with this AMP.C" : AddonStore.find(p.base) != null ? "Already saved: this updates it" : "You are granting the permissions listed above", new Runnable() {
                    @Override
                    public void run() {
                        if (AdapterRegistry.compat(p.m) != null) {
                            return;
                        }
                        work(new Job() {
                            @Override
                            public void run() throws Exception {
                                AddonStore.Addon a = AddonHub.save(p);
                                current = a.base;
                                mode = ADDON;
                                preview = null;
                            }
                        });
                    }
                }),
                nav("Cancel", "", new Runnable() {
                    @Override
                    public void run() {
                        preview = null;
                        mode = MAIN;
                        paint();
                    }
                }));
    }

    private static void ask(final AddonStore.Addon a) {
        String t = a.m.auth.type;
        final String what = or(a.m.auth.label, t.equals("api_key") ? "Access key" : t.equals("bearer") ? "Access token" : "Username");
        if (t.equals("basic")) {
            Y.input(what, "", new Y.StrCb() {
                @Override
                public void on(final String user) {
                    Y.maskNext = true;
                    Y.input("Password", "", new Y.StrCb() {
                        @Override
                        public void on(String pass) {
                            saveCred(a, user + ":" + pass);
                        }
                    });
                }
            });
        } else {
            Y.maskNext = true;
            Y.input(what, "", new Y.StrCb() {
                @Override
                public void on(String v) {
                    saveCred(a, v);
                }
            });
        }
    }

    private static void saveCred(AddonStore.Addon a, String v) {
        try {
            a.cred = Tidal.seal(v);
            AddonStore.update(a);
            paint();
        } catch (Exception e) {
            message = "Could not store the sign-in safely on this phone";
            paint();
        }
    }

    private static void addon(final AddonStore.Addon a) {
        List<View> rows = new ArrayList<>();
        rows.add(go("‹ Back", "To the list", MAIN));
        info(rows, a.m);
        if (a.m.website.length() > 0) {
            rows.add(Y.rowInfo("Website", a.m.website));
        }
        Lab.card(body, "ADD-ON", rows.toArray(new View[0]));
        List<View> set = new ArrayList<>();
        set.add(Y.rowSwitch("Enabled", a.enabled, new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                AddonStore.Addon x = AddonStore.find(current);
                if (x != null) {
                    x.enabled = z;
                    AddonStore.update(x);
                }
            }
        }, "Disabled add-ons are skipped by search."));
        if (a.needsSignIn()) {
            set.add(nav(a.signedIn() ? "Change sign-in" : "Sign in", a.signedIn() ? "Saved encrypted on this phone" : "Needed by this add-on", new Runnable() {
                @Override
                public void run() {
                    ask(a);
                }
            }));
            if (a.signedIn()) {
                set.add(nav("Sign out", "Forget the saved sign-in", new Runnable() {
                    @Override
                    public void run() {
                        AddonStore.Addon x = AddonStore.find(current);
                        x.cred = "";
                        AddonStore.update(x);
                        paint();
                    }
                }));
            }
        }
        if (a.m.caps.contains("playlists") && a.signedIn() && AdapterRegistry.compat(a.m) == null) {
            set.add(nav("Playlists", "Browse this add-on's playlists", new Runnable() {
                @Override
                public void run() {
                    openPlaylists(a);
                }
            }));
        }
        if (a.m.protocol.equals("ampc-js")) {
            for (final AddonJson.Setting st : a.m.config) {
                String v = JsStore.config(a, st);
                String shown = v == null ? (st.def.length() > 0 ? st.def + " (default)" : st.required ? "Required \u2013 not set" : "Not set") : st.secret ? "Set \u00b7 stored encrypted" : v;
                set.add(nav(st.label, st.desc.length() > 0 ? shown + " \u00b7 " + st.desc : shown, new Runnable() {
                    @Override
                    public void run() {
                        if (st.type.equals("select") && !st.options.isEmpty()) {
                            Y.list(st.label, st.options.toArray(new String[0]), new Y.IntCb() {
                                @Override
                                public void on(int i) {
                                    saveSetting(a, st, st.options.get(i));
                                }
                            });
                            return;
                        }
                        if (st.type.equals("boolean") || st.type.equals("bool") || st.type.equals("toggle")) {
                            String now = JsStore.config(a, st);
                            boolean on = now == null ? st.def.equals("true") : now.equals("true");
                            saveSetting(a, st, on ? "false" : "true");
                            return;
                        }
                        Y.maskNext = st.secret;
                        Y.input(st.label, "", new Y.StrCb() {
                            @Override
                            public void on(String val) {
                                saveSetting(a, st, val.trim());
                            }
                        });
                    }
                }));
            }
            set.add(nav("Check for update", "Looks for a newer version of this extension", new Runnable() {
                @Override
                public void run() {
                    addFromInput(a.base);
                }
            }));
            set.add(nav("Logs", "What the extension and its network calls reported (secrets are hidden)", new Runnable() {
                @Override
                public void run() {
                    mode = LOG;
                    paint();
                }
            }));
        }
        set.add(nav("Test", "Checks the connection, search and stream address", new Runnable() {
            @Override
            public void run() {
                test(a);
            }
        }));
        if (a.isYoutube()) {
            set.add(Lab.note("YouTube cannot be removed from AMP.C. Use the Enabled switch to turn it off."));
        } else {
            set.add(nav("Remove add-on", "", new Runnable() {
                @Override
                public void run() {
                    mode = REMOVE;
                    paint();
                }
            }));
        }
        Lab.card(body, "SETTINGS", set.toArray(new View[0]));
        if (a.isYoutube()) {
            account();
        }
        if (a.m.caps.contains("stream") && !a.m.qualities.isEmpty()) {
            List<View> q = new ArrayList<>();
            AddonJson.Quality now = a.quality();
            for (final AddonJson.Quality k : a.m.qualities) {
                q.add(nav((now != null && now.id.equals(k.id) ? "● " : "○ ") + k.label, k.describe(), new Runnable() {
                    @Override
                    public void run() {
                        AddonStore.Addon x = AddonStore.find(current);
                        x.quality = k.id;
                        AddonStore.update(x);
                        paint();
                    }
                }));
            }
            Lab.card(body, "SOUND QUALITY", q.toArray(new View[0]));
        }
    }

    /** Saves one extension setting and restarts its runtime so initialize() sees the new value. */
    private static void saveSetting(AddonStore.Addon a, AddonJson.Setting st, String val) {
        try {
            JsStore.setConfig(a, st, val);
            JsStore.unload(a.base);
        } catch (Exception e) {
            message = "Could not store this safely on this phone";
        }
        paint();
    }

    private static void log(AddonStore.Addon a) {
        List<View> l = new ArrayList<>();
        l.add(go("‹ Back", "To " + a.m.name, ADDON));
        List<String> lines = a.m.protocol.equals("ampc-js") ? JsStore.log(a) : new ArrayList<String>();
        if (lines.isEmpty()) {
            l.add(Lab.note("Nothing logged yet. Run a search or a Test, then look here."));
        }
        for (int i = Math.max(0, lines.size() - 60); i < lines.size(); i++) {
            l.add(Lab.note(lines.get(i)));
        }
        Lab.card(body, "LOG", l.toArray(new View[0]));
    }

    // ------------------------------------------------------------------ repositories (14.5: laid out like the Mornye app)

    private static final java.util.Map<String, Integer> repoCounts = new java.util.HashMap<>();
    private static final android.util.LruCache<String, android.graphics.Bitmap> icons = new android.util.LruCache<>(48);
    private static final java.util.Set<String> iconBusy = new java.util.HashSet<>();
    private static LinearLayout repoList;
    private static TextView repoCount;
    private static int repoCat;
    private static String repoQuery = "", repoUrl = "";
    private static boolean repoProbing;

    private static LinearLayout.LayoutParams fill(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, Y.dp((float) top), 0, 0);
        return lp;
    }

    private static void loadCounts() {
        final Main m = Main.I;
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (AddonRepo.Repo r : AddonRepo.all()) {
                    try {
                        repoCounts.put(r.url, AddonRepo.fetch(r.url).size());
                    } catch (Exception ignored) {
                    }
                }
                m.h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mode == REPOS) {
                            paint();
                        }
                    }
                });
            }
        }, "aura-repo-count").start();
    }

    private static void repos() {
        List<View> top = new ArrayList<>();
        top.add(go("\u2039 Back", "To your add-ons", MAIN));
        Lab.card(body, "REPOSITORIES", top.toArray(new View[0]));
        for (final AddonRepo.Repo r : AddonRepo.all()) {
            LinearLayout row = Y.row();
            row.setGravity(16);
            row.setPadding(Y.dp(14.0f), Y.dp(12.0f), Y.dp(8.0f), Y.dp(12.0f));
            LinearLayout col = Y.col();
            col.addView(Y.line(AddonRepo.label(r.url), 16.0f, Y.INK, false));
            col.addView(Y.line(r.url, 11.0f, Y.INK2, false));
            Integer n = repoCounts.get(r.url);
            col.addView(Y.t(n == null ? "Checking\u2026" : n + (n == 1 ? " extension" : " extensions"), 12.0f, Y.INK2, false));
            row.addView(col, new LinearLayout.LayoutParams(0, -2, 1.0f));
            TextView rm = Y.btn("Remove", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    LinearLayout confirmCol = Y.col();
                    confirmCol.addView(Lab.note("Remove " + AddonRepo.label(r.url) + "? Extensions you already installed from it keep working; you can add it again later with its address."));
                    LinearLayout row2 = Y.row();
                    TextView cancel = Y.btn("Cancel", null);
                    TextView go = Y.gbtn("Remove", null);
                    row2.addView(cancel, new LinearLayout.LayoutParams(0, -2, 1.0f));
                    LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(0, -2, 1.0f);
                    goLp.setMargins(Y.dp(8.0f), 0, 0, 0);
                    row2.addView(go, goLp);
                    confirmCol.addView(row2, Y.lp(-1, -2, 10.0f));
                    final android.app.Dialog[] dlg = {Y.base("Remove this repository?", confirmCol)};
                    cancel.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v2) {
                            dlg[0].dismiss();
                        }
                    });
                    go.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v2) {
                            dlg[0].dismiss();
                            AddonRepo.remove(r.url);
                            repoCounts.remove(r.url);
                            paint();
                        }
                    });
                    dlg[0].show();
                }
            });
            rm.setTextSize(12.0f);
            row.addView(rm);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openRepo(r);
                }
            });
            Lab.card(body, "", row);
        }
        List<View> add = new ArrayList<>();
        add.add(nav("Add Repository", "Paste the address of a registry.json", new Runnable() {
            @Override
            public void run() {
                Y.input("Repository address", "https://", new Y.StrCb() {
                    @Override
                    public void on(String s) {
                        addRepo(s);
                    }
                });
            }
        }));
        if (AddonRepo.all().isEmpty()) {
            add.add(Lab.note("No repositories yet. A repository lists extensions; you review and confirm each one before it is saved."));
        } else {
            add.add(nav("Browse all extensions", "Both lists in one, duplicates merged", new Runnable() {
                @Override
                public void run() {
                    openAllRepos();
                }
            }));
        }
        Lab.card(body, "", add.toArray(new View[0]));
        if (repoCounts.size() < AddonRepo.all().size() && !repoProbing) {
            repoProbing = true;
            loadCounts();
        } else {
            repoProbing = false;
        }
    }

    private static void openAllRepos() {
        work(new Job() {
            @Override
            public void run() throws Exception {
                List<String> errs = new ArrayList<>();
                repoEntries = AddonRepo.fetchAll(errs);
                repoName = "All extensions";
                repoUrl = "";
                repoCat = 0;
                repoQuery = "";
                mode = REPO;
                if (repoEntries.isEmpty() && !errs.isEmpty()) {
                    throw new Exception(problems(errs));
                }
            }
        });
    }

    private static String cap(String s) {
        return s.length() == 0 ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static List<String> cats() {
        List<String> c = new ArrayList<>();
        c.add("All");
        boolean lyrics = false;
        for (AddonRepo.Entry e : repoEntries) {
            if (e.category.length() > 0 && !c.contains(cap(e.category))) {
                c.add(cap(e.category));
            }
            lyrics |= e.tags.contains("lyrics");
        }
        if (lyrics) {
            c.add("Lyrics");
        }
        while (c.size() > 5) {
            c.remove(c.size() - 2);
        }
        return c;
    }

    private static boolean shows(AddonRepo.Entry e, String cat) {
        if (!cat.equals("All") && !(cat.equals("Lyrics") ? e.tags.contains("lyrics") : cap(e.category).equals(cat))) {
            return false;
        }
        String q = repoQuery.trim().toLowerCase(java.util.Locale.US);
        if (q.length() == 0) {
            return true;
        }
        return (e.name + " " + e.id + " " + e.description + " " + e.tags).toLowerCase(java.util.Locale.US).contains(q);
    }

    private static void repo() {
        List<View> head = new ArrayList<>();
        head.add(go("\u2039 Back", "To the repositories", REPOS));
        Lab.card(body, or(repoName, "EXTENSION REPO").toUpperCase(java.util.Locale.US), head.toArray(new View[0]));
        final EditText et = new EditText(Main.I);
        et.setSingleLine(true);
        et.setHint("Search extensions\u2026");
        et.setText(repoQuery);
        Th.tc(et, Y.LF);
        Th.hc(et, -2000027798);
        Y.lcd(et, 8.0f);
        et.setPadding(Y.dp(12.0f), Y.dp(10.0f), Y.dp(12.0f), Y.dp(10.0f));
        et.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {
            }

            @Override
            public void onTextChanged(CharSequence c, int a, int b, int d) {
                repoQuery = c.toString();
                fillRepoList();
            }

            @Override
            public void afterTextChanged(android.text.Editable e) {
            }
        });
        final List<String> cats = cats();
        if (repoCat >= cats.size()) {
            repoCat = 0;
        }
        LinearLayout filters = Y.col();
        filters.setPadding(Y.dp(10.0f), Y.dp(8.0f), Y.dp(10.0f), Y.dp(4.0f));
        filters.addView(et, new LinearLayout.LayoutParams(-1, -2));
        View seg = Y.seg(cats.toArray(new String[0]), repoCat, new Y.IntCb() {
            @Override
            public void on(int i) {
                repoCat = i;
                fillRepoList();
            }
        });
        filters.addView(seg, fill(8));
        repoCount = Y.t("", 12.0f, Y.INK2, false);
        repoCount.setPadding(Y.dp(4.0f), Y.dp(8.0f), 0, 0);
        filters.addView(repoCount);
        repoList = Y.col();
        Lab.card(body, "", filters);
        Lab.card(body, "", repoList);
        fillRepoList();
        if (!repoProbing) {
            boolean todo = false;
            for (AddonRepo.Entry e : repoEntries) {
                todo |= e.unsupported == null && e.sha256.length() == 64;
            }
            if (todo) {
                repoProbing = true;
                final Main m = Main.I;
                final List<AddonRepo.Entry> snapshot = new ArrayList<>(repoEntries);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        AddonRepo.probe(snapshot);
                        m.h.post(new Runnable() {
                            @Override
                            public void run() {
                                repoProbing = false;
                                if (mode == REPO && repoList != null) {
                                    fillRepoList();
                                }
                            }
                        });
                    }
                }, "aura-ext-probe").start();
            }
        }
    }

    private static void fillRepoList() {
        if (repoList == null) {
            return;
        }
        repoList.removeAllViews();
        Mo.reveal(repoList);
        List<String> cats = cats();
        String cat = cats.get(Math.min(repoCat, cats.size() - 1));
        int n = 0;
        for (AddonRepo.Entry e : repoEntries) {
            if (!shows(e, cat)) {
                continue;
            }
            if (n++ > 0) {
                repoList.addView(Y.divider());
            }
            repoList.addView(extRow(e));
        }
        if (n == 0) {
            repoList.addView(Lab.note(repoEntries.isEmpty() ? "This repository lists no extensions." : "No extension matches."));
        }
        if (repoCount != null) {
            repoCount.setText(n + (n == 1 ? " extension" : " extensions"));
        }
    }

    private static View extRow(final AddonRepo.Entry e) {
        AddonStore.Addon have = AddonStore.find(e.url.replaceAll("/manifest\\.json$", "").replaceAll("/+$", ""));
        boolean update = have != null && e.version.length() > 0 && JsPackage.newer(have.m.version, e.version);
        String why = e.unsupported != null && e.unsupported.length() > 0 ? e.unsupported : null;
        LinearLayout row = Y.row();
        row.setGravity(16);
        row.setPadding(Y.dp(12.0f), Y.dp(11.0f), Y.dp(12.0f), Y.dp(11.0f));
        android.widget.FrameLayout box = new android.widget.FrameLayout(Main.I);
        TextView initial = Y.t(e.name.length() > 0 ? e.name.substring(0, 1).toUpperCase(java.util.Locale.US) : "?", 18.0f, Y.INK, true);
        initial.setGravity(17);
        Y.dark(initial, 10.0f);
        box.addView(initial, new android.widget.FrameLayout.LayoutParams(-1, -1));
        ImageView iv = new ImageView(Main.I);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        box.addView(iv, new android.widget.FrameLayout.LayoutParams(-1, -1));
        icon(e.icon, iv);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(Y.dp(44.0f), Y.dp(44.0f));
        ip.setMargins(0, 0, Y.dp(12.0f), 0);
        row.addView(box, ip);
        LinearLayout col = Y.col();
        col.addView(Y.line(e.name, 15.0f, why != null ? Y.INK2 : Y.INK, false));
        if (e.description.length() > 0) {
            TextView d = Y.t(e.description, 12.0f, Y.INK2, false);
            d.setMaxLines(2);
            d.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(d);
        }
        String origin = e.repos.isEmpty() ? AddonRepo.label(repoUrl) : join(e.repos);
        col.addView(Y.line(origin, 11.0f, Y.INK2, false));
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1.0f));
        LinearLayout side = Y.col();
        side.setGravity(android.view.Gravity.END);
        side.setPadding(Y.dp(8.0f), 0, 0, 0);
        if (why != null) {
            TextView u = Y.t("Not supported", 11.5f, Y.INK2, false);
            u.setGravity(android.view.Gravity.END);
            side.addView(u);
        } else if (have != null && !update) {
            side.addView(Y.t("\u2713 Installed", 12.0f, Y.INK2, false));
        } else {
            TextView b = Y.gbtn(update ? "Update" : "Install", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    JsPackage.expectPackageSha(e.url, e.sha256);
                    addFromInput(e.url);
                }
            });
            b.setTextSize(13.0f);
            b.setPadding(Y.dp(12.0f), Y.dp(7.0f), Y.dp(12.0f), Y.dp(7.0f));
            side.addView(b);
        }
        if (e.version.length() > 0) {
            TextView v = Y.t("v" + e.version, 11.0f, Y.INK2, false);
            v.setGravity(android.view.Gravity.END);
            side.addView(v);
        }
        row.addView(side, new LinearLayout.LayoutParams(-2, -2));
        if (why != null) {
            final String reason = why;
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    message = e.name + ": " + reason + ". AMP.C does not fake that service's sign-in, so it cannot be installed.";
                    paint();
                }
            });
        }
        return row;
    }

    /** Loads a small extension icon in the background; the letter tile stays when there is none or it fails. */
    private static void icon(final String url, final ImageView into) {
        if (url == null || url.length() == 0) {
            return;
        }
        android.graphics.Bitmap have = icons.get(url);
        if (have != null) {
            into.setImageBitmap(have);
            return;
        }
        synchronized (iconBusy) {
            if (!iconBusy.add(url)) {
                return;
            }
        }
        final Main m = Main.I;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] b = AddonNet.bytes(url, new java.util.HashMap<String, String>(), 1024 * 1024);
                    android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length, o);
                    int sample = 1;
                    while (o.outWidth / (sample * 2) >= 160 && o.outHeight / (sample * 2) >= 160) {
                        sample *= 2;
                    }
                    o = new android.graphics.BitmapFactory.Options();
                    o.inSampleSize = sample;
                    final android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length, o);
                    if (bmp != null) {
                        icons.put(url, bmp);
                        m.h.post(new Runnable() {
                            @Override
                            public void run() {
                                into.setImageBitmap(bmp);
                            }
                        });
                    }
                } catch (Exception ignored) {
                } finally {
                    synchronized (iconBusy) {
                        iconBusy.remove(url);
                    }
                }
            }
        }, "aura-ext-icon").start();
    }

    private static void playlists(final AddonStore.Addon a) {
        List<View> l = new ArrayList<>();
        l.add(go("‹ Back", "To " + a.m.name, ADDON));
        for (final AddonJson.Playlist p : playlistList) {
            l.add(nav(p.title, p.count > 0 ? p.count + " songs" : "", new Runnable() {
                @Override
                public void run() {
                    openPlaylist(a, p);
                }
            }));
        }
        if (playlistList.isEmpty()) {
            l.add(Lab.note("No playlists found."));
        }
        Lab.card(body, "PLAYLISTS", l.toArray(new View[0]));
    }

    private static void results() {
        List<View> top = new ArrayList<>();
        top.add(go("‹ Back", resultsBack == PLAYLISTS ? "To the playlists" : "To your add-ons", resultsBack));
        top.add(searchBar());
        Lab.card(body, "SEARCH", top.toArray(new View[0]));
        List<View> l = new ArrayList<>();
        for (final AddonHub.Hit h : hits) {
            l.add(hitRow(h));
        }
        if (l.isEmpty()) {
            l.add(Lab.note(busy ? "Searching\u2026" : "No songs found. Check that an add-on with search is switched on."));
        }
        Lab.card(body, hits.isEmpty() ? "RESULTS" : hits.size() + (hits.size() == 1 ? " RESULT" : " RESULTS"), l.toArray(new View[0]));
    }

    /** True when this song can be played: its own add-on streams, or another installed add-on can download it. */
    static boolean canPlay(AddonHub.Hit h) {
        if (h.a.m.caps.contains("stream")) {
            return true;
        }
        if (!h.a.m.format.equals("spotiflac")) {
            return false;
        }
        for (AddonStore.Addon x : AddonStore.all()) {
            if (x != h.a && x.enabled && x.m.format.equals("spotiflac") && x.m.caps.contains("stream") && x.m.file && AddonHub.blocked(x) == null) {
                return true;
            }
        }
        return false;
    }

    /** One result: thumbnail, title, artist and add-on, length. Tap plays; long-press opens the details page. */
    private static View hitRow(final AddonHub.Hit h) {
        LinearLayout row = Y.row();
        row.setGravity(16);
        row.setPadding(Y.dp(12.0f), Y.dp(8.0f), Y.dp(12.0f), Y.dp(8.0f));
        row.setMinimumHeight(Y.dp(60.0f));
        android.widget.FrameLayout box = new android.widget.FrameLayout(Main.I);
        ImageView ph = Y.ic("ic_wave", 22, Y.INK2);
        Y.dark(box, 8.0f);
        android.widget.FrameLayout.LayoutParams pp = new android.widget.FrameLayout.LayoutParams(Y.dp(22.0f), Y.dp(22.0f));
        pp.gravity = 17;
        box.addView(ph, pp);
        ImageView iv = new ImageView(Main.I);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        box.addView(iv, new android.widget.FrameLayout.LayoutParams(-1, -1));
        icon(h.t.artwork, iv);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Y.dp(44.0f), Y.dp(44.0f));
        bp.setMargins(0, 0, Y.dp(12.0f), 0);
        row.addView(box, bp);
        LinearLayout col = Y.col();
        col.addView(Y.line(h.t.title, 15.0f, Y.INK, false));
        col.addView(Y.line(or(h.t.artists, "-") + " \u00b7 " + h.a.m.name, 12.0f, Y.INK2, false));
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1.0f));
        if (h.t.duration > 0) {
            TextView d = Y.t(time(h.t.duration * 1000), 12.0f, Y.INK2, false);
            d.setPadding(Y.dp(8.0f), 0, 0, 0);
            row.addView(d);
        }
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (canPlay(h)) {
                    play(h);
                } else {
                    hit = h;
                    mode = TRACK;
                    paint();
                }
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                hit = h;
                mode = TRACK;
                paint();
                return true;
            }
        });
        return row;
    }

    private static void track() {
        final AddonHub.Hit h = hit;
        AddonJson.Quality q = h.a.quality();
        Lab.card(body, "SONG",
                go("‹ Back", "To the results", RESULTS),
                Y.rowInfo("Title", h.t.title),
                Y.rowInfo("Artist", or(h.t.artists, "-")),
                Y.rowInfo("Album", or(h.t.album, "-")),
                Y.rowInfo("Length", h.t.duration > 0 ? time(h.t.duration * 1000) : "-"),
                Y.rowInfo("Add-on", h.a.m.name),
                Y.rowInfo("Quality", q == null ? "-" : q.label),
                nav("▶ Play", canPlay(h) ? (h.a.m.caps.contains("stream") ? "In the streaming player" : "Audio comes from another installed add-on") : "Install a download add-on (SoundCloud, YouTube Music, JioSaavn) to play this", new Runnable() {
                    @Override
                    public void run() {
                        if (canPlay(h)) {
                            play(h);
                        }
                    }
                }));
    }
}
