package com.aura.player;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 14.0: where installed JavaScript extensions live on the phone: the script (so they work offline), their key-value
 * storage, their settings (secrets sealed with the Keystore vault) and their loaded runtimes. On Android the backing
 * stores are filled in lazily; desktop tests set them directly.
 */
final class JsStore {
    /** Plain key-value storage (Android: SharedPreferences). */
    interface Prefs {
        String get(String k);

        void put(String k, String v);

        void remove(String k);

        int countPrefix(String p);

        void removePrefix(String p);
    }

    interface Vault {
        String seal(String s) throws Exception;

        String open(String s) throws Exception;
    }

    static Prefs prefs;
    static Vault vault;
    static File dir;
    static String prelude;
    private static final Map<String, JsRuntime> RUNTIMES = new HashMap<>();
    private static final Map<String, JsHost> HOSTS = new HashMap<>();

    private JsStore() {
    }

    /** Fills in the Android backing stores the first time they are needed. */
    private static synchronized void ensure() {
        if (prefs == null) {
            final android.content.SharedPreferences sp = Main.I.getSharedPreferences("jsext", 0);
            prefs = new Prefs() {
                @Override
                public String get(String k) {
                    return sp.getString(k, null);
                }

                @Override
                public void put(String k, String v) {
                    sp.edit().putString(k, v).apply();
                }

                @Override
                public void remove(String k) {
                    sp.edit().remove(k).apply();
                }

                @Override
                public int countPrefix(String p) {
                    int n = 0;
                    for (String k : sp.getAll().keySet()) {
                        n += k.startsWith(p) ? 1 : 0;
                    }
                    return n;
                }

                @Override
                public void removePrefix(String p) {
                    android.content.SharedPreferences.Editor e = sp.edit();
                    for (String k : new ArrayList<>(sp.getAll().keySet())) {
                        if (k.startsWith(p)) {
                            e.remove(k);
                        }
                    }
                    e.apply();
                }
            };
            vault = new Vault() {
                @Override
                public String seal(String s) throws Exception {
                    return Tidal.seal(s);
                }

                @Override
                public String open(String s) throws Exception {
                    return Tidal.open(s);
                }
            };
        }
        if (dir == null) {
            dir = new File(Main.I.getFilesDir(), "ampc-js");
        }
        if (prelude == null) {
            try (java.io.InputStream in = Main.I.getAssets().open("ampc/prelude.js")) {
                java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    b.write(buf, 0, n);
                }
                prelude = b.toString("UTF-8");
            } catch (Exception e) {
                throw new IllegalStateException("prelude.js is missing from the app");
            }
        }
    }

    static String prelude() {
        ensure();
        return prelude;
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) {
            s.append(String.format("%02x", x));
        }
        return s.toString();
    }

    static String digest(String alg, byte[] data) {
        try {
            return hex(MessageDigest.getInstance(alg).digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Short stable name for an extension's files and settings. */
    static String key(String base) {
        return digest("SHA-1", base.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    // ------------------------------------------------------------------ script files (offline copy)

    private static File file(String base) {
        return new File(dir, key(base) + ".js");
    }

    static synchronized void saveScript(String base, String script) throws Exception {
        ensure();
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new AddonError(AddonError.Kind.NETWORK, "Cannot store the extension on this phone");
        }
        File tmp = new File(dir, key(base) + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(script.getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(file(base))) {
            file(base).delete();
            if (!tmp.renameTo(file(base))) {
                throw new AddonError(AddonError.Kind.NETWORK, "Cannot store the extension on this phone");
            }
        }
    }

    /** The saved script, checked against the SHA-256 the user approved, so a modified file on the phone is never run. */
    static String loadScript(AddonStore.Addon a) throws Exception {
        ensure();
        File f = file(a.base);
        if (!f.isFile()) {
            throw new AddonError(AddonError.Kind.INCOMPATIBLE, a.m.name + ": the extension's files are missing. Remove it and add it again");
        }
        byte[] b = new byte[(int) f.length()];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) {
                n += r;
            }
        }
        if (!digest("SHA-256", b).equals(a.m.sha256)) {
            throw new AddonError(AddonError.Kind.PROTOCOL, a.m.name + ": the saved file does not match its checksum, so it was not run. Update or reinstall it");
        }
        return new String(b, StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ settings and storage

    private static final class Kv implements JsHost.Store {
        final String k;
        final AddonJson.Manifest m;

        Kv(String base, AddonJson.Manifest m) {
            this.k = key(base);
            this.m = m;
        }

        @Override
        public String get(String key) {
            return prefs.get("s." + k + "." + key);
        }

        @Override
        public void set(String key, String value) {
            prefs.put("s." + k + "." + key, value);
        }

        @Override
        public void remove(String key) {
            prefs.remove("s." + k + "." + key);
        }

        @Override
        public int count() {
            return prefs.countPrefix("s." + k + ".");
        }

        @Override
        public String config(String key) {
            for (AddonJson.Setting s : m.config) {
                if (s.key.equals(key)) {
                    return setting(k, s);
                }
            }
            return null;   // only declared settings are readable
        }

        @Override
        public String configJson() {
            org.json.JSONObject o = new org.json.JSONObject();
            for (AddonJson.Setting s : m.config) {
                String v = setting(k, s);
                try {
                    if (v == null || v.length() == 0) {
                        v = s.def.length() > 0 ? s.def : null;
                    }
                    if (v != null) {
                        o.put(s.key, v);
                    }
                } catch (Exception ignored) {
                }
            }
            return o.toString();
        }

        @Override
        public String secretGet(String key) {
            String v = prefs.get("x." + k + "." + key);
            try {
                return v == null ? null : vault.open(v);
            } catch (Exception e) {
                return null;
            }
        }

        @Override
        public void secretSet(String key, String value) throws Exception {
            prefs.put("x." + k + "." + key, vault.seal(value));
        }

        @Override
        public void secretRemove(String key) {
            prefs.remove("x." + k + "." + key);
        }

        @Override
        public List<String> secrets() {
            List<String> l = new ArrayList<>();
            for (AddonJson.Setting s : m.config) {
                String v = s.secret ? setting(k, s) : null;
                if (v != null) {
                    l.add(v);
                }
            }
            return l;
        }
    }

    private static String setting(String k, AddonJson.Setting s) {
        String v = prefs.get("c." + k + "." + s.key);
        if (v == null || !s.secret) {
            return v;
        }
        try {
            return vault.open(v);
        } catch (Exception e) {
            return null;
        }
    }

    static String config(AddonStore.Addon a, AddonJson.Setting s) {
        ensure();
        return setting(key(a.base), s);
    }

    static void setConfig(AddonStore.Addon a, AddonJson.Setting s, String value) throws Exception {
        ensure();
        String p = "c." + key(a.base) + "." + s.key;
        if (value == null || value.length() == 0) {
            prefs.remove(p);
        } else {
            prefs.put(p, s.secret ? vault.seal(value) : value);
        }
    }

    // ------------------------------------------------------------------ runtimes

    static synchronized JsHost host(AddonStore.Addon a) {
        ensure();
        String id = a.base;
        JsHost h = HOSTS.get(id);
        if (h == null || !h.manifestSha.equals(a.m.sha256)) {
            String bh = null;
            try {
                bh = new java.net.URI(a.base).getHost();
            } catch (Exception ignored) {
            }
            h = new JsHost(a.m.id, a.m.hosts, a.m.allowPrivate || (bh != null && AddonJson.privateHost(bh)), a.m.storage, a.m.file, a.base, new Kv(a.base, a.m));
            h.manifestSha = a.m.sha256;
            JsHost old = HOSTS.put(id, h);
            if (old != null) {
                for (String line : old.lines()) {
                    h.log("info", "(earlier) " + line);
                }
            }
        }
        return h;
    }

    static synchronized JsRuntime runtime(AddonStore.Addon a) throws Exception {
        ensure();
        JsHost h = host(a);
        JsRuntime r = RUNTIMES.get(a.base);
        if (r == null || r.host != h) {
            if (r != null) {
                r.close();
            }
            r = new JsRuntime(prelude, loadScript(a), a.m.format, a.m.name, h);
            RUNTIMES.put(a.base, r);
        }
        return r;
    }

    static boolean isManagedDownload(AddonStore.Addon a, String uri) {
        try {
            if (!a.m.format.equals("spotiflac") || !uri.startsWith("file://")) return false;
            java.io.File root = new java.io.File(JsHost.filesDir(), "ampc-downloads/" + key(a.base));
            java.io.File f = new java.io.File(android.net.Uri.parse(uri).getPath());
            return f.getCanonicalPath().startsWith(root.getCanonicalPath() + java.io.File.separator) && f.isFile();
        } catch (Exception e) { return false; }
    }

    /** Accepts the relative path AMP.C asked for or the absolute path the extension reports (it may change the extension). */
    static java.io.File downloadFile(AddonStore.Addon a, String relative) throws Exception {
        java.io.File root = downloadRoot(a);
        java.io.File f = relative.startsWith("/") ? new java.io.File(relative) : new java.io.File(root, relative);
        if (!f.getCanonicalPath().startsWith(root.getCanonicalPath() + java.io.File.separator) || !f.isFile())
            throw new AddonError(AddonError.Kind.PROTOCOL, "The extension did not produce a valid downloaded audio file");
        return f;
    }

    static java.io.File downloadRoot(AddonStore.Addon a) {
        ensure();
        return new java.io.File(JsHost.filesDir(), "ampc-downloads/" + key(a.base));
    }

    /** Keeps the private download folder small: at most `keepFiles` files and 1 GB, never deleting the file in use. */
    static void pruneDownloads(AddonStore.Addon a, java.io.File inUse, int keepFiles) {
        try {
            java.io.File[] fs = downloadRoot(a).listFiles();
            if (fs == null) {
                return;
            }
            java.util.Arrays.sort(fs, new java.util.Comparator<java.io.File>() {
                @Override
                public int compare(java.io.File x, java.io.File y) {
                    return Long.compare(y.lastModified(), x.lastModified());
                }
            });
            long total = 0;
            int kept = 0;
            for (java.io.File f : fs) {
                if (f.getName().endsWith(".part") || f.getName().endsWith(".sc-stream")) {
                    if (System.currentTimeMillis() - f.lastModified() > 3600_000L) {
                        f.delete();
                    }
                    continue;
                }
                total += f.length();
                kept++;
                if (!f.equals(inUse) && (kept > keepFiles || total > (1L << 30))) {
                    f.delete();
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** Stops a running download of this extension (the song changed). */
    static synchronized void cancel(String base) {
        JsRuntime r = RUNTIMES.get(base);
        if (r != null) {
            r.cancel();
        }
    }

    /** Lines of the extension's log, newest last. */
    static List<String> log(AddonStore.Addon a) {
        return host(a).lines();
    }

    /** Stops an extension's runtime (disable, update, uninstall). It is rebuilt on the next call. */
    static synchronized void unload(String base) {
        JsRuntime r = RUNTIMES.remove(base);
        if (r != null) {
            r.close();
        }
    }

    /** Uninstall: runtime, script, storage, settings and log are all removed. */
    static synchronized void delete(String base) {
        ensure();
        unload(base);
        HOSTS.remove(base);
        file(base).delete();
        prefs.removePrefix("s." + key(base) + ".");
        prefs.removePrefix("c." + key(base) + ".");
        prefs.removePrefix("x." + key(base) + ".");
        if (Main.I != null || JsHost.filesDirOverride != null) deleteTree(new File(JsHost.filesDir(), "ampc-downloads/" + key(base)));
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        for (File k : kids == null ? new File[0] : kids) {
            deleteTree(k);
        }
        f.delete();
    }
}
