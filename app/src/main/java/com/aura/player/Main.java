package com.aura.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentUris;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;
import com.aura.player.Engine;
import com.aura.player.Ui;
import com.aura.player.Y;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Single Activity: builds the whole UI in code, owns preferences, library index, playlists, queue persistence and navigation. */
public class Main extends Activity {
    public static Main I;
    public static int libMode;
    public static int sortM;
    static int fmtF;
    private android.widget.HorizontalScrollView fmtBar;
    public static int tab;
    boolean backOn;
    OnBackInvokedCallback bc;
    FrameLayout body;
    public float d;
    public Engine e;
    public ExecutorService ex;
    TextView flashV;
    public Handler h;
    Engine.T lastT;
    FrameLayout libBox;
    TextView libCount;
    Ui.Panel mini;
    TextView miniA;
    ImageView miniArt;
    ImageView miniPlay;
    View miniProg;
    TextView miniT;
    LinearLayout nav;
    FrameLayout ov;
    boolean redrawPending;
    FrameLayout root;
    public ExecutorService scanEx;
    public boolean scanFailed;
    public boolean scanRunning;
    public int scrH;
    public int scrW;
    LinearLayout shell;
    public SharedPreferences sp;
    public final List<Engine.T> all = new ArrayList();
    public final List<Engine.T> lib = new ArrayList();
    public final Map<String, Engine.T> byUri = new HashMap();
    public final Set<String> fav = new LinkedHashSet();
    public final Set<String> hidden = new HashSet();
    public final LinkedList<String> recent = new LinkedList<>();
    public final Map<String, List<String>> pls = new LinkedHashMap();
    public final Map<String, List<Engine.T>> albums = new TreeMap(String.CASE_INSENSITIVE_ORDER);
    public final Map<String, List<Engine.T>> artists = new TreeMap(String.CASE_INSENSITIVE_ORDER);
    View[] pages = new View[7];
    TextView[] navT = new TextView[7];
    ImageView[] navI = new ImageView[7];
    final List<View> stack = new ArrayList();
    final List<Runnable> ticks = new ArrayList();
    final List<Runnable> refreshers = new ArrayList();
    final List<BaseAdapter> ads = new ArrayList();
    final HashSet<String> asked = new HashSet<>();
    int shown = -2;
    Runnable tick = new Runnable() {
        @Override
        public void run() {
            Iterator it = new ArrayList(Main.this.ticks).iterator();
            while (it.hasNext()) {
                try {
                    ((Runnable) it.next()).run();
                } catch (Throwable th) {
                }
            }
            try {
                // 7.6: drive the mini player's progress strip (was never updated)
                if (Main.this.miniProg != null && Main.this.e != null) {
                    long d = Main.this.e.durMs;
                    Main.this.miniProg.setScaleX(d > 0 ? Math.max(0.0f, Math.min(1.0f, ((float) Main.this.e.curPos()) / ((float) d))) : 0.0f);
                }
            } catch (Throwable th2) {
            }
            Main.this.h.postDelayed(this, 120L);
        }
    };

    final class Scan implements Runnable {
        final Main a;

        Scan(Main main) {
            this.a = main;
        }

        @Override
        public void run() {
            Main main = this.a;
            try {
                main.scanNow();
            } catch (Exception e) {
                main.scanFailed = true;
                Log.e("AuraPlayer", "Library scan failed", e);
            }
            main.h.post(new ScanDone(main));
        }
    }

    final class ScanDone implements Runnable {
        final Main a;

        ScanDone(Main main) {
            this.a = main;
        }

        @Override
        public void run() {
            Main main = this.a;
            main.scanRunning = false;
            if (main.isFinishing() || main.isDestroyed()) {
                return;
            }
            main.index();
            if (main.scanFailed) {
                Toast.makeText(main, "Some library content could not be scanned. Check folder access and rescan.", 1).show();
            }
        }
    }

