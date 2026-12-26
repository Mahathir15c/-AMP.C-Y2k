package com.aura.player;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 14.0: everything an extension can do outside its JavaScript sandbox, and nothing more: log, sleep, key-value storage,
 * its own configuration, and HTTP(S) to the hosts it declared (and the user approved). Each call is checked here, in
 * Java, so a buggy or hostile script cannot widen its own permissions. Secrets (config values) never appear in logs.
 */
final class JsHost implements JsEngine.Host {
    /** Where an extension's storage and configuration live (Android: SharedPreferences + Keystore; tests: memory). */
    interface Store {
        String get(String key);

        void set(String key, String value) throws Exception;

        void remove(String key);

        int count();

        String config(String key);

        /** Config values the user entered as secrets, for log redaction. */
        List<String> secrets();

        /** All declared settings as a JSON object (secrets included: only the extension itself ever sees them). */
        default String configJson() {
            return "{}";
        }

        /** Sealed per-extension secrets (the credentials API). The default keeps them in the normal store under a reserved prefix. */
        default String secretGet(String key) {
            return get("\u0001cred." + key);
        }

        default void secretSet(String key, String value) throws Exception {
            set("\u0001cred." + key, value);
        }

        default void secretRemove(String key) {
            remove("\u0001cred." + key);
        }
    }

    /** Recoverable problem inside a file transfer: reported to the extension as {success:false}, not thrown. */
    private static final class Soft extends Exception {
        final String type;
        final int status;

        Soft(String message, String type, int status) {
            super(message);
            this.type = type;
            this.status = status;
        }
    }

    /** Set by the app at start-up so extensions can report the real version. */
    static String appVersion = "14";

    static final int MAX_BODY = 4 << 20, MAX_KEYS = 200, MAX_VALUE = 256 << 10, LOG_LINES = 200;
    static final long MAX_FILE = 512L << 20, MAX_TRANSFER_MS = 15L * 60 * 1000;

    final String id;
    /** SHA-256 of the script this host belongs to; a changed script gets a fresh host. */
    String manifestSha = "";
    private final List<String> hosts;
    private final boolean allowPrivate, storageAllowed, fileAllowed;
    private final String extensionKey;
    private final Store store;
    private final ArrayDeque<String> log = new ArrayDeque<>();
    /** The song changed or the user stopped: transfers stop at the next chunk. */
    volatile boolean cancelled;
    /** Wall-clock moment the running call must finish by (0 = none). */
    volatile long deadlineAt;
    private final Map<String, Map<String, String>> cookies = new ConcurrentHashMap<>();

    /** 14.5: bytes received so far per extension key, for a "downloading X MB" readout while a track resolves; {written, total (-1 if unknown)}. */
    static final ConcurrentHashMap<String, long[]> PROGRESS = new ConcurrentHashMap<>();

    JsHost(String id, List<String> hosts, boolean allowPrivate, boolean storageAllowed, Store store) {
        this(id, hosts, allowPrivate, storageAllowed, false, id, store);
    }

    JsHost(String id, List<String> hosts, boolean allowPrivate, boolean storageAllowed, boolean fileAllowed, String extensionKey, Store store) {
        this.id = id;
        this.hosts = hosts;
        this.allowPrivate = allowPrivate;
        this.storageAllowed = storageAllowed;
        this.fileAllowed = fileAllowed;
        this.extensionKey = extensionKey == null ? id : extensionKey;
        this.store = store;
    }

    // ------------------------------------------------------------------ log

    synchronized void log(String level, String msg) {
        String line = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(new java.util.Date()) + " " + level.toUpperCase(Locale.US) + " " + redact(msg);
        if (line.length() > 600) {
            line = line.substring(0, 600) + "...";
        }
        log.addLast(line);
        while (log.size() > LOG_LINES) {
            log.removeFirst();
        }
    }

    synchronized List<String> lines() {
        return new ArrayList<>(log);
    }

