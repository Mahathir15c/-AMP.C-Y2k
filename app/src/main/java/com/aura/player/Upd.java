package com.aura.player;

import android.app.Dialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.text.DateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 10.1 in-app updater (GitHub Releases). All network / hashing work runs on a private
 * single-thread executor, never on the main thread and never on the audio threads.
 * Pure logic lives in {@link UpdLogic} / {@link UpdNet} (desktop-tested).
 * Install is the official PackageInstaller session flow: the system shows its own confirmation
 * screen, nothing is installed silently and Android itself enforces same package + same signature.
 */
final class Upd {
    private Upd() {
    }

    // ---- states (the 12 states of the spec; IDLE = nothing checked yet)
    static final int IDLE = 0, CHECKING = 1, UP_TO_DATE = 2, AVAILABLE = 3, DOWNLOADING = 4, PAUSED = 5,
            DOWNLOADED = 6, VERIFIED = 7, INSTALL_PENDING = 8, INSTALL_CANCELLED = 9, FAILED = 10, OFFLINE = 11;

    static final String ACTION = "com.aura.player.UPD_INSTALL_RESULT";
    static final long INTERVAL_MS = 12L * 3600_000L;     // automatic checks: at most twice a day
    static final long SNOOZE_MS = 24L * 3600_000L;

    static volatile int state = IDLE;
    static volatile String error = "";                   // human readable detail for FAILED / OFFLINE
    static volatile long done, total;                    // download progress
    static volatile boolean busy;
    static UpdLogic.Release rel;                         // latest stable release known (may be null)
    static boolean newer;                                // rel is newer than the installed app
    static String expectedSha;                           // trusted checksum for rel's APK (null = none published)
    static UpdLogic.Asset apk;

    private static final ExecutorService EX = Executors.newSingleThreadExecutor();
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final java.util.List<Runnable> LISTENERS = new java.util.concurrent.CopyOnWriteArrayList<Runnable>();
    private static UpdNet.Cancel cancel = new UpdNet.Cancel();
    private static boolean shownThisRun, receiverOn;
    private static long lastAuto;

    private static boolean fg, okThisRun;

    static void onPause() {
        fg = false;
    }