    /** Recursively scans a picked folder tree for audio files. */
    void addFolder(Uri uri, String str, int i, Set set) {
        if (str == null || i >= 32) {
            return;
        }
        Cursor query = getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(uri, str), new String[]{"document_id", "_display_name", "mime_type"}, null, null, null);
        if (query == null) {
            throw new IllegalStateException("The selected folder could not be queried");
        }
        while (query.moveToNext()) {
            String string = query.getString(0);
            String string2 = query.getString(1);
            String string3 = query.getString(2);
            if (string != null && string3 != null) {
                if ("vnd.android.document/directory".equals(string3)) {
                    addFolder(uri, string, i + 1, set);
                    query = query;
                } else if (string3.startsWith("audio/") || Dxd.looksWav(string2) || Dsd.looksDsd(string2) || FfDec.looks(string2)) {
                    Uri buildDocumentUriUsingTree = DocumentsContract.buildDocumentUriUsingTree(uri, string);
                    String uri2 = buildDocumentUriUsingTree.toString();
                    if (!set.contains(uri2)) {
                        set.add(uri2);
                        Engine.T t = new Engine.T();
                        t.u = buildDocumentUriUsingTree;
                        t.title = string2 != null ? string2.replaceAll("\\.[^.]+$", "") : "Audio file";
                        t.artist = "Unknown artist";
                        t.added = System.currentTimeMillis() / 1000;
                        MediaMetadataRetriever mediaMetadataRetriever = new MediaMetadataRetriever();
                        boolean bigWav = string2 != null && ((Dxd.looksWav(string2) && !string2.toLowerCase().endsWith(".wav")) || Dsd.looksDsd(string2));
                        try {
                            if (bigWav) {
                                throw new Exception("RF64/BW64/Wave64: header is read by Aura itself");
                            }
                            mediaMetadataRetriever.setDataSource(this, buildDocumentUriUsingTree);
                            String extractMetadata = mediaMetadataRetriever.extractMetadata(9);
                            if (extractMetadata != null) {
                                t.dur = Long.parseLong(extractMetadata);
                            }
                            String extractMetadata2 = mediaMetadataRetriever.extractMetadata(2);
                            if (extractMetadata2 != null) {
                                t.artist = extractMetadata2;
                            }
                            String extractMetadata3 = mediaMetadataRetriever.extractMetadata(1);
                            if (extractMetadata3 != null) {
                                t.album = extractMetadata3;
                            }
                            releaseQuietly(mediaMetadataRetriever);
                        } catch (Exception e) {
                            releaseQuietly(mediaMetadataRetriever);
                        }
                        if (Dxd.looksWav(string2)) {
                            Dxd.applyInfo(this, t);
                        } else if (Dsd.looksDsd(string2)) {
                            Dxd.applyDsdInfo(this, t);
                        }
                        this.all.add(t);
                    }
                }
            }
        }
        query.close();
    }

    /** MediaMetadataRetriever.release() is declared "throws IOException" by some SDK stubs; the real framework never throws it. */
    static void releaseQuietly(MediaMetadataRetriever r) {
        try {
            r.release();
        } catch (Exception ignored) {
        }
    }

    /** Forgets saved music folders. */
    void clearFolders() {
        Iterator<String> it = this.sp.getStringSet("music_folders", new HashSet()).iterator();
        while (it.hasNext()) {
            try {
                getContentResolver().releasePersistableUriPermission(Uri.parse(it.next()), 3);
            } catch (SecurityException e) {
            }
        }
        this.sp.edit().putStringSet("music_folders", new HashSet()).apply();
        scan();
    }

    /** Opens the system folder picker. */
    void pickFolder() {
        Intent pick = new Intent("android.intent.action.OPEN_DOCUMENT_TREE");
        pick.addFlags(1 | 2 | 64); // read + write + persistable (write is used by the WAV tag editor)
        startActivityForResult(pick, 3);
    }

    /** Persists read access to a picked folder. */
    void saveFolder(Uri uri, Intent intent) {
        int flags = intent.getFlags() & 3;
        if ((flags & 1) == 0) {
            Log.e("AuraPlayer", "Music folder picker did not grant read access");
            Toast.makeText(this, "The selected folder did not grant read access.", 1).show();
            return;
        }
        try {
            try {
                getContentResolver().takePersistableUriPermission(uri, flags);
            } catch (RuntimeException e0) {
                getContentResolver().takePersistableUriPermission(uri, 1); // read-only fallback
            }
            HashSet hashSet = new HashSet(this.sp.getStringSet("music_folders", new HashSet()));
            hashSet.add(uri.toString());
            this.sp.edit().putStringSet("music_folders", hashSet).apply();
        } catch (RuntimeException e) {
            Log.e("AuraPlayer", "Could not persist music-folder access", e);
            Toast.makeText(this, "Could not save music-folder access. Select the folder again.", 1).show();
        }
    }

    /** Starts a background library scan. */
    void scan() {
        ExecutorService executorService = this.scanEx;
        if (executorService == null || this.scanRunning) {
            return;
        }
        this.scanRunning = true;
        executorService.execute(new Scan(this));
    }

    /** Scans saved folders. */
    void scanFolders() {
        Set<String> stringSet = this.sp.getStringSet("music_folders", new HashSet());
        HashSet hashSet = new HashSet();
        Iterator<Engine.T> it = this.all.iterator();
        while (it.hasNext()) {
            hashSet.add(it.next().u.toString());
        }
        for (String str : stringSet) {
            try {
                Uri parse = Uri.parse(str);
                addFolder(parse, DocumentsContract.getTreeDocumentId(parse), 0, hashSet);
            } catch (Exception e) {
                this.scanFailed = true;
                Log.e("AuraPlayer", str, e);
            }
        }
    }

    /** Shows what was added and fixed once after a first install or an update (also covers skipped versions). */
    void showWhatsNew62() {
        final SharedPreferences sharedPreferences = this.sp;
        if (sharedPreferences == null) {
            return;
        }
        int cur = 0;
        try {
            cur = (int) getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
        } catch (Throwable th) {
        }
        final int seen = sharedPreferences.getInt("changelog_seen", 0);
        if (cur <= 0 || cur <= seen) {
            return;
        }
        final int curF = cur;
        List<Changelog.Rel> rels = new ArrayList<>();
        for (Changelog.Rel r : Changelog.ALL) {
            if (r.code <= cur && (seen == 0 ? rels.isEmpty() : r.code > seen)) {
                rels.add(r);
            }
        }
        if (rels.isEmpty()) {
            sharedPreferences.edit().putInt("changelog_seen", cur).apply();
            return;
        }
        final String body = Changelog.text(rels);
        final String title = seen == 0 ? "WELCOME TO AMP.C " + rels.get(0).ver : "UPDATED TO " + rels.get(0).ver;
        this.h.postDelayed(new java.lang.Runnable() { @Override public void run() {
            try {
                Y.msg(title, body);
                sharedPreferences.edit().putInt("changelog_seen", curF).apply();
            } catch (Throwable th2) {
            }
        } }, 700L);
    }

    /** Drawable resource id by name. */
    public int rid(String str) {
        return getResources().getIdentifier(str, "drawable", getPackageName());
    }

    /** Formats milliseconds as m:ss. */
    public String fmt(long j) {
        long j2 = j / 1000;
        return (j2 / 60) + ":" + String.format("%02d", Long.valueOf(j2 % 60));
    }

    /** True if audio permission is granted. */
    boolean permOk() {
        return checkSelfPermission("android.permission.READ_MEDIA_AUDIO") == 0;
    }

    /** Activity entry: installs crash handler, loads theme/prefs, builds UI. */
    @Override
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        I = this;
        YtSession.source = YtAuth::cookie;
        Crash.install(this);
        try {
            init();
        } catch (Throwable th) {
            fatal(th);
        }
    }

    /** Shows a startup error screen. */
    void fatal(Throwable th) {
        String trace = Crash.trace(th);
        try {
            Crash.write(this, "Startup error:\n" + trace);
        } catch (Throwable th2) {
        }
        TextView textView = new TextView(this);
        textView.setText("AMP.C couldn’t start.\n\nPlease send a screenshot of this to Claude:\n\n" + trace);
        Th.tc(textView, Y.LF);
        textView.setTextSize(12.0f);
        textView.setPadding(40, 140, 40, 40);
        textView.setTextIsSelectable(true);
        ScrollView scrollView = new ScrollView(this);
        Th.bc(scrollView, -16247798);
        scrollView.addView(textView);
        setContentView(scrollView);
    }

    /** Loads state and builds the interface. */
    void init() {
        this.d = getResources().getDisplayMetrics().density;
        this.scrW = getResources().getDisplayMetrics().widthPixels;
        this.scrH = getResources().getDisplayMetrics().heightPixels;
        SharedPreferences sharedPreferences = getSharedPreferences("p", 0);
        this.sp = sharedPreferences;
        Th.load(sharedPreferences);
        Px.load(sharedPreferences);
        Fx.load(sharedPreferences);
        this.h = new Handler(Looper.getMainLooper());
        Upd.start();
        this.ex = Executors.newFixedThreadPool(2);
        this.scanEx = Executors.newSingleThreadExecutor();
        if (Engine.I == null) {
            Engine.I = new Engine(this);
        }
        this.e = Engine.I;
        this.e.bp = this.sp.getBoolean("bp", true);
        this.e.vol = this.sp.getInt("vol", 100) / 100.0f;
        this.e.shuffle = this.sp.getBoolean("shuf", false);
        Engine engine = this.e;
        int i = this.sp.getInt("rep", 0);
        if (i < 0 || i > 2) {
            i = 0;
        }
        engine.repeat = i;
        try {
            String[] split = this.sp.getString("eq", "0,0,0,0,0,0,0,0,0,0").split(",");
            for (int i2 = 0; i2 < 10; i2++) {
                this.e.eq[i2] = Float.parseFloat(split[i2]);
            }
        } catch (Throwable th) {
        }
        this.e.eqOn = this.sp.getBoolean("eqOn", false);
        this.e.eqVer++;
        this.e.pre = this.sp.getInt("pre", 12) - 12;
        this.e.bal = (this.sp.getInt("bal", 100) - 100) / 100.0f;
        this.e.width = this.sp.getInt("wid", 100) / 100.0f;
        this.e.mono = this.sp.getBoolean("mono", false);
        this.e.swap = this.sp.getBoolean("swap", false);
        this.e.xfeed = this.sp.getBoolean("xf", false);
        this.e.inv = this.sp.getBoolean("inv", false);
        Ui.fftN = this.sp.getInt("fft", 2048);
        Ui.peakHold = this.sp.getBoolean("ph", true);
        Ui.reduceMotion = this.sp.getBoolean("rm", false);
        Hp.enabled = this.sp.getBoolean("haptic", true);
        sortM = this.sp.getInt("sort", 0);
        applyPerf();
        load(this.fav, "fav");
        load(this.hidden, "hid");
        loadList(this.recent, "rec");
        Bt.start(this);   // 12.5: after the saved EQ is loaded, so a headphone profile can apply on top
        loadPls();
        getWindow().setBackgroundDrawable(new ColorDrawable(-7432044));
        build();
        try {
            WindowInsetsController insetsController = getWindow().getInsetsController();
            if (insetsController != null) {
                insetsController.setSystemBarsAppearance(24, 24);
            }
        } catch (Throwable th2) {
        }
        restoreQueue();
        if (permOk()) {
            scan();
            askNotif();
        } else {
            askPerm();
        }
        this.e.onChange = new java.lang.Runnable() { @Override public void run() {
            Main.this.refresh();
        } };
        refresh();
        this.h.post(this.tick);
        final String last = Crash.last(this);
        if (last != null) {
            this.h.postDelayed(new java.lang.Runnable() { @Override public void run() {
                Y.msg("LAST CRASH REPORT", last);
            } }, 700L);
        }
    }

    /** Cleans up listeners. */
    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (this.e != null) {
            this.e.onChange = null;
        }
        if (this.h != null) {
            this.h.removeCallbacks(this.tick);
        }
        if (this.ex != null) {
            this.ex.shutdownNow();
        }
        if (this.scanEx != null) {
            this.scanEx.shutdownNow();
        }
        if (I == this) {
            I = null;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        Upd.onPause();
    }

    /** Refreshes UI state. */
    @Override
    protected void onResume() {
        super.onResume();
        if (this.e != null && permOk() && this.all.isEmpty()) {
            scan();
        }
        showWhatsNew62();
        Upd.onResume();
        sweepOverlay();
        if (this.h != null) {
            // og62: restart the UI tick if the system dropped it while the app was in the background
            this.h.removeCallbacks(this.tick);
            this.h.post(this.tick);
            this.h.postDelayed(new Runnable() { @Override public void run() {
                sweepOverlay();
            } }, 450L);
        }
    }

    @Override
    public void onRequestPermissionsResult(int i, String[] strArr, int[] iArr) {
        if (i == 2) {
            // notification permission answered: (re)start the media service so the shade/lock-screen player appears
            if (notifOk() && this.e.cur() != null) {
                try {
                    startForegroundService(new Intent(this, (Class<?>) PlayerService.class));
                } catch (Throwable th) {
                }
            }
            return;
        }
        if (i == 7) {
            Bt.update();
            Bt.readCodec();
            return;
        }
        scan();
    }

    /** True when the app may post notifications (always true below Android 13). */
    boolean notifOk() {
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0) {
            return false;
        }
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(android.app.NotificationManager.class);
            if (!nm.areNotificationsEnabled()) {
                return false;
            }
            android.app.NotificationChannel ch = nm.getNotificationChannel("aura");
            return ch == null || ch.getImportance() != 0;
        } catch (Throwable th) {
            return true;
        }
    }

    boolean notifAsked;

    /** Asks for POST_NOTIFICATIONS on its own (the media notification / lock-screen player needs it). */
    void askNotif() {
        try {
            if (notifOk()) {
                return;
            }
            boolean granted = checkSelfPermission("android.permission.POST_NOTIFICATIONS") == 0;
            if (!granted && !this.notifAsked && (!this.sp.getBoolean("na", false) || shouldShowRequestPermissionRationale("android.permission.POST_NOTIFICATIONS"))) {
                this.notifAsked = true;
                this.sp.edit().putBoolean("na", true).apply();
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
            } else if (!this.notifAsked) {
                // denied for good, or the app / "Playback" channel is switched off: open the notification settings (once per launch)
                this.notifAsked = true;
                flash("TURN ON NOTIFICATIONS (AND THE PLAYBACK CHANNEL) FOR THE LOCK-SCREEN PLAYER");
                startActivity(new Intent("android.settings.APP_NOTIFICATION_SETTINGS").putExtra("android.provider.extra.APP_PACKAGE", getPackageName()));
            }
        } catch (Throwable th) {
        }
    }

    /** Requests runtime permissions. */
    void askPerm() {
        if (!permOk()) {
            if (!this.sp.getBoolean("pa", false) || shouldShowRequestPermissionRationale("android.permission.READ_MEDIA_AUDIO")) {
                this.sp.edit().putBoolean("pa", true).apply();
                requestPermissions(new String[]{"android.permission.READ_MEDIA_AUDIO", "android.permission.POST_NOTIFICATIONS"}, 1);
                return;
            } else {
                try {
                    startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS", Uri.parse("package:" + getPackageName())));
                    return;
                } catch (Throwable th) {
                    return;
                }
            }
        }
        scan();
    }

    /** Applies refresh-rate / animation settings. */
    public void applyPerf() {
        int i = this.sp.getInt("perf", 2);
        Ui.vizFps = i == 0 ? 30 : i == 1 ? 45 : 60;
        if (i == 3) {
            Ui.vizFps = 90;
        }
        pickRefresh();
    }

    /** Dialog to choose the display refresh rate. */
    void pickRefresh() {
        try {
            Display display = getDisplay();
            Display.Mode mode = display.getMode();
            boolean z = this.sp.getInt("perf", 2) == 0;
            Display.Mode[] supportedModes = display.getSupportedModes();
            Display.Mode mode2 = mode;
            for (Display.Mode mode3 : supportedModes) {
                if (mode3.getPhysicalWidth() == mode.getPhysicalWidth() && mode3.getPhysicalHeight() == mode.getPhysicalHeight()) {
                    float refreshRate = mode3.getRefreshRate();
                    if (z) {
                        if (Math.abs(refreshRate - 60.0f) >= 1.5f) {
                        }
                        mode2 = mode3;
                    } else if (refreshRate > mode2.getRefreshRate()) {
                        mode2 = mode3;
                    }
                }
            }
            WindowManager.LayoutParams attributes = getWindow().getAttributes();
            attributes.preferredDisplayModeId = mode2.getModeId();
            getWindow().setAttributes(attributes);
        } catch (Throwable th) {
        }
    }

    void load(Set<String> set, String str) {
        set.clear();
        String string = this.sp.getString(str, "");
        if (string.length() > 0) {
            set.addAll(Arrays.asList(string.split("\n")));
        }
    }

    void loadList(List<String> list, String str) {
        list.clear();
        String string = this.sp.getString(str, "");
        if (string.length() > 0) {
            list.addAll(Arrays.asList(string.split("\n")));
        }
    }

    void save(String str, Collection<String> collection) {
        StringBuilder sb = new StringBuilder();
        Iterator<String> it = collection.iterator();
        while (it.hasNext()) {
            sb.append(sb.length() > 0 ? "\n" : "").append(it.next());
        }
        this.sp.edit().putString(str, sb.toString()).apply();
    }

    /** Loads playlists from preferences. */
    void loadPls() {
        this.pls.clear();
        String string = this.sp.getString("pl", "");
        if (string.length() == 0) {
            return;
        }
        for (String str : string.split("\n")) {
            String[] split = str.split("\t");
            if (split.length >= 1 && split[0].length() > 0) {
                ArrayList arrayList = new ArrayList();
                for (int i = 1; i < split.length; i++) {
                    arrayList.add(split[i]);
                }
                this.pls.put(split[0], arrayList);
            }
        }
    }

    /** Saves playlists. */
    public void savePls() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, List<String>> entry : this.pls.entrySet()) {
            sb.append(sb.length() > 0 ? "\n" : "").append(entry.getKey().replace('\t', ' '));
            Iterator<String> it = entry.getValue().iterator();
            while (it.hasNext()) {
                sb.append('\t').append(it.next());
            }
        }
        this.sp.edit().putString("pl", sb.toString()).apply();
    }

    static String enc(Engine.T t) {
        return t.u + "\t" + t.title.replace('\t', ' ') + "\t" + t.artist.replace('\t', ' ') + "\t" + t.album.replace('\t', ' ') + "\t" + t.dur;
    }

    /** Persists the queue. */
    public void saveQueue() {
        StringBuilder sb = new StringBuilder();
        Iterator<Engine.T> it = this.e.list.iterator();
        while (it.hasNext()) {
            sb.append(sb.length() > 0 ? "\n" : "").append(enc(it.next()));
        }
        this.sp.edit().putString("q", sb.toString()).putInt("qi", this.e.idx).apply();
    }

    /** Restores the saved queue. */
    void restoreQueue() {
        if (this.e.list.isEmpty()) {
            String string = this.sp.getString("q", "");
            if (string.length() != 0) {
                String[] split = string.split("\n");
                for (String str : split) {
                    String[] split2 = str.split("\t", -1);
                    if (split2.length >= 5) {
                        Engine.T t = new Engine.T();
                        t.u = Uri.parse(split2[0]);
                        t.title = split2[1];
                        t.artist = split2[2];
                        t.album = split2[3];
                        try {
                            t.dur = Long.parseLong(split2[4]);
                        } catch (Exception e) {
                        }
                        this.e.list.add(t);
                    }
                }
                int i = this.sp.getInt("qi", -1);
                if (i < 0 || i >= this.e.list.size()) {
                    return;
                }
                this.e.idx = i;
                this.e.paused = true;
                this.e.over = true;
                this.e.durMs = this.e.list.get(i).dur;
            }
        }
    }

    /** Records a recently played track. */
    public void addRecent(Engine.T t) {
        this.recent.remove(t.u.toString());
        this.recent.addFirst(t.u.toString());
        while (this.recent.size() > 40) {
            this.recent.removeLast();
        }
        save("rec", this.recent);
    }

    /** Scans MediaStore for audio. */
    void scanNow() {
        this.scanFailed = false;
        if (permOk()) {
            this.all.clear();
            Cursor query = getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, new String[]{"_id", "title", "artist", "duration", "date_added", "album", "_display_name"}, this.sp.getBoolean("exclude_whatsapp", false) ? "((is_music!=0 OR duration>=60000) AND (relative_path IS NULL OR LOWER(relative_path) NOT LIKE '%whatsapp%')) OR LOWER(_display_name) LIKE '%.rf64' OR LOWER(_display_name) LIKE '%.w64' OR LOWER(_display_name) LIKE '%.bw64' OR LOWER(_display_name) LIKE '%.dsf' OR LOWER(_display_name) LIKE '%.dff'" : "is_music!=0 OR duration>=60000 OR LOWER(_display_name) LIKE '%.rf64' OR LOWER(_display_name) LIKE '%.w64' OR LOWER(_display_name) LIKE '%.bw64' OR LOWER(_display_name) LIKE '%.dsf' OR LOWER(_display_name) LIKE '%.dff'", null, "title");
            if (query != null) {
                while (query.moveToNext()) {
                    try {
                        Engine.T t = new Engine.T();
                        t.u = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, query.getLong(0));
                        t.title = query.getString(1) == null ? "Unknown" : query.getString(1);
                        String string = query.getString(2);
                        if (string == null || string.equals("<unknown>")) {
                            string = "Unknown artist";
                        }
                        t.artist = string;
                        t.dur = query.getLong(3);
                        t.added = query.getLong(4);
                        String string2 = query.getString(5);
                        if (string2 == null || string2.equals("<unknown>")) {
                            string2 = "";
                        }
                        t.album = string2;
                        if (Dxd.looksWav(query.getString(6))) {
                            Dxd.applyInfo(this, t);
                        } else if (Dsd.looksDsd(query.getString(6))) {
                            Dxd.applyDsdInfo(this, t);
                        }
                        this.all.add(t);
                    } catch (Exception e) {
                        this.scanFailed = true;
                        Log.e("AuraPlayer", "Skipping an unreadable MediaStore row", e);
                    }
                }
                query.close();
            }
            scanFolders();
            return;
        }
        scanFolders();
    }

    /** Builds albums/artists/folders indexes. */
    public void index() {
        if (this.scanRunning) {
            return;
        }
        this.lib.clear();
        this.byUri.clear();
        this.albums.clear();
        this.artists.clear();
        for (Engine.T t : this.all) {
            this.byUri.put(t.u.toString(), t);
            if (!this.hidden.contains(t.u.toString())) {
                this.lib.add(t);
                if (t.album.length() > 0) {
                    List<Engine.T> list = this.albums.get(t.album);
                    if (list == null) {
                        Map<String, List<Engine.T>> map = this.albums;
                        String str = t.album;
                        list = new ArrayList<>();
                        map.put(str, list);
                    }
                    list.add(t);
                }
                List<Engine.T> list2 = this.artists.get(t.artist);
                if (list2 == null) {
                    Map<String, List<Engine.T>> map2 = this.artists;
                    String str2 = t.artist;
                    list2 = new ArrayList<>();
                    map2.put(str2, list2);
                }
                list2.add(t);
            }
        }
        renderLib();
    }

    /** Sorts tracks by the current sort mode. */
    public List<Engine.T> sorted(List<Engine.T> list) {
        ArrayList arrayList = new ArrayList(list);
        if (sortM == 3) {
            Collections.sort(arrayList, new Comparator<Engine.T>() {
                @Override
                public int compare(Engine.T t, Engine.T t2) {
                    return Integer.compare(Fmt.kbps(t2), Fmt.kbps(t));
                }
            });
        } else if (sortM == 1) {
            Collections.sort(arrayList, new Comparator<Engine.T>() {
                @Override
                public int compare(Engine.T t, Engine.T t2) {
                    return Long.compare(t2.added, t.added);
                }
            });
        } else if (sortM == 2) {
            Collections.sort(arrayList, new Comparator<Engine.T>() {
                @Override
                public int compare(Engine.T t, Engine.T t2) {
                    return Long.compare(t2.dur, t.dur);
                }
            });
        } else {
            Collections.sort(arrayList, new Comparator<Engine.T>() {
                @Override
                public int compare(Engine.T t, Engine.T t2) {
                    return t.title.compareToIgnoreCase(t2.title);
                }
            });
        }
        return arrayList;
    }

    /** Maps stored track ids to tracks. */
    public List<Engine.T> resolve(Collection<String> collection) {
        ArrayList arrayList = new ArrayList();
        for (String str : collection) {
            Engine.T t = this.byUri.get(str);
            if (t != null && !this.hidden.contains(str)) {
                arrayList.add(t);
            }
        }
        return arrayList;
    }

    /** Lazily loads cover art for a list row. */
    public void lazy(final Engine.T t, final int i) {
        if (this.asked.add(t.u + "#" + i)) {
            this.ex.execute(new java.lang.Runnable() { @Override public void run() {
                if (Main.this.e.art(t.u, i) != null) {
                    Main.this.h.post(new java.lang.Runnable() { @Override public void run() {
                        Main.this.redraw();
                    } });
                }
            } });
        }
    }

    /** Redraws visible lists. */
    public void redraw() {
        if (this.redrawPending) {
            return;
        }
        this.redrawPending = true;
        this.h.postDelayed(new java.lang.Runnable() { @Override public void run() {
            Main.this.redrawPending = false;
            Iterator<BaseAdapter> it = Main.this.ads.iterator();
            while (it.hasNext()) {
                it.next().notifyDataSetChanged();
            }
            Main.this.refresh();
        } }, 80L);
    }

    /** Sets cover art on an ImageView (natural colours; not tinted). */
    public void setArt(ImageView imageView, Engine.T t, int i) {
        Bitmap cached = this.e.cached(t.u, i);
        if (cached != null) {
            Th.art(imageView);
            imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            imageView.setImageBitmap(cached);
            imageView.setPadding(0, 0, 0, 0);
            return;
        }
        imageView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        imageView.setImageResource(rid("ic_lib"));
        Th.cf(imageView, Y.INK2);
        int dp = Y.dp(10.0f);
        imageView.setPadding(dp, dp, dp, dp);
        lazy(t, i);
    }

    /** Creates a rounded cover-art view. */
    public ImageView artView(int i, float f) {
        ImageView imageView = new ImageView(this);
        final int dp = Y.dp(f);
        imageView.setClipToOutline(true);
        imageView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp);
            }
        });
        imageView.setBackground(Y.g(new int[]{Y.G1, Y.G3}, f, Y.GD));
        if (i > 0) {
            imageView.setLayoutParams(new LinearLayout.LayoutParams(Y.dp(i), Y.dp(i)));
        }
        return imageView;
    }

    /** 10.3: observes every touch (never consumes it) to give all tappable views the same press-dip + spring release. */
    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        Mo.track(this.root, ev);
        return super.dispatchTouchEvent(ev);
    }

    /** Builds the root layout, mini player and bottom navigation. */
    void build() {
        this.root = new FrameLayout(this);
        FrameLayout frameLayout = this.root;
        frameLayout.setBackground(Y.g(new int[]{Y.S2, -7432044}, 0.0f, 0));
        Th.root(frameLayout);
        this.shell = Y.col();
        this.body = new FrameLayout(this);
        this.shell.addView(this.body, new LinearLayout.LayoutParams(-1, 0, 1.0f));
        this.pages[0] = Pl.home();
        this.pages[1] = libraryPage();
        this.pages[2] = Scr.analyze();
        this.pages[3] = StreamUi.page();
        this.pages[4] = Fx.studio();
        this.pages[5] = Scr.settings();
        this.pages[6] = AiUi.page();
        for (View view : this.pages) {
            this.body.addView(view, new FrameLayout.LayoutParams(-1, -1));
        }
        this.mini = new Ui.Panel(this, 0, false, 10.0f);
        LinearLayout row = Y.row();
        row.setPadding(Y.dp(8.0f), Y.dp(6.0f), Y.dp(6.0f), Y.dp(8.0f));
        this.miniArt = artView(40, 8.0f);
        row.addView(this.miniArt);
        LinearLayout col = Y.col();
        col.setPadding(Y.dp(10.0f), 0, Y.dp(6.0f), 0);
        this.miniT = Y.line("", 14.0f, Y.INK, false);
        this.miniT.setTypeface(Typeface.DEFAULT_BOLD);
        this.miniA = Y.line("", 12.0f, Y.INK2, false);
        col.addView(this.miniT);
        col.addView(this.miniA, Y.lp(-1, -2, 1.0f));
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1.0f));
        this.miniPlay = Y.ibtn("ic_play", 38, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view2) {
            Main.this.e.toggle();
        } });
        row.addView(this.miniPlay);
        ImageView ibtn = Y.ibtn("ic_next", 38, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view2) {
            Main.this.e.next();
        } });
        ((LinearLayout.LayoutParams) ibtn.getLayoutParams()).leftMargin = Y.dp(6.0f);
        row.addView(ibtn);
        this.mini.addView(row);
        this.miniProg = new View(this);
        Th.bc(this.miniProg, Y.GD);
        this.miniProg.setPivotX(0.0f);
        this.miniProg.setScaleX(0.0f);
        this.mini.addView(this.miniProg, new FrameLayout.LayoutParams(-1, Y.dp(3.0f), 80));
        this.mini.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view2) {
            Main.this.push(Pl.player());
        } });
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
        layoutParams.setMargins(Y.dp(8.0f), Y.dp(4.0f), Y.dp(8.0f), 0);
        this.shell.addView(this.mini, layoutParams);
        Mo.Pill navPill = new Mo.Pill(this);
        navPill.setGravity(16);
        this.nav = navPill;
        Y.silver(this.nav, 0.0f);
        navPill.setPillDrawable(Y.gd(new int[]{Y.G1, Y.G2, Y.G3}, 10.0f, Y.GD, true));
        this.nav.setPadding(Y.dp(6.0f), Y.dp(5.0f), Y.dp(6.0f), Y.dp(5.0f));
        String[] strArr = {"Home", "Library", "Analyze", "Stream", "DSP", "Settings", "AI"};
        String[] strArr2 = {"ic_home", "ic_lib", "ic_wave", "ic_stream", "ic_sliders", "ic_gear", "ic_ai"};
        for (int i_ = 0; i_ < 7; i_++) {
            final int i = i_;
            LinearLayout col2 = Y.col();
            col2.setGravity(1);
            col2.setPadding(0, Y.dp(6.0f), 0, Y.dp(5.0f));
            this.navI[i] = Y.ic(strArr2[i], 22, Y.INK);
            this.navT[i] = Y.t(strArr[i], 9.0f, Y.INK, true);
            this.navT[i].setSingleLine(true);
            this.navT[i].setLetterSpacing(0.0f);
            this.navT[i].setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            col2.addView(this.navI[i]);
            col2.addView(this.navT[i], Y.lp(-1, -2, 4.0f));
            col2.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view2) {
                Main.this.show(i);
            } });
            this.nav.addView(col2, new LinearLayout.LayoutParams(0, -2, 1.0f));
        }
        navPill.setDrag(new Mo.Pill.Drag() {
            @Override
            public void hover(int i) {
                Mo.iconPop(Main.this.navI[i], !Ui.reduceMotion);
            }

            @Override
            public void drop(int i) {
                if (i == Main.tab) {
                    ((Mo.Pill) Main.this.nav).select(i, true);
                } else {
                    Main.this.show(i);
                }
            }
        });
        this.shell.addView(this.nav);
        this.nav.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                fitNavLabels();
            }
        });
        this.root.addView(this.shell, new FrameLayout.LayoutParams(-1, -1));
        this.ov = new FrameLayout(this);
        this.root.addView(this.ov, new FrameLayout.LayoutParams(-1, -1));
        this.flashV = Y.t("", 13.0f, Y.LF, true);
        Y.lcd(this.flashV, 10.0f);
        this.flashV.setPadding(Y.dp(14.0f), Y.dp(9.0f), Y.dp(14.0f), Y.dp(9.0f));
        this.flashV.setAlpha(0.0f);
        FrameLayout.LayoutParams layoutParams2 = new FrameLayout.LayoutParams(-2, -2, 81);
        layoutParams2.bottomMargin = Y.dp(150.0f);
        this.root.addView(this.flashV, layoutParams2);
        this.root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View view2, WindowInsets windowInsets) {
                Insets insets = windowInsets.getInsets(WindowInsets.Type.systemBars());
                Main.this.root.setPadding(0, insets.top, 0, insets.bottom);
                return WindowInsets.CONSUMED;
            }
        });
        setContentView(this.root);
        fastestRefresh();
        show(tab);
        registerBack();
        if (Mo.themeFade) {
            Mo.themeFade = false;
            Mo.reveal(this.root);
        }
    }

    /** One shared size for all seven labels: the largest (up to 9sp) at which the longest one fits its tab on one line. */
    private void fitNavLabels() {
        float max = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 9f, getResources().getDisplayMetrics());
        float size = max;
        for (TextView label : this.navT) {
            int room = label.getWidth() - Y.dp(3.0f);
            if (room <= 0) {
                return;
            }
            android.graphics.Paint paint = new android.graphics.Paint(label.getPaint());
            paint.setTextSize(max);
            float wide = paint.measureText(label.getText().toString().toUpperCase(java.util.Locale.US));
            if (wide > room) {
                size = Math.min(size, max * room / wide);
            }
        }
        final float fit = size;
        this.nav.post(new Runnable() {
            @Override
            public void run() {
                for (TextView label : navT) {
                    if (Math.abs(label.getTextSize() - fit) > 0.5f) {
                        label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, fit);
                    }
                }
            }
        });
    }

    /** 18.5: ask for the screen's highest refresh rate so motion is as smooth as the panel allows. */
    private void fastestRefresh() {
        try {
            float best = 0f;
            for (android.view.Display.Mode mode : getDisplay().getSupportedModes()) {
                best = Math.max(best, mode.getRefreshRate());
            }
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.preferredRefreshRate = best;
            getWindow().setAttributes(lp);
        } catch (Throwable ignored) {
            // keeps the system's choice
        }
    }

    /** Final state of the tab pages: only the current one is visible and every page is back at rest (no offset, full alpha). */
    void settlePages() {
        for (int i = 0; i < 7; i++) {
            View v = this.pages[i];
            if (i == tab) {
                v.setVisibility(0);
                continue;
            }
            v.animate().cancel();
            v.setVisibility(8);
            v.setTranslationX(0.0f);
            v.setAlpha(1.0f);
        }
    }

    /** Switches bottom-navigation tab. 10.3: pages slide in the direction of the tab order, the nav pill slides to the new tab. */
    public void show(int i) {
        final int from = tab;
        boolean z = i != from;
        tab = i;
        if (from == 6 && z) {
            AiUi.leave();
        }
        boolean anim = z && !Ui.reduceMotion;
        for (int i2 = 0; i2 < 7; i2++) {
            Th.tc(this.navT[i2], Y.INK);
            Mo.iconPop(this.navI[i2], i2 == i && !Ui.reduceMotion);
        }
        ((Mo.Pill) this.nav).select(i, anim);
        if (anim) {
            Mo.swapPages(this.pages[from], this.pages[i], i > from ? 1 : -1, this.scrW, new java.lang.Runnable() { @Override public void run() {
                Main.this.settlePages();
            } });
            Mo.cascade(this.pages[i]);
            for (int i3 = 0; i3 < 7; i3++) {
                if (i3 != from && i3 != i) {
                    this.pages[i3].setVisibility(8);
                }
            }
        } else {
            settlePages();
        }
        while (!this.stack.isEmpty()) {
            pop();
        }
    }

    /** Pushes a screen onto the back stack. 10.3: iOS-style slide over, the screen below moves back a little (parallax). */
    public void push(View view) {
        Y.silver(view, 0.0f);
        view.setBackground(Y.g(new int[]{Y.S2, -7432044}, 0.0f, 0));
        view.setClickable(true);
        View under = this.stack.isEmpty() ? this.shell : this.stack.get(this.stack.size() - 1);
        this.ov.addView(view, new FrameLayout.LayoutParams(-1, -1));
        this.stack.add(view);
        if (!Ui.reduceMotion) {
            Mo.pushIn(view, under, this.scrW);
            Mo.cascade(view);
        }
    }

    /**
     * og62: swaps the top screen for a freshly built one with NO slide animation. Screens that rebuild themselves (8D, Reverb,
     * the Stream queue) used to pop() and push(), so every tap replayed two slide animations and, with fast taps, left several
     * half-finished screens stacked on top of each other (the glitch, and sometimes an invisible layer that swallowed taps).
     * The scroll position is kept, so a preset change does not jump back to the top.
     */
    public void replaceTop(final View nv) {
        if (this.stack.isEmpty()) {
            push(nv);
            return;
        }
        final View old = this.stack.get(this.stack.size() - 1);
        int sy = 0;
        android.widget.ScrollView osv = findScroll(old);
        if (osv != null) {
            sy = osv.getScrollY();
        }
        old.animate().cancel();
        Y.silver(nv, 0.0f);
        nv.setBackground(Y.g(new int[]{Y.S2, -7432044}, 0.0f, 0));
        nv.setClickable(true);
        int idx = this.ov.indexOfChild(old);
        this.ov.removeView(old);
        this.ov.addView(nv, idx >= 0 ? idx : this.ov.getChildCount(), new FrameLayout.LayoutParams(-1, -1));
        this.stack.set(this.stack.size() - 1, nv);
        nv.setTranslationX(0.0f);
        nv.setAlpha(1.0f);
        final android.widget.ScrollView nsv = findScroll(nv);
        final int fy = sy;
        if (nsv != null && fy > 0) {
            nsv.post(new Runnable() { @Override public void run() {
                nsv.scrollTo(0, fy);
            } });
        }
    }

    private static android.widget.ScrollView findScroll(View v) {
        if (v instanceof android.widget.ScrollView) {
            return (android.widget.ScrollView) v;
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                android.widget.ScrollView r = findScroll(g.getChildAt(i));
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    /**
     * og62: after coming back to the app, any layer on the overlay that is no longer in the back stack (a screen whose slide-out
     * was interrupted) is removed, and every screen is put back at rest. An orphan layer is clickable and covers the app, which
     * looks exactly like a frozen app where no button works.
     */
    void sweepOverlay() {
        try {
            for (int i = this.ov.getChildCount() - 1; i >= 0; i--) {
                View c = this.ov.getChildAt(i);
                if (!this.stack.contains(c)) {
                    c.animate().cancel();
                    this.ov.removeViewAt(i);
                }
            }
            for (int i = 0; i < this.stack.size(); i++) {
                View c = this.stack.get(i);
                c.animate().cancel();
                c.setTranslationX(0.0f);
                c.setAlpha(1.0f);
            }
            if (this.shell != null) {
                this.shell.animate().cancel();
                if (this.stack.isEmpty()) {
                    this.shell.setTranslationX(0.0f);
                }
            }
            this.bkView = null;
            this.bkUnder = null;
        } catch (Throwable ignored) {
        }
    }

    /** 10.2: the system Back gesture / button is always handled here, so it can no longer leave the app from a tab or a sub-screen. Registered once in build(). */
    void registerBack() {
        if (this.backOn) {
            return;
        }
        try {
            this.bc = new OnBackAnimationCallback() {
                @Override
                public void onBackStarted(BackEvent backEvent) {
                    Main.this.backStart();
                }

                @Override
                public void onBackProgressed(BackEvent backEvent) {
                    Main.this.backProgress(backEvent.getProgress());
                }

                @Override
                public void onBackCancelled() {
                    Main.this.backCancel();
                }

                @Override
                public void onBackInvoked() {
                    Main.this.bkView = null;
                    Main.this.onBackAction();
                }
            };
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this.bc);
            this.backOn = true;
        } catch (Throwable th) {
        }
    }

    /** 10.3 predictive back: while the Back gesture is dragged, the top screen follows the finger and the screen below slides back in. */
    View bkView;
    View bkUnder;

    void backStart() {
        this.bkView = null;
        this.bkUnder = null;
        if (this.stack.isEmpty() || Ui.reduceMotion) {
            return;
        }
        this.bkView = this.stack.get(this.stack.size() - 1);
        this.bkUnder = this.stack.size() > 1 ? this.stack.get(this.stack.size() - 2) : this.shell;
        this.bkView.animate().cancel();
        this.bkUnder.animate().cancel();
    }

    void backProgress(float p) {
        if (this.bkView == null || this.bkUnder == null) {
            return;
        }
        float e = Math.max(0.0f, Math.min(1.0f, p));
        this.bkView.setTranslationX(e * this.scrW * 0.55f);
        this.bkUnder.setTranslationX(-Mo.parallax(this.scrW) * (1.0f - e));
    }

    void backCancel() {
        View v = this.bkView;
        View u = this.bkUnder;
        this.bkView = null;
        this.bkUnder = null;
        if (v == null || u == null) {
            return;
        }
        v.animate().translationX(0.0f).setStartDelay(0L).setDuration(Mo.d(260L)).setInterpolator(Mo.OUT).start();
        u.animate().translationX(-Mo.parallax(this.scrW)).setStartDelay(0L).setDuration(Mo.d(260L)).setInterpolator(Mo.OUT).start();
    }

    long backAt;

    /** Back: close the top screen; else go to the Home tab; on Home ask once more, then minimise (playback keeps running) instead of closing the app. */
    void onBackAction() {
        if (!this.stack.isEmpty()) {
            pop();
            return;
        }
        if (tab == 3 && StreamUi.back()) {
            return;   // 14.7: one step up inside Stream first
        }
        if (tab != 0) {
            show(0);
            return;
        }
        long now = System.currentTimeMillis();
        if (now - this.backAt < 2000L) {
            this.backAt = 0L;
            moveTaskToBack(true);
        } else {
            this.backAt = now;
            flash("PRESS BACK AGAIN TO MINIMISE");
        }
    }

    /** Pops the back stack. 10.3: the screen slides out to the right and the one below returns. */
    public void pop() {
        if (!this.stack.isEmpty()) {
            final View remove = this.stack.remove(this.stack.size() - 1);
            hideKb();
            View under = this.stack.isEmpty() ? this.shell : this.stack.get(this.stack.size() - 1);
            if (Ui.reduceMotion) {
                remove.animate().cancel();
                this.ov.removeView(remove);
                under.animate().cancel();
                under.setTranslationX(0.0f);
            } else {
                Mo.popOut(remove, under, this.ov, this.scrW);
            }
        }
    }

    public void hideKb() {
        try {
            ((InputMethodManager) getSystemService("input_method")).hideSoftInputFromWindow(this.root.getWindowToken(), 0);
        } catch (Throwable th) {
        }
    }

    int flashSeq;

    /** Shows a short toast-like message. 10.3: it rises in with a soft scale and floats away. */
    public void flash(String str) {
        this.flashV.setText(str);
        final int my = ++this.flashSeq;
        this.flashV.animate().cancel();
        if (Ui.reduceMotion) {
            this.flashV.setAlpha(1.0f);
            this.flashV.setTranslationY(0.0f);
            this.flashV.setScaleX(1.0f);
            this.flashV.setScaleY(1.0f);
            this.flashV.animate().alpha(0.0f).setStartDelay(1100L).setDuration(400L).start();
            return;
        }
        this.flashV.setAlpha(0.0f);
        this.flashV.setTranslationY(Y.dp(14.0f));
        this.flashV.setScaleX(0.94f);
        this.flashV.setScaleY(0.94f);
        this.flashV.animate().alpha(1.0f).translationY(0.0f).scaleX(1.0f).scaleY(1.0f).setStartDelay(0L).setDuration(Mo.d(260L)).setInterpolator(Mo.OUT).start();
        this.flashV.postDelayed(new java.lang.Runnable() { @Override public void run() {
            if (Main.this.flashSeq == my) {
                Main.this.flashV.animate().alpha(0.0f).translationY(-Y.dp(6.0f)).setStartDelay(0L).setDuration(Mo.d(340L)).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            }
        } }, 1350L);
    }

    /** Updates mini player and bound screens. */
    void refresh() {
        Engine.T cur = this.e.cur();
        String str = this.e.paused ? "ic_play" : "ic_pause";
        if (this.miniPlay != null) {
            this.miniPlay.setImageResource(rid(str));
        }
        if (cur != null) {
            boolean miniWasHidden = this.mini.getVisibility() != 0;
            this.mini.setVisibility(0);
            if (miniWasHidden) {
                Mo.rise(this.mini, 24.0f, 380L);
            }
            Mo.text(this.miniT, cur.title);
            Mo.text(this.miniA, cur.artist);
            setArt(this.miniArt, cur, 160);
        } else if (this.mini != null) {
            this.mini.setVisibility(8);
        }
        if (cur != this.lastT) {
            this.lastT = cur;
            if (cur != null && !this.e.paused) {
                addRecent(cur);
            }
            saveQueue();
        }
        Iterator it = new ArrayList(this.refreshers).iterator();
        while (it.hasNext()) {
            try {
                ((Runnable) it.next()).run();
            } catch (Throwable th) {
            }
        }
        Iterator<BaseAdapter> it2 = this.ads.iterator();
        while (it2.hasNext()) {
            it2.next().notifyDataSetChanged();
        }
    }

    /** Builds the Library page. */
    View libraryPage() {
        LinearLayout col = Y.col();
        col.addView(Y.bar("LIBRARY", null, null, Y.ibtn("ic_search", 40, new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Main.this.push(Pl.search());
        } })));
        LinearLayout col2 = Y.col();
        col2.setPadding(Y.dp(10.0f), Y.dp(8.0f), Y.dp(10.0f), Y.dp(6.0f));
        col2.addView(Y.seg(new String[]{"Songs", "Albums", "Artists", "Playlists"}, libMode, new Y.IntCb() {
            @Override
            public void on(int i) {
                Main.libMode = i;
                Main.this.renderLib();
            }
        }));
        LinearLayout row = Y.row();
        row.setPadding(Y.dp(4.0f), Y.dp(8.0f), Y.dp(4.0f), 0);
        this.libCount = Y.t("", 12.0f, Y.INK2, true);
        row.addView(this.libCount, new LinearLayout.LayoutParams(0, -2, 1.0f));
        final TextView btn = Y.btn(new String[]{"Sort: A–Z", "Sort: Recent", "Sort: Longest", "Sort: Bitrate"}[sortM], null);
        btn.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Main.sortM = (Main.sortM + 1) % 4;
            Main.this.sp.edit().putInt("sort", Main.sortM).apply();
            btn.setText(new String[]{"Sort: A–Z", "Sort: Recent", "Sort: Longest", "Sort: Bitrate"}[Main.sortM]);
            Main.this.renderLib();
        } });
        row.addView(btn);
        TextView btn2 = Y.btn("+ Files", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            Main.this.pick();
        } });
        ((LinearLayout.LayoutParams) btn2.getLayoutParams()).leftMargin = Y.dp(6.0f);
        row.addView(btn2);
        col2.addView(row);
        LinearLayout chips = Y.row();
        final TextView[] chip = new TextView[Fmt.NAMES.length];
        for (int i = 0; i < chip.length; i++) {
            final int k = i;
            chip[k] = Y.btn(Fmt.NAMES[k], new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                Main.fmtF = k;
                for (int j = 0; j < chip.length; j++) {
                    chip[j].setAlpha(j == k ? 1.0f : 0.55f);
                }
                Main.this.renderLib();
            } });
            chip[k].setAlpha(k == fmtF ? 1.0f : 0.55f);
            chips.addView(chip[k]);
            ((LinearLayout.LayoutParams) chip[k].getLayoutParams()).rightMargin = Y.dp(6.0f);
        }
        this.fmtBar = new android.widget.HorizontalScrollView(this);
        this.fmtBar.setHorizontalScrollBarEnabled(false);
        this.fmtBar.setPadding(Y.dp(4.0f), Y.dp(6.0f), Y.dp(4.0f), Y.dp(4.0f));
        this.fmtBar.addView(chips);
        col2.addView(this.fmtBar);
        col.addView(col2);
        this.libBox = new FrameLayout(this);
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, 0, 1.0f);
        layoutParams.setMargins(Y.dp(8.0f), 0, Y.dp(8.0f), Y.dp(6.0f));
        Ui.Panel panel = Y.panel(1, false);
        panel.addView(this.libBox, new FrameLayout.LayoutParams(-1, -1));
        col.addView(panel, layoutParams);
        return col;
    }

    /** Re-renders the Library content. */
    public void renderLib() {
        String str;
        if (this.libBox != null) {
            this.libBox.removeAllViews();
            TextView textView = this.libCount;
            if (libMode == 0) {
                str = this.lib.size() + " SONGS";
            } else {
                str = libMode == 1 ? this.albums.size() + " ALBUMS" : libMode == 2 ? this.artists.size() + " ARTISTS" : this.pls.size() + " PLAYLISTS";
            }
            textView.setText(str);
            if (this.fmtBar != null) {
                this.fmtBar.setVisibility(libMode == 0 ? android.view.View.VISIBLE : android.view.View.GONE);
            }
            if (!permOk() || (this.lib.isEmpty() && libMode == 0)) {
                TextView t = Y.t(!permOk() ? "Allow audio access to see your music.\nTap here to grant it." : "No songs found.\nUse + Files to add audio.", 15.0f, Y.INK, true);
                t.setGravity(17);
                t.setPadding(Y.dp(20.0f), Y.dp(60.0f), Y.dp(20.0f), 0);
                t.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                    Main.this.askPerm();
                } });
                this.libBox.addView(t);
                return;
            }
            if (libMode != 0) {
                if (libMode != 3) {
                    this.libBox.addView(Pl.groups(libMode == 1 ? this.albums : this.artists, libMode == 1), new FrameLayout.LayoutParams(-1, -1));
                    return;
                } else {
                    this.libBox.addView(Pl.playlists(), new FrameLayout.LayoutParams(-1, -1));
                    return;
                }
            }
            List<Engine.T> shownList = this.lib;
            if (fmtF != 0 || sortM == 3) {
                Fmt.probe(this, this.lib, new Runnable() { @Override public void run() {
                    Main.this.renderLib();
                } });
                if (fmtF != 0) {
                    shownList = new ArrayList<>();
                    for (Engine.T t : this.lib) {
                        if (Fmt.match(t, fmtF)) {
                            shownList.add(t);
                        }
                    }
                    textView.setText(shownList.size() + " SONGS");
                }
            }
            this.libBox.addView(Pl.songList(sorted(shownList), 0, null), new FrameLayout.LayoutParams(-1, -1));
        }
    }

    /** Opens the file picker. */
    void pick() {
        Intent intent = new Intent("android.intent.action.OPEN_DOCUMENT");
        intent.setType("*/*");
        intent.putExtra("android.intent.extra.MIME_TYPES", new String[]{"audio/*", "application/octet-stream"}); // RF64 / BW64 / Wave64 files are often typed as octet-stream
        intent.addCategory("android.intent.category.OPENABLE");
        intent.putExtra("android.intent.extra.ALLOW_MULTIPLE", true);
        startActivityForResult(intent, 2);
    }

    @Override
    protected void onActivityResult(int i, int i2, Intent intent) {
        Uri data;
        if (i == 7) {
            Dxd.onWriteGranted(i2 == -1);
            return;
        }
        if (i == 11) {   // 18.7: AMP360 custom HRTF (.sofa)
            if (i2 == -1 && intent != null && intent.getData() != null) {
                Amp360.importSofa(this, intent.getData());
            }
            return;
        }
        if (i == 9) {   // 10.0: convolution impulse response
            if (i2 == -1 && intent != null && intent.getData() != null) {
                Fx.onIrPicked(intent.getData());
            }
            return;
        }
        if (i == 3) {
            if (i2 != -1 || intent == null || (data = intent.getData()) == null) {
                return;
            }
            saveFolder(data, intent);
            scan();
            return;
        }
        if (i == 2 && i2 == -1 && intent != null) {
            ArrayList<Uri> arrayList = new ArrayList();
            if (intent.getClipData() != null) {
                for (int i3 = 0; i3 < intent.getClipData().getItemCount(); i3++) {
                    arrayList.add(intent.getClipData().getItemAt(i3).getUri());
                }
            } else if (intent.getData() != null) {
                arrayList.add(intent.getData());
            }
            for (Uri uri : arrayList) {
                Engine.T t = new Engine.T();
                t.u = uri;
                t.title = "Audio file";
                t.artist = "Added file";
                t.added = System.currentTimeMillis() / 1000;
                try {
                    getContentResolver().takePersistableUriPermission(uri, 1);
                } catch (Throwable th) {
                }
                Cursor query = getContentResolver().query(uri, new String[]{"_display_name"}, null, null, null);
                if (query != null) {
                    if (query.moveToFirst() && query.getString(0) != null) {
                        t.title = query.getString(0).replaceAll("\\.[^.]+$", "");
                    }
                    query.close();
                }
                try {
                    MediaMetadataRetriever mediaMetadataRetriever = new MediaMetadataRetriever();
                    mediaMetadataRetriever.setDataSource(this, uri);
                    t.dur = Long.parseLong(mediaMetadataRetriever.extractMetadata(9));
                    String extractMetadata = mediaMetadataRetriever.extractMetadata(2);
                    if (extractMetadata != null) {
                        t.artist = extractMetadata;
                    }
                    String extractMetadata2 = mediaMetadataRetriever.extractMetadata(1);
                    if (extractMetadata2 != null) {
                        t.album = extractMetadata2;
                    }
                    mediaMetadataRetriever.release();
                } catch (Exception e) {
                }
                Dxd.applyInfo(this, t);
                this.all.add(t);
            }
            index();
        }
    }

    /** Plays a list from an index. */
    public void play(List<Engine.T> list, int i) {
        this.e.setQueue(list, i);
        askNotif();
        try {
            startForegroundService(new Intent(this, (Class<?>) PlayerService.class));
        } catch (Throwable th) {
        }
        saveQueue();
    }

    /** Per-song action menu. */
    public void songMenu(final Engine.T t) {
        final boolean wavTags = Dxd.probe(this, t) != null;
        Y.list(t.title, wavTags ? new String[]{"Play Now", "Play Next", "Add to Queue", "Add to Playlist", "Go to Album", "Go to Artist", "View Track Information", "Analyze Audio", "Remove from Library", "Edit WAV tags"} : new String[]{"Play Now", "Play Next", "Add to Queue", "Add to Playlist", "Go to Album", "Go to Artist", "View Track Information", "Analyze Audio", "Remove from Library"}, new Y.IntCb() {
            @Override
            public void on(int i) {
                if (wavTags && i == 9) {
                    Main.this.push(Dxd.editor(t));
                    return;
                }
                if (i != 0) {
                    if (i == 1) {
                        Main.this.e.playNext(t);
                        Main.this.saveQueue();
                        Main.this.flash("PLAY NEXT: " + t.title);
                        return;
                    }
                    if (i != 2) {
                        if (i != 3) {
                            if (i == 4) {
                                List<Engine.T> list = t.album.length() > 0 ? Main.this.albums.get(t.album) : null;
                                if (list == null) {
                                    Main.this.flash("NO ALBUM INFO");
                                    return;
                                } else {
                                    Main.this.push(Pl.group(t.album, Main.this.sorted(list)));
                                    return;
                                }
                            }
                            if (i == 5) {
                                List<Engine.T> list2 = Main.this.artists.get(t.artist);
                                if (list2 == null) {
                                    Main.this.flash("NO ARTIST INFO");
                                    return;
                                } else {
                                    Main.this.push(Pl.group(t.artist, Main.this.sorted(list2)));
                                    return;
                                }
                            }
                            if (i == 6) {
                                Main.this.info(t);
                                return;
                            } else {
                                if (i == 7) {
                                    Scr.analyzeTrack = t;
                                    Main.this.show(2);
                                    Scr.startAnalysis();
                                    return;
                                }
                                Y.list("Remove \"" + t.title + "\" from the Aura library? (the file is not deleted)", new String[]{"Remove", "Cancel"}, new Y.IntCb() {
                                    @Override
                                    public void on(int i2) {
                                        if (i2 == 0) {
                                            Main.this.hidden.add(t.u.toString());
                                            Main.this.save("hid", Main.this.hidden);
                                            Main.this.index();
                                            Main.this.flash("REMOVED FROM LIBRARY");
                                        }
                                    }
                                });
                                return;
                            }
                        }
                        Main.this.addToPlaylist(t);
                        return;
                    }
                    Main.this.e.addQueue(t);
                    Main.this.saveQueue();
                    Main.this.flash("ADDED TO QUEUE (" + Main.this.e.list.size() + ")");
                    return;
                }
                Main.this.e.playNow(t);
                Main.this.askNotif();
                try {
                    Main.this.startForegroundService(new Intent(Main.this, (Class<?>) PlayerService.class));
                } catch (Throwable th) {
                }
                Main.this.saveQueue();
            }
        });
    }

    /** Add-to-playlist dialog. */
    public void addToPlaylist(final Engine.T t) {
        final ArrayList arrayList = new ArrayList(this.pls.keySet());
        String[] strArr = new String[arrayList.size() + 1];
        int i = 0;
        while (true) {
            int i2 = i;
            if (i2 >= arrayList.size()) {
                strArr[arrayList.size()] = "+ New playlist…";
                Y.list("Add to playlist", strArr, new Y.IntCb() {
                    @Override
                    public void on(int i3) {
                        if (i3 < arrayList.size()) {
                            List<String> list = Main.this.pls.get(arrayList.get(i3));
                            if (!list.contains(t.u.toString())) {
                                list.add(t.u.toString());
                            }
                            Main.this.savePls();
                            Main.this.flash("ADDED TO " + ((String) arrayList.get(i3)).toUpperCase());
                            return;
                        }
                        Y.input("New playlist", "", new Y.StrCb() {
                            @Override
                            public void on(String str) {
                                ArrayList arrayList2 = new ArrayList();
                                arrayList2.add(t.u.toString());
                                Main.this.pls.put(str, arrayList2);
                                Main.this.savePls();
                                Main.this.flash("PLAYLIST CREATED");
                                Main.this.renderLib();
                            }
                        });
                    }
                });
                return;
            } else {
                strArr[i2] = (String) arrayList.get(i2);
                i = i2 + 1;
            }
        }
    }

    /** Track info dialog. */
    void info(Engine.T t) {
        StringBuilder sb = new StringBuilder("Title:    " + t.title + "\nArtist:   " + t.artist + "\nAlbum:    " + (t.album.length() > 0 ? t.album : "—") + "\nDuration: " + fmt(t.dur) + "\nAdded:    " + (t.added > 0 ? new SimpleDateFormat("yyyy-MM-dd").format(new Date(t.added * 1000)) : "—"));
        try {
            MediaMetadataRetriever mediaMetadataRetriever = new MediaMetadataRetriever();
            mediaMetadataRetriever.setDataSource(this, t.u);
            String extractMetadata = mediaMetadataRetriever.extractMetadata(12);
            String extractMetadata2 = mediaMetadataRetriever.extractMetadata(20);
            String extractMetadata3 = Build.VERSION.SDK_INT >= 31 ? mediaMetadataRetriever.extractMetadata(38) : null;
            String extractMetadata4 = Build.VERSION.SDK_INT >= 31 ? mediaMetadataRetriever.extractMetadata(39) : null;
            StringBuilder append = sb.append("\nMIME:     ").append(extractMetadata).append("\nBitrate:  ").append(extractMetadata2 == null ? "—" : (Long.parseLong(extractMetadata2) / 1000) + " kbps").append("\nRate:     ").append(extractMetadata3 == null ? "—" : extractMetadata3 + " Hz").append("\nBits:     ");
            if (extractMetadata4 == null) {
                extractMetadata4 = "—";
            }
            append.append(extractMetadata4);
            mediaMetadataRetriever.release();
        } catch (Throwable th) {
        }
        Wav wv = Dxd.probe(this, t);
        if (wv != null) {
            sb.append("\nContainer: ").append(wv.containerName()).append("\nFormat:   ").append(wv.sampleFormat()).append(", ").append(Dxd.khz(wv.rate)).append(", ").append(Dxd.chName(wv.ch)).append("\nFrames:   ").append(wv.frames);
            if (Dxd.isDxd(wv.rate)) {
                sb.append("\nClass:    ").append(Dxd.badgeLabel()).append(" (352.8 kHz – 1.536 MHz)");
            }
            if (wv.truncated) {
                sb.append("\nWarning:  data chunk is cut off (file shorter than its header says)");
            }
        }
        Dsd dd = Dxd.probeDsd(this, t);
        if (dd != null) {
            sb.append("\nContainer: ").append(dd.containerName()).append("\nFormat:   ").append(dd.level()).append(", ").append(Dsd.rateText(dd.rate)).append(", ").append(Dxd.chName(dd.ch));
            if (dd.dst) {
                sb.append("\nWarning:  DST-compressed, not supported");
            }
        }
        sb.append("\nSource:   ").append(t.u);
        Y.msg("TRACK INFORMATION", sb.toString());
    }

    /** OG69: Android's volume keys cannot reach a DAC that AMP.C has claimed, so they set the DAC level while the app is open. */
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent ev) {
        int k = ev.getKeyCode();
        if ((k == android.view.KeyEvent.KEYCODE_VOLUME_UP || k == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) && UsbOut.active()) {
            if (ev.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                UsbOut.setVolumeDb(UsbOut.volumeDb() + (k == android.view.KeyEvent.KEYCODE_VOLUME_UP ? 2f : -2f));
                flash("USB DAC " + Math.round(UsbOut.volumeDb()) + " dB");
            }
            return true;
        }
        return super.dispatchKeyEvent(ev);
    }
}