    /** Removes the user's secret config values and anything that looks like a credential in a query string or header. */
    String redact(String s) {
        for (String sec : store.secrets()) {
            if (sec.length() >= 4) {
                s = s.replace(sec, "***");
            }
        }
        return s.replaceAll("(?i)((?:api[_-]?key|token|access[_-]?token|password|passwd|secret|signature|sig|auth|authorization)[\"']?\\s*[=:]\\s*[\"']?)(?:Bearer\\s+|Basic\\s+)?[^&\\s\"',;]+", "$1***");
    }

    // ------------------------------------------------------------------ permissions

    static boolean match(String pattern, String host) {
        if (pattern.equals("*")) {
            return true;
        }
        if (pattern.startsWith("*.")) {
            String root = pattern.substring(2);
            return host.equals(root) || host.endsWith("." + root);
        }
        return host.equals(pattern);
    }

    /** Throws unless this extension may talk to the address. */
    void checkUrl(String url) throws Exception {
        URI u;
        try {
            u = new URI(url);
        } catch (Exception e) {
            throw new Exception("invalid address");
        }
        String sch = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.US), host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.US);
        if (host.length() == 0 || u.getUserInfo() != null || !(sch.equals("https") || sch.equals("http"))) {
            throw new Exception("invalid address");
        }
        boolean priv = AddonJson.privateHost(host);
        if (sch.equals("http") && !priv) {
            throw new Exception("blocked: plain http is only allowed on a private network (use https)");
        }
        if (priv && !allowPrivate) {
            throw new Exception("blocked: a public extension may not reach the private network (" + host + ")");
        }
        boolean ok = false;
        for (String p : hosts) {
            ok |= match(p, host);
        }
        if (!ok) {
            throw new Exception("blocked: the extension did not declare permission for " + host);
        }
        if (!priv && !allowPrivate) {
            // shortcut: the name is resolved again when connecting, so DNS rebinding is not covered; upgrade by pinning the checked address
            for (InetAddress a : InetAddress.getAllByName(host)) {
                if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress()) {
                    throw new Exception("blocked: " + host + " points into the private network");
                }
            }
        }
    }

    // ------------------------------------------------------------------ host calls

    @Override
    public String host(String name, String data) throws Exception {
        switch (name) {
            case "log": {
                int nl = data.indexOf('\n');
                log(nl > 0 ? data.substring(0, nl) : "info", nl > 0 ? data.substring(nl + 1) : data);
                return null;
            }
            case "sleep":
                Thread.sleep(Math.min(5000, Math.max(0, Long.parseLong(data.trim()))));
                return null;
            case "http":
                return http(new JSONObject(data));
            case "file.download":
                return downloadFile(new JSONObject(data));
            case "file.downloadSegments":
                return downloadSegments(new JSONObject(data));
            case "file.exists": {
                File f = resolve(data, false);
                return f.isFile() ? "1" : "0";
            }
            case "file.delete": {
                File f = resolve(data, false);
                boolean existed = f.exists();
                boolean ok = !existed || f.delete();
                return ok ? new JSONObject().put("success", true).toString() : new JSONObject().put("success", false).put("error", "cannot delete").toString();
            }
            case "file.size": {
                File f = resolve(data, false);
                return f.isFile() ? new JSONObject().put("success", true).put("size", f.length()).toString()
                        : new JSONObject().put("success", false).put("error", "file not found").toString();
            }
            case "file.readBytes":
                return readBytes(new JSONObject(data));
            case "file.quality":
                return quality(resolve(data, false));
            case "ffmpeg.copy":
                return copyConvert(new JSONObject(data));
            case "hash":
                return hash(new JSONArray(data));
            case "app.info":
                return appVersion;
            case "sys.timezone":
                return java.util.TimeZone.getDefault().getID();
            case "cancelled":
                return cancelled ? "1" : "0";
            case "deadline":
                return String.valueOf(deadlineAt == 0 ? 25000 : Math.max(0, deadlineAt - System.currentTimeMillis()));
            case "http.clearCookies":
                cookies.clear();
                return null;
            case "cred.get":
                need();
                return store.secretGet(data);
            case "cred.set": {
                need();
                JSONArray a = new JSONArray(data);
                if (a.getString(0).length() == 0 || a.getString(0).length() > 100 || a.getString(1).length() > MAX_VALUE) throw new Exception("credentials: key or value too large");
                store.secretSet(a.getString(0), a.getString(1));
                return null;
            }
            case "cred.remove":
                need();
                store.secretRemove(data);
                return null;
            case "config.all":
                return store.configJson();
            case "crypto.hmacSHA1": {
                JSONArray a = new JSONArray(data);
                javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA1");
                byte[] key = java.util.Base64.getDecoder().decode(a.getString(0));
                byte[] msg = java.util.Base64.getDecoder().decode(a.getString(1));
                mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA1"));
                return java.util.Base64.getEncoder().encodeToString(mac.doFinal(msg));
            }
            case "storage.get":
                need();
                return store.get(data);
            case "storage.set": {
                need();
                JSONArray a = new JSONArray(data);
                String k = a.getString(0), v = a.getString(1);
                if (k.length() == 0 || k.length() > 100 || v.length() > MAX_VALUE) {
                    throw new Exception("storage: key or value too large");
                }
                if (store.get(k) == null && store.count() >= MAX_KEYS) {
                    throw new Exception("storage: too many keys");
                }
                store.set(k, v);
                return null;
            }
            case "storage.remove":
                need();
                store.remove(data);
                return null;
            case "config.get":
                return store.config(data);
            default:
                throw new Exception("unknown host call");
        }
    }

    private void need() throws Exception {
        if (!storageAllowed) {
            throw new Exception("blocked: the extension did not declare the storage permission");
        }
    }

    // ------------------------------------------------------------------ private files

    /** Desktop tests point this at a temp folder; on the phone it is the app's private files folder. */
    static File filesDirOverride;

    static File filesDir() {
        return filesDirOverride != null ? filesDirOverride : Main.I.getFilesDir();
    }

    private File root() throws Exception {
        File root = new File(filesDir(), "ampc-downloads/" + JsStore.key(extensionKey));
        if (!root.isDirectory() && !root.mkdirs()) throw new Exception("cannot create private download folder");
        return root;
    }

    /** Maps a path the extension gave (relative, or absolute inside its own folder) to a file; anything else is refused. */
    private File resolve(String requested, boolean forWrite) throws Exception {
        if (!fileAllowed) throw new Exception("blocked: the extension did not declare file permission");
        if (requested == null || requested.length() == 0 || requested.length() > 400 || requested.indexOf('\\') >= 0
                || requested.indexOf('\0') >= 0 || requested.contains("..")) throw new Exception("invalid file path");
        File root = root();
        File target = requested.startsWith("/") ? new File(requested) : new File(root, requested);
        if (!target.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator)) throw new Exception("file path escaped its private folder");
        if (forWrite) {
            File parent = target.getParentFile();
            if (!parent.isDirectory() && !parent.mkdirs()) throw new Exception("cannot create download folder");
        }
        return target;
    }

    private static String fail(String message, String type, int status) throws Exception {
        JSONObject o = new JSONObject().put("success", false).put("error", message).put("error_message", message).put("error_type", type);
        if (status > 0) o.put("http_status", status);
        return o.toString();
    }

    /** Streams one address into out (redirects re-checked, secrets never forwarded to another origin). Returns the bytes written. */
    private long transfer(String url, JSONObject headers, int timeout, OutputStream out, long alreadyWritten, long startedAt) throws Exception {
        String originalOrigin = origin(url);
        for (int hop = 0; hop < 5; hop++) {
            checkUrl(url);
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            try {
                h.setConnectTimeout(timeout);
                h.setReadTimeout(timeout);
                h.setInstanceFollowRedirects(false);
                h.setRequestProperty("User-Agent", "AMP.C-extension/" + appVersion);
                boolean sameOrigin = originalOrigin.equals(origin(url));
                if (headers != null) for (Iterator<String> it = headers.keys(); it.hasNext();) {
                    String k = it.next(), v = headers.optString(k, "");
                    boolean sensitive = k.equalsIgnoreCase("authorization") || k.equalsIgnoreCase("cookie") || k.equalsIgnoreCase("proxy-authorization");
                    if ((!sensitive || sameOrigin) && k.matches("[A-Za-z0-9-]{1,60}") && !k.equalsIgnoreCase("host") && !k.equalsIgnoreCase("accept-encoding")
                            && v.indexOf('\n') < 0 && v.indexOf('\r') < 0) h.setRequestProperty(k, v);
                }
                if (sameOrigin) attachCookies(h, url);
                int code;
                try {
                    code = h.getResponseCode();
                } catch (IOException e) {
                    throw new Soft("network error (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")", "network", 0);
                }
                storeCookies(h, url);
                String loc = h.getHeaderField("Location");
                if (code >= 300 && code < 400 && loc != null) {
                    url = new URI(url).resolve(loc).toString();
                    continue;
                }
                if (code < 200 || code > 299) throw new Soft("HTTP " + code, code == 429 ? "rate_limit" : (code == 401 || code == 403 ? "auth_error" : (code == 404 ? "not_found" : "http_error")), code);
                long length = h.getContentLengthLong();
                if (length > MAX_FILE) throw new Soft("download exceeds the 512 MB safety limit", "too_large", 0);
                long written = 0;
                long lastReport = 0;
                try (InputStream in = h.getInputStream()) {
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        written += n;
                        if (cancelled) throw new Soft("cancelled", "cancelled", 0);
                        if (alreadyWritten + written > MAX_FILE || System.currentTimeMillis() - startedAt > MAX_TRANSFER_MS) throw new Soft("download limit reached", "too_large", 0);
                        out.write(buf, 0, n);
                        if (written - lastReport > 65536) {
                            lastReport = written;
                            PROGRESS.put(extensionKey, new long[]{alreadyWritten + written, length >= 0 ? alreadyWritten + length : -1});
                        }
                    }
                } catch (IOException e) {
                    throw new Soft("network error (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")", "network", 0);
                }
                PROGRESS.put(extensionKey, new long[]{alreadyWritten + written, length >= 0 ? alreadyWritten + length : -1});
                if (length >= 0 && written != length) throw new Soft("incomplete download", "network", 0);
                return written;
            } finally {
                h.disconnect();
            }
        }
        throw new Soft("too many redirects", "http_error", 0);
    }

    /** Downloads only to AMP.C's private extension folder. Transfer problems come back as {success:false,error,error_type}. */
    private String downloadFile(JSONObject r) throws Exception {
        PROGRESS.remove(extensionKey);
        File target = resolve(r.optString("path", "audio.bin"), true);
        File part = new File(target.getPath() + ".part");
        int timeout = Math.min(30000, Math.max(5000, r.optInt("timeout", 20000)));
        boolean published = false;
        try (FileOutputStream out = new FileOutputStream(part, false)) {
            long written = transfer(r.getString("url"), r.optJSONObject("headers"), timeout, out, 0, System.currentTimeMillis());
            out.getFD().sync();
            out.close();
            if (target.exists() && !target.delete()) throw new Soft("cannot replace the previous download", "io_error", 0);
            if (!part.renameTo(target)) throw new Soft("cannot publish the finished download", "io_error", 0);
            published = true;
            return new JSONObject().put("success", true).put("path", target.getAbsolutePath()).put("bytes", written).toString();
        } catch (Soft e) {
            return fail(e.getMessage(), e.type, e.status);
        } finally {
            if (!published && part.exists()) part.delete();
            PROGRESS.remove(extensionKey);
        }
    }

    /** Joins an ordered list of segment addresses (HLS parts) into one file. */
    private String downloadSegments(JSONObject r) throws Exception {
        File target = resolve(r.optString("path", "audio.bin"), true);
        File part = new File(target.getPath() + ".part");
        JSONArray segs = r.getJSONArray("segments");
        if (segs.length() == 0 || segs.length() > 6000) return fail("no segments to download", "invalid", 0);
        int timeout = Math.min(30000, Math.max(5000, r.optInt("timeout", 20000)));
        long started = System.currentTimeMillis(), total = 0;
        boolean published = false;
        try (FileOutputStream out = new FileOutputStream(part, false)) {
            for (int i = 0; i < segs.length(); i++) {
                String u = segs.optString(i, "");
                long before = out.getChannel().position();
                for (int attempt = 0; ; attempt++) {
                    try {
                        total += transfer(u, r.optJSONObject("headers"), timeout, out, total, started);
                        break;
                    } catch (Soft e) {
                        if (attempt >= 2 || "cancelled".equals(e.type) || "too_large".equals(e.type) || e.status == 403 || e.status == 404) throw e;
                        out.getChannel().truncate(before);
                        out.getChannel().position(before);
                        total = before;
                    }
                }
            }
            out.getFD().sync();
            out.close();
            if (target.exists() && !target.delete()) throw new Soft("cannot replace the previous download", "io_error", 0);
            if (!part.renameTo(target)) throw new Soft("cannot publish the finished download", "io_error", 0);
            published = true;
            return new JSONObject().put("success", true).put("path", target.getAbsolutePath()).put("bytes", total).put("segments", segs.length()).toString();
        } catch (Soft e) {
            return fail(e.getMessage(), e.type, e.status);
        } finally {
            if (!published && part.exists()) part.delete();
        }
    }

    private String readBytes(JSONObject r) throws Exception {
        File f = resolve(r.getString("path"), false);
        if (!f.isFile()) return fail("file not found", "not_found", 0);
        int length = Math.max(1, Math.min(65536, r.optInt("length", 4096)));
        long offset = Math.max(0, r.optLong("offset", 0));
        byte[] buf = new byte[length];
        int n;
        try (java.io.RandomAccessFile in = new java.io.RandomAccessFile(f, "r")) {
            in.seek(offset);
            n = in.read(buf);
        }
        if (n < 0) n = 0;
        byte[] got = java.util.Arrays.copyOf(buf, n);
        String data;
        if ("base64".equals(r.optString("encoding"))) {
            data = java.util.Base64.getEncoder().encodeToString(got);
        } else {
            StringBuilder b = new StringBuilder();
            for (byte x : got) b.append(String.format(Locale.US, "%02x", x & 255));
            data = b.toString();
        }
        return new JSONObject().put("success", true).put("data", data).put("length", n).toString();
    }

    /** FLAC STREAMINFO gives real sample rate / bit depth / length; other containers are reported as not measurable. */
    private String quality(File f) throws Exception {
        if (!f.isFile() || f.length() < 42) return fail("file not found", "not_found", 0);
        byte[] h = new byte[42];
        try (java.io.RandomAccessFile in = new java.io.RandomAccessFile(f, "r")) {
            in.readFully(h);
        }
        if (h[0] == 'f' && h[1] == 'L' && h[2] == 'a' && h[3] == 'C') {
            long rate = ((h[18] & 255L) << 12) | ((h[19] & 255L) << 4) | ((h[20] & 255L) >> 4);
            int bits = (((h[20] & 1) << 4) | ((h[21] & 255) >> 4)) + 1;
            long samples = ((h[21] & 15L) << 32) | ((h[22] & 255L) << 24) | ((h[23] & 255L) << 16) | ((h[24] & 255L) << 8) | (h[25] & 255L);
            JSONObject o = new JSONObject().put("success", true).put("bitDepth", bits).put("bit_depth", bits).put("sampleRate", rate).put("sample_rate", rate);
            if (rate > 0 && samples > 0) o.put("duration", samples / (double) rate);
            return o.toString();
        }
        return fail("quality is not measurable for this container", "unsupported", 0);
    }

    /** No FFmpeg ships with AMP.C: "-codec copy" is honoured when the input already plays as it is. */
    private String copyConvert(JSONObject r) throws Exception {
        File in = resolve(r.getString("input"), false), out = resolve(r.getString("output"), true);
        if (!in.isFile()) return fail("input file not found", "not_found", 0);
        String codec = r.optJSONObject("options") == null ? "" : r.optJSONObject("options").optString("codec", "");
        if (!codec.equals("copy") && !codec.equals("")) return fail("FFmpeg is not available in AMP.C (only stream copy is supported)", "unsupported", 0);
        try {
            AudioFileProbe.detect(in);
        } catch (IOException e) {
            return fail("the downloaded stream is not a playable audio container: " + e.getMessage(), "unsupported", 0);
        }
        if (!in.getCanonicalPath().equals(out.getCanonicalPath())) {
            if (out.exists() && !out.delete()) return fail("cannot replace the output file", "io_error", 0);
            if (!in.renameTo(out)) {
                try (InputStream is = new FileInputStream(in); FileOutputStream os = new FileOutputStream(out)) {
                    byte[] b = new byte[65536];
                    int n;
                    while ((n = is.read(b)) > 0) os.write(b, 0, n);
                }
                in.delete();
            }
        }
        return new JSONObject().put("success", true).put("path", out.getAbsolutePath()).toString();
    }

    private static String hash(JSONArray a) throws Exception {
        byte[] data = "s".equals(a.getString(1)) ? a.getString(2).getBytes("UTF-8") : java.util.Base64.getDecoder().decode(a.getString(2));
        String alg = a.getString(0);
        if (!alg.equals("SHA-256") && !alg.equals("SHA-1") && !alg.equals("MD5")) throw new Exception("unsupported hash");
        StringBuilder b = new StringBuilder();
        for (byte x : java.security.MessageDigest.getInstance(alg).digest(data)) b.append(String.format(Locale.US, "%02x", x & 255));
        return b.toString();
    }

    // ------------------------------------------------------------------ cookies (per extension, in memory)

    private void attachCookies(HttpURLConnection h, String url) {
        try {
            Map<String, String> jar = cookies.get(new URI(url).getHost().toLowerCase(Locale.US));
            if (jar == null || jar.isEmpty() || h.getRequestProperty("Cookie") != null) return;
            StringBuilder b = new StringBuilder();
            for (Map.Entry<String, String> e : jar.entrySet()) b.append(b.length() > 0 ? "; " : "").append(e.getKey()).append('=').append(e.getValue());
            h.setRequestProperty("Cookie", b.toString());
        } catch (Exception ignored) {
        }
    }

    private void storeCookies(HttpURLConnection h, String url) {
        try {
            List<String> sc = h.getHeaderFields().get("Set-Cookie");
            if (sc == null) return;
            String host = new URI(url).getHost().toLowerCase(Locale.US);
            Map<String, String> jar = cookies.get(host);
            if (jar == null) {
                jar = new LinkedHashMap<>();
                cookies.put(host, jar);
            }
            for (String c : sc) {
                String[] parts = c.split(";");
                int eq = parts[0].indexOf('=');
                if (eq <= 0 || jar.size() > 60) continue;
                String name = parts[0].substring(0, eq).trim(), value = parts[0].substring(eq + 1).trim();
                boolean dead = value.length() == 0;
                for (String p : parts) if (p.trim().toLowerCase(Locale.US).matches("max-age=(0|-\\d+)")) dead = true;
                if (dead) jar.remove(name); else jar.put(name, value);
            }
        } catch (Exception ignored) {
        }
    }

    private static String origin(String value) throws Exception {
        URI u = new URI(value);
        int port = u.getPort() >= 0 ? u.getPort() : ("https".equalsIgnoreCase(u.getScheme()) ? 443 : 80);
        return u.getScheme().toLowerCase(Locale.US) + "://" + u.getHost().toLowerCase(Locale.US) + ":" + port;
    }

    private String http(JSONObject r) throws Exception {
        String url = r.getString("url"), method = r.optString("method", "GET").toUpperCase(Locale.US);
        if (!java.util.Arrays.asList("GET", "POST", "PUT", "DELETE", "HEAD", "PATCH").contains(method)) {
            throw new Exception("unsupported method");
        }
        String body = r.isNull("body") ? null : r.getString("body");
        int timeout = Math.min(20000, r.optInt("timeout", 0) > 0 ? r.optInt("timeout") : 12000);
        long t0 = System.currentTimeMillis();
        for (int hop = 0; hop < 5; hop++) {
            checkUrl(url);   // every redirect hop is checked again, so a redirect cannot leave the declared hosts
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            try {
                h.setConnectTimeout(timeout);
                h.setReadTimeout(timeout);
                h.setInstanceFollowRedirects(false);
                h.setRequestMethod(method);
                h.setRequestProperty("User-Agent", "AMP.C-extension/" + appVersion);
                JSONObject hd = r.optJSONObject("headers");
                for (Iterator<String> it = hd == null ? new ArrayList<String>().iterator() : hd.keys(); it.hasNext(); ) {
                    String k = it.next(), v = hd.optString(k, "");
                    String lk = k.toLowerCase(Locale.US);
                    if (k.matches("[A-Za-z0-9-]{1,60}") && !lk.equals("host") && !lk.equals("content-length") && !lk.equals("connection") && !lk.equals("accept-encoding")
                            && v.indexOf('\n') < 0 && v.indexOf('\r') < 0) {
                        h.setRequestProperty(k, v);
                    }
                }
                attachCookies(h, url);
                if (body != null && !method.equals("GET") && !method.equals("HEAD")) {
                    byte[] b = body.getBytes("UTF-8");
                    h.setDoOutput(true);
                    h.setFixedLengthStreamingMode(b.length);
                    try (OutputStream o = h.getOutputStream()) {
                        o.write(b);
                    }
                }
                int code = h.getResponseCode();
                storeCookies(h, url);
                if (code >= 300 && code < 400 && h.getHeaderField("Location") != null) {
                    url = new URI(url).resolve(h.getHeaderField("Location")).toString();
                    if (code == 303 || ((code == 301 || code == 302) && method.equals("POST"))) {
                        method = "GET";
                        body = null;
                    }
                    continue;
                }
                InputStream in = code >= 400 ? h.getErrorStream() : h.getInputStream();
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                if (in != null) {
                    try {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            bo.write(buf, 0, n);
                            if (bo.size() > MAX_BODY) {
                                throw new Exception("the answer is larger than " + (MAX_BODY >> 20) + " MB");
                            }
                        }
                    } finally {
                        in.close();
                    }
                }
                JSONObject hs = new JSONObject();
                for (Map.Entry<String, java.util.List<String>> e : h.getHeaderFields().entrySet()) {
                    if (e.getKey() != null && !e.getValue().isEmpty()) {
                        hs.put(e.getKey().toLowerCase(Locale.US), String.join(", ", e.getValue()));
                    }
                }
                // the address is logged without its query string: tokens often live there
                log("debug", method + " " + new URI(url).getHost() + new URI(url).getPath() + " -> " + code + " (" + (System.currentTimeMillis() - t0) + " ms)");
                JSONObject result = new JSONObject().put("status", code).put("statusText", h.getResponseMessage() == null ? "" : h.getResponseMessage())
                        .put("headers", hs).put("body", bo.toString("UTF-8"));
                if (r.optBoolean("binary", false)) result.put("bodyBase64", java.util.Base64.getEncoder().encodeToString(bo.toByteArray()));
                return result.toString();
            } catch (IOException e) {
                throw new Exception("network error (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")");
            } finally {
                h.disconnect();
            }
        }
        throw new Exception("too many redirects");
    }
}