    /**
     * 11: called from Main.onResume(). Shows the update dialog as soon as the app is in front when an update is known but has not
     * been shown yet (e.g. the check finished while the app was in the background), retries a launch check that failed (no network
     * at start), and re-checks after 10+ minutes away.
     */
    static void onResume() {
        fg = true;
        try {
            if (!auto() || Main.I == null) {
                return;
            }
            if (newer && !shownThisRun) {
                H.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (fg && auto() && newer && !shownThisRun) {
                            showDialog();
                        }
                    }
                }, 600L);
            }
            long now = android.os.SystemClock.elapsedRealtime();
            if (lastAuto != 0 && (!okThisRun || now - lastAuto > 10L * 60_000L) && now - lastAuto > 20_000L) {
                lastAuto = now;
                check(false);
            }
        } catch (Throwable ignored) {
        }
    }
    private static Dialog dlg;

    // ------------------------------------------------------------------ prefs
    // 12.2: kept here because Main.I is null once the screen is closed, while timers and threads can still be running
    private static SharedPreferences prefs;
    private static Runnable launchOffer, periodic;

    private static SharedPreferences sp() {
        return prefs != null ? prefs : Main.I.sp;
    }

    static boolean auto() {
        return sp().getBoolean("upd_auto", true);
    }

    static boolean wifiOnly() {
        return sp().getBoolean("upd_wifi", false);
    }

    static long lastChecked() {
        return sp().getLong("upd_last", 0);
    }

    static long installedCode() {
        try {
            PackageInfo pi = Main.I.getPackageManager().getPackageInfo(Main.I.getPackageName(), 0);
            return pi.getLongVersionCode();
        } catch (Throwable t) {
            return 0;
        }
    }

    static String installedName() {
        try {
            return Main.I.getPackageManager().getPackageInfo(Main.I.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    // ------------------------------------------------------------------ listeners
    static void listen(Runnable r) {
        LISTENERS.add(r);
    }

    static void unlisten(Runnable r) {
        LISTENERS.remove(r);
    }

    private static void set(int s, String err) {
        state = s;
        error = err == null ? "" : err;
        fire();
    }

    private static void fire() {
        H.post(new Runnable() {
            @Override
            public void run() {
                for (Runnable r : LISTENERS) {
                    try {
                        r.run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    // ------------------------------------------------------------------ startup / schedule
    /** Called once from Main.init(): restores the cached result and schedules the delayed + periodic checks. */
    static void start() {
        prefs = Main.I.sp;
        // 12.2: start() runs again for every new screen (theme change, reopen): drop the old timers instead of stacking them
        if (launchOffer != null) {
            H.removeCallbacks(launchOffer);
            H.removeCallbacks(periodic);
        }
        sp().edit().remove("upd_snooze_code").remove("upd_snooze_until").apply();   // 10.4: a snooze never survives a restart
        loadCache();
        if (state == IDLE) {
            state = newer ? AVAILABLE : (lastChecked() > 0 ? UP_TO_DATE : IDLE);
        }
        // 10.4: an update known from the last check is offered again right away on every launch
        launchOffer = new Runnable() {
            @Override
            public void run() {
                if (Main.I != null && auto() && newer && !shownThisRun) {
                    showDialog();
                }
            }
        };
        H.postDelayed(launchOffer, 1800L);
        // 10.4: ask GitHub on every launch (a few seconds after start, never during the first frames); ETag makes this a cheap 304 when nothing changed
        periodic = new Runnable() {
            @Override
            public void run() {
                if (Main.I != null && auto()) {
                    lastAuto = android.os.SystemClock.elapsedRealtime();
                    check(false);
                }
                H.postDelayed(this, 3L * 3600_000L);   // and every 3 h while the app process lives
            }
        };
        H.postDelayed(periodic, 3000L);
    }

    private static void loadCache() {
        try {
            String j = sp().getString("upd_json", null);
            if (j == null) {
                return;
            }
            rel = UpdLogic.parseRelease(j);
            apk = UpdLogic.pickApk(rel);
            expectedSha = sp().getString("upd_sha", null);
            newer = apk != null && UpdLogic.isNewer(installedCode(), installedName(), rel);
            if (!newer) {
                deleteUpdates();                 // already current / newer: nothing may be offered
            }
            state = newer ? AVAILABLE : (lastChecked() > 0 ? UP_TO_DATE : IDLE);
        } catch (Throwable t) {
            rel = null;
            newer = false;
        }
    }

    // ------------------------------------------------------------------ network helpers
    private static boolean online() {
        try {
            ConnectivityManager cm = (ConnectivityManager) Main.I.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            if (n == null) {
                return false;
            }
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean unmetered() {
        try {
            ConnectivityManager cm = (ConnectivityManager) Main.I.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkCapabilities c = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------------ check
    /** @param manual true when the user pressed "Check for updates" (shows the result, ignores the interval / Wi-Fi rule). */
    static void check(final boolean manual) {
        if (busy) {
            return;
        }
        if (!manual && wifiOnly() && !unmetered()) {
            return;                              // automatic checks respect Wi-Fi only
        }
        if (!manual && System.currentTimeMillis() < sp().getLong("upd_backoff", 0)) {
            return;
        }
        busy = true;
        set(CHECKING, null);
        EX.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!online()) {
                        set(OFFLINE, "No internet connection");
                        return;
                    }
                    String etag = sp().getString("upd_etag", null);
                    if (etag != null && sp().getString("upd_json", null) == null) {
                        etag = null;
                    }
                    UpdNet.Resp r = UpdNet.getText(UpdLogic.API_LATEST, etag, true, 12000);
                    long now = System.currentTimeMillis();
                    if (r.status == 304) {
                        sp().edit().putLong("upd_last", now).apply();
                        loadCache();
                        finishCheck(manual);
                        return;
                    }
                    long back = UpdLogic.backoffMs(r.status, r.remaining, r.reset, r.retryAfter, now);
                    if (back > 0) {
                        sp().edit().putLong("upd_backoff", now + back).apply();
                        set(FAILED, "GitHub is rate-limiting requests. Try again in " + Math.max(1, back / 60000) + " min.");
                        return;
                    }
                    if (r.status == 404) {
                        sp().edit().putLong("upd_last", now).apply();
                        okThisRun = true;
                        set(UP_TO_DATE, null);       // repository has no published release yet
                        return;
                    }
                    if (r.status != 200) {
                        set(FAILED, "GitHub answered HTTP " + r.status);
                        return;
                    }
                    UpdLogic.Release nr = UpdLogic.parseRelease(r.body);
                    UpdLogic.Asset a = UpdLogic.pickApk(nr);
                    String sum = null;
                    if (a != null && UpdLogic.isNewer(installedCode(), installedName(), nr)) {
                        UpdLogic.Asset ca = UpdLogic.pickChecksumAsset(nr, a);
                        String txt = null;
                        if (ca != null) {
                            try {
                                UpdNet.Resp cr = UpdNet.getText(ca.url, null, false, 12000);
                                txt = cr.status == 200 ? cr.body : null;
                            } catch (Exception ignored) {
                            }
                        }
                        sum = UpdLogic.expectedSha256(nr, a, txt, ca != null && UpdLogic.norm(ca.name).startsWith(UpdLogic.norm(a.name)));
                    }
                    sp().edit().putString("upd_json", r.body).putString("upd_etag", r.etag).putString("upd_sha", sum)
                            .putLong("upd_last", now).putLong("upd_backoff", 0).apply();
                    loadCache();
                    finishCheck(manual);
                } catch (UpdNet.CancelledException ce) {
                    set(IDLE, null);
                } catch (java.net.UnknownHostException | java.net.SocketTimeoutException | java.net.ConnectException e) {
                    set(online() ? FAILED : OFFLINE, online() ? "Could not reach GitHub (" + e.getClass().getSimpleName() + ")" : "No internet connection");
                } catch (Throwable t) {
                    set(FAILED, "Update check failed: " + t.getMessage());
                } finally {
                    busy = false;
                    fire();
                }
            }
        });
    }

    private static void finishCheck(final boolean manual) {
        okThisRun = true;
        if (newer) {
            set(state == DOWNLOADED ? DOWNLOADED : AVAILABLE, null);
            final long code = rel.versionCode;
            boolean snoozed = sp().getLong("upd_snooze_code", -1) == code && System.currentTimeMillis() < sp().getLong("upd_snooze_until", 0);
            // 10.4: "Remind me later" only silences the re-checks of the running app; the next launch asks again
            if (manual || (!snoozed && !shownThisRun)) {
                H.post(new Runnable() {
                    @Override
                    public void run() {
                        showDialog();
                    }
                });
            }
        } else {
            set(UP_TO_DATE, null);
        }
    }

    // ------------------------------------------------------------------ download
    private static File dir() {
        File d = Main.I.getExternalFilesDir("updates");
        if (d == null) {
            d = new File(Main.I.getFilesDir(), "updates");
        }
        d.mkdirs();
        return d;
    }

    private static File apkFile() {
        return new File(dir(), "AMP.C-" + (rel == null ? "update" : String.valueOf(rel.versionCode)) + ".apk");
    }

    private static void deleteUpdates() {
        try {
            File[] fs = dir().listFiles();
            if (fs != null) {
                for (File f : fs) {
                    f.delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static void download() {
        if (busy || rel == null || apk == null || !newer) {
            return;
        }
        if (!online()) {
            set(OFFLINE, "No internet connection");
            return;
        }
        if (wifiOnly() && !unmetered()) {
            set(FAILED, "Wi-Fi only is on and this connection is metered. Connect to Wi-Fi or turn the option off.");
            return;
        }
        if (expectedSha == null) {
            set(FAILED, "This release publishes no SHA-256 checksum, so the download is refused.");
            return;
        }
        busy = true;
        cancel = new UpdNet.Cancel();
        final UpdNet.Cancel myCancel = cancel;
        done = 0;
        total = apk.size;
        set(DOWNLOADING, null);
        EX.execute(new Runnable() {
            @Override
            public void run() {
                File part = new File(dir(), "AMP.C-" + rel.versionCode + ".apk.part");
                File fin = apkFile();
                try {
                    long free = dir().getUsableSpace();
                    if (free < apk.size + 8L * 1024 * 1024) {
                        set(FAILED, "Not enough free storage (" + UpdLogic.fmtSize(free) + " free, " + UpdLogic.fmtSize(apk.size) + " needed).");
                        return;
                    }
                    if (fin.exists() && fin.length() == apk.size) {
                        done = apk.size;
                    } else {
                        UpdNet.download(apk.url, part, apk.size, myCancel, new UpdNet.Progress() {
                            @Override
                            public void on(long d, long t) {
                                done = d;
                                total = t;
                                fire();
                            }
                        }, 20000);
                        fin.delete();
                        if (!part.renameTo(fin)) {
                            throw new java.io.IOException("could not finalise the downloaded file");
                        }
                    }
                    set(DOWNLOADED, null);
                    verifyFile(fin);
                } catch (UpdNet.CancelledException ce) {
                    set(PAUSED, "Download paused - it can be resumed.");
                } catch (java.io.IOException e) {
                    if (!online()) {
                        set(PAUSED, "Connection lost - the download can be resumed.");
                    } else {
                        set(PAUSED, "Download interrupted: " + e.getMessage());
                    }
                } catch (Throwable t) {
                    set(FAILED, "Download failed: " + t.getMessage());
                } finally {
                    busy = false;
                    fire();
                }
            }
        });
    }

    /** Pause / cancel: the partial file stays so that "Resume" continues with an HTTP Range request. */
    static void pause() {
        cancel.flag = true;
    }

    static void discard() {
        cancel.flag = true;
        deleteUpdates();
        set(newer ? AVAILABLE : UP_TO_DATE, null);
    }

    // ------------------------------------------------------------------ verify
    private static Set<String> certs(Signature[] sigs) throws Exception {
        Set<String> out = new HashSet<String>();
        if (sigs != null) {
            for (Signature s : sigs) {
                out.add(UpdLogic.hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())));
            }
        }
        return out;
    }

    private static Set<String> certsOf(PackageInfo pi) throws Exception {
        if (pi == null || pi.signingInfo == null) {
            return new HashSet<String>();
        }
        return certs(pi.signingInfo.getApkContentsSigners());
    }

    /** Size + magic + SHA-256 + package / versionCode / signing certificate. Runs on the updater thread. */
    private static void verifyFile(File f) {
        try {
            if (apk.size > 0 && f.length() != apk.size) {
                bad(f, "Verification failed: the file size does not match the release.");
                return;
            }
            if (!UpdLogic.looksLikeZip(f)) {
                bad(f, "Verification failed: the downloaded file is not an APK.");
                return;
            }
            String got = UpdLogic.sha256Hex(f);
            if (expectedSha == null || !got.equalsIgnoreCase(expectedSha)) {
                bad(f, "Verification failed: SHA-256 mismatch. The file was deleted. Download it again.");
                return;
            }
            PackageManager pm = Main.I.getPackageManager();
            PackageInfo cand = pm.getPackageArchiveInfo(f.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
            PackageInfo mine = pm.getPackageInfo(Main.I.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            String err = UpdLogic.checkApk(Main.I.getPackageName(), mine.getLongVersionCode(), certsOf(mine),
                    cand == null ? null : cand.packageName, cand == null ? 0 : cand.getLongVersionCode(), certsOf(cand));
            if (err != null) {
                bad(f, "Verification failed: " + err);
                return;
            }
            set(VERIFIED, null);
        } catch (Throwable t) {
            bad(f, "Verification failed: " + t.getMessage());
        }
    }

    private static void bad(File f, String msg) {
        f.delete();
        set(FAILED, msg);
    }

    // ------------------------------------------------------------------ install
    static boolean canInstall() {
        return Main.I.getPackageManager().canRequestPackageInstalls();
    }

    /** Opens the system page where the user allows AMP.C to install updates. */
    static void openInstallPermission() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + Main.I.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Main.I.startActivity(i);
        } catch (Throwable t) {
            Main.I.flash("Open Settings > Apps > AMP.C > Install unknown apps");
        }
    }

    static void install() {
        if (state != VERIFIED || busy) {
            return;
        }
        if (!canInstall()) {
            explainPermission();
            return;
        }
        busy = true;
        set(INSTALL_PENDING, null);
        EX.execute(new Runnable() {
            @Override
            public void run() {
                File f = apkFile();
                try {
                    // re-verify right before handing the file over (the file may have been touched since)
                    if (expectedSha == null || !UpdLogic.sha256Hex(f).equalsIgnoreCase(expectedSha)) {
                        bad(f, "Verification failed right before install: the file changed. It was deleted.");
                        return;
                    }
                    registerReceiver();
                    PackageInstaller pi = Main.I.getPackageManager().getPackageInstaller();
                    PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                    sp.setAppPackageName(Main.I.getPackageName());
                    sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
                    int id = pi.createSession(sp);
                    PackageInstaller.Session s = pi.openSession(id);
                    try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("amp.apk", 0, f.length())) {
                        byte[] b = new byte[65536];
                        int n;
                        while ((n = in.read(b)) > 0) {
                            out.write(b, 0, n);
                        }
                        s.fsync(out);
                    }
                    Intent cb = new Intent(ACTION).setPackage(Main.I.getPackageName());
                    PendingIntent pend = PendingIntent.getBroadcast(Main.I, id, cb, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
                    s.commit(pend.getIntentSender());
                    s.close();
                } catch (Throwable t) {
                    set(FAILED, "Could not start the installer: " + t.getMessage());
                } finally {
                    busy = false;
                    fire();
                }
            }
        });
    }

    private static void registerReceiver() {
        if (receiverOn) {
            return;
        }
        receiverOn = true;
        Main.I.getApplicationContext().registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent in) {
                int st = in.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                String msg = in.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = in.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        try {
                            c.startActivity(confirm);        // the system's own install confirmation screen
                        } catch (Throwable t) {
                            set(FAILED, "Could not open the system installer: " + t.getMessage());
                        }
                    }
                    set(INSTALL_PENDING, null);
                } else if (st == PackageInstaller.STATUS_SUCCESS) {
                    deleteUpdates();                          // normally the process is replaced right here
                    set(UP_TO_DATE, null);
                } else if (st == PackageInstaller.STATUS_FAILURE_ABORTED) {
                    set(INSTALL_CANCELLED, "Installation was cancelled. The verified file is kept - you can install it again.");
                } else if (st == PackageInstaller.STATUS_FAILURE_CONFLICT || st == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE) {
                    set(FAILED, "Android refused the update (signature / version conflict or incompatible device): " + (msg == null ? "" : msg));
                } else if (st == PackageInstaller.STATUS_FAILURE_STORAGE) {
                    set(FAILED, "Not enough storage to install the update.");
                } else {
                    set(FAILED, "Installation failed" + (msg == null ? "" : ": " + msg));
                }
            }
        }, new IntentFilter(ACTION), Context.RECEIVER_NOT_EXPORTED);
    }

    // ------------------------------------------------------------------ UI helpers
    static String stateTitle() {
        switch (state) {
            case CHECKING: return "Checking for updates...";
            case UP_TO_DATE: return "You have the latest version";
            case AVAILABLE: return "Update available";
            case DOWNLOADING: return "Downloading...";
            case PAUSED: return "Download paused";
            case DOWNLOADED: return "Download completed";
            case VERIFIED: return "Verification successful - ready to install";
            case INSTALL_PENDING: return "Installation pending";
            case INSTALL_CANCELLED: return "Installation cancelled";
            case FAILED: return "Update failed";
            case OFFLINE: return "No internet connection";
            default: return "Not checked yet";
        }
    }

    private static int dp(float f) {
        return Y.dp(f);
    }

    private static String when(long t) {
        return t <= 0 ? "never" : DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(t));
    }

    private static void explainPermission() {
        LinearLayout c = Y.col();
        TextView t = Y.t("To install updates Android needs your permission for AMP.C to \"Install unknown apps\".\n\n"
                + "1. Tap Open settings\n2. Switch on \"Allow from this source\"\n3. Press back and tap Install again\n\n"
                + "AMP.C never installs anything silently: Android will still show its own confirmation screen.", 13.0f, Y.INK, false);
        c.addView(t);
        final Dialog[] d = new Dialog[1];
        LinearLayout row = Y.row();
        row.addView(Y.btn("Cancel", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d[0].dismiss();
            }
        }));
        row.addView(Y.gbtn("Open settings", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d[0].dismiss();
                openInstallPermission();
            }
        }));
        c.addView(row, Y.lp(-2, -2, 10.0f));
        d[0] = Y.base("ALLOW INSTALLING UPDATES", c);
        d[0].show();
    }

    /** Buttons for the current state; shared by the dialog and the Settings screen. */
    private static LinearLayout actions(final Runnable close) {
        LinearLayout row = Y.row();
        row.setGravity(android.view.Gravity.END);
        switch (state) {
            case AVAILABLE:
            case FAILED:
                if (newer) {
                    row.addView(Y.gbtn(state == FAILED ? "Retry" : "Update now", new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            download();
                        }
                    }));
                } else {
                    row.addView(Y.btn("Check again", new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            check(true);
                        }
                    }));
                }
                break;
            case DOWNLOADING:
                row.addView(Y.btn("Pause", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        pause();
                    }
                }));
                break;
            case PAUSED:
                row.addView(Y.btn("Cancel", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        discard();
                    }
                }));
                row.addView(Y.gbtn("Resume", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        download();
                    }
                }));
                break;
            case VERIFIED:
            case INSTALL_CANCELLED:
            case INSTALL_PENDING:
                row.addView(Y.gbtn(state == INSTALL_PENDING ? "Install again" : "Install", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (state == INSTALL_CANCELLED || state == INSTALL_PENDING) {
                            state = VERIFIED;
                        }
                        install();
                    }
                }));
                break;
            case DOWNLOADED:
                break;
            case CHECKING:
                break;
            default:
                row.addView(Y.btn("Check for updates", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        check(true);
                    }
                }));
        }
        return row;
    }

    private static View progressBlock() {
        LinearLayout c = Y.col();
        ProgressBar pb = new ProgressBar(Main.I, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(1000);
        pb.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
        pb.setProgressTintList(Th.vo(Y.GD));
        c.addView(pb, Y.lp(-1, dp(8.0f), 8.0f));
        int pct = total > 0 ? (int) (done * 100 / total) : 0;
        c.addView(Y.t(pct + "%  -  " + UpdLogic.fmtSize(done) + " of " + UpdLogic.fmtSize(total), 12.0f, Y.INK2, false), Y.lp(-1, -2, 4.0f));
        return c;
    }

    // ------------------------------------------------------------------ the update dialog
    static void showDialog() {
        if (rel == null || !newer || Main.I == null || Main.I.isFinishing() || Main.I.isDestroyed()) {
            return;
        }
        if (!fg && !shownThisRun) {
            return;                              // 11: not in front yet: onResume() shows it the moment the app is visible
        }
        if (dlg != null && dlg.isShowing()) {
            return;
        }
        shownThisRun = true;
        final LinearLayout body = Y.col();
        final Runnable[] refresh = new Runnable[1];
        refresh[0] = new Runnable() {
            @Override
            public void run() {
                body.removeAllViews();
                if (!newer || rel == null) {
                    if (dlg != null) {
                        dlg.dismiss();
                    }
                    return;
                }
                LinearLayout top = Y.row();
                top.setGravity(android.view.Gravity.CENTER_VERTICAL);
                ImageView logo = new ImageView(Main.I);
                int rid = Main.I.getResources().getIdentifier("ic_launcher", "mipmap", Main.I.getPackageName());
                if (rid != 0) {
                    logo.setImageResource(rid);
                }
                top.addView(logo, new LinearLayout.LayoutParams(dp(48.0f), dp(48.0f)));
                LinearLayout names = Y.col();
                names.setPadding(dp(12.0f), 0, 0, 0);
                names.addView(Y.t("AMP.C " + rel.versionName(), 17.0f, Y.INK, true));
                names.addView(Y.t("You have " + installedName() + "  (build " + installedCode() + ")", 12.0f, Y.INK2, false));
                top.addView(names, new LinearLayout.LayoutParams(0, -2, 1.0f));
                body.addView(top);
                String date = rel.published != null && rel.published.length() >= 10 ? rel.published.substring(0, 10) : "-";
                body.addView(Y.t("Released " + date + "   -   " + (apk == null ? "" : UpdLogic.fmtSize(apk.size)), 12.0f, Y.INK2, false), Y.lp(-1, -2, 8.0f));
                TextView notes = Y.t(UpdLogic.plainNotes(rel.body), 12.0f, Y.INK, false);
                notes.setLineSpacing(0.0f, 1.15f);
                ScrollView sv = new ScrollView(Main.I);
                sv.addView(notes);
                body.addView(sv, new LinearLayout.LayoutParams(-1, Math.min(dp(190.0f), Main.I.scrH / 4)));
                ((LinearLayout.LayoutParams) sv.getLayoutParams()).topMargin = dp(8.0f);
                body.addView(Y.t(stateTitle(), 13.0f, Y.GD, true), Y.lp(-1, -2, 10.0f));
                if (state == DOWNLOADING || state == PAUSED) {
                    body.addView(progressBlock());
                }
                if (!error.isEmpty()) {
                    body.addView(Y.t(error, 12.0f, Y.INK, false), Y.lp(-1, -2, 4.0f));
                }
                body.addView(actions(null), Y.lp(-1, -2, 10.0f));
                LinearLayout later = Y.row();
                later.setGravity(android.view.Gravity.END);
                later.addView(Y.btn("Later", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dlg.dismiss();
                    }
                }));
                later.addView(Y.btn("Remind me later", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        sp().edit().putLong("upd_snooze_code", rel.versionCode).putLong("upd_snooze_until", System.currentTimeMillis() + SNOOZE_MS).apply();
                        dlg.dismiss();
                        Main.I.flash("WILL REMIND YOU NEXT TIME");
                    }
                }));
                body.addView(later, Y.lp(-1, -2, 6.0f));
            }
        };
        refresh[0].run();
        dlg = Y.base("UPDATE AVAILABLE", body);
        listen(refresh[0]);
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                unlisten(refresh[0]);
            }
        });
        dlg.show();
    }

    // ------------------------------------------------------------------ Settings > About > App Updates
    static View screen() {
        final Main M = Main.I;
        final LinearLayout host = Y.col();
        final Runnable[] refresh = new Runnable[1];
        refresh[0] = new Runnable() {
            @Override
            public void run() {
                host.removeAllViews();
                LinearLayout c = Y.col();
                c.addView(Y.rowInfo("Current version", installedName() + "  (build " + installedCode() + ")"));
                c.addView(Y.divider());
                c.addView(Y.rowInfo("Latest version", rel == null ? "not checked" : rel.versionName() + (newer ? "  - newer" : "")));
                c.addView(Y.divider());
                c.addView(Y.rowInfo("Last checked", when(lastChecked())));
                c.addView(Y.divider());
                LinearLayout st = Y.col();
                st.setPadding(Y.dp(14.0f), Y.dp(8.0f), Y.dp(14.0f), Y.dp(8.0f));
                st.addView(Y.t("STATUS: " + stateTitle().toUpperCase(), 13.0f, Y.GD, true));
                if (!error.isEmpty()) {
                    st.addView(Y.t(error, 12.0f, Y.INK, false), Y.lp(-1, -2, 4.0f));
                }
                if (state == DOWNLOADING || state == PAUSED) {
                    st.addView(progressBlock());
                }
                LinearLayout ac = actions(null);
                if (state != AVAILABLE && state != FAILED && state != PAUSED && state != VERIFIED && state != DOWNLOADING
                        && state != INSTALL_CANCELLED && state != INSTALL_PENDING) {
                    ac = Y.row();
                    ac.setGravity(android.view.Gravity.END);
                }
                if (state != CHECKING && state != DOWNLOADING) {
                    ac.addView(Y.btn("Check for updates", new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            check(true);
                        }
                    }), 0);
                }
                st.addView(ac, Y.lp(-1, -2, 8.0f));
                c.addView(st);
                c.addView(Y.divider());
                c.addView(Y.rowSwitch("Check for updates automatically", auto(), new Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        sp().edit().putBoolean("upd_auto", z).apply();
                    }
                }, "About 10 s after start and then at most twice a day, only while the app is open. This is the app's only network use."));
                c.addView(Y.divider());
                c.addView(Y.rowSwitch("Wi-Fi / unmetered only", wifiOnly(), new Y.BoolCb() {
                    @Override
                    public void on(boolean z) {
                        sp().edit().putBoolean("upd_wifi", z).apply();
                    }
                }, "Applies to automatic checks and to downloading the APK."));
                if (rel != null && rel.body != null && !rel.body.isEmpty()) {
                    c.addView(Y.divider());
                    TextView notes = Y.t("RELEASE NOTES  " + rel.versionName() + "\n\n" + UpdLogic.plainNotes(rel.body), 12.0f, Y.INK, false);
                    notes.setPadding(Y.dp(14.0f), Y.dp(8.0f), Y.dp(14.0f), Y.dp(8.0f));
                    notes.setLineSpacing(0.0f, 1.15f);
                    c.addView(notes);
                }
                c.addView(Y.divider());
                c.addView(Y.rowNav("GitHub Releases", UpdLogic.RELEASES_PAGE, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        try {
                            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(UpdLogic.RELEASES_PAGE));
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            M.startActivity(i);
                        } catch (Throwable t) {
                            M.flash("No browser found");
                        }
                    }
                }));
                host.addView(c);
            }
        };
        refresh[0].run();
        final View v = Scr.sub("APP UPDATES", host);
        v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View x) {
                listen(refresh[0]);
                refresh[0].run();
            }

            @Override
            public void onViewDetachedFromWindow(View x) {
                unlisten(refresh[0]);
            }
        });
        return v;
    }
}
