package com.aura.player;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 14.6: "YouTube (quick)" \u2014 a built-in, always-on source, not a JavaScript extension and not something the user
 * installs or can delete. It talks to YouTube Music's own InnerTube API (the same calls the music.youtube.com web
 * player and the YouTube Music Android app make against their own service) to search and to resolve a playable
 * address, and the address is streamed progressively straight from YouTube's CDN \u2014 there is no download-to-file
 * step, which is what makes it start quickly.
 *
 * v1 scope: only adaptive-audio formats that already carry a direct, unprotected {@code url} are used. Some formats
 * are protected by a "signatureCipher"/"cipher" that must be decoded with logic extracted from YouTube's own player
 * script (the technique yt-dlp/NewPipe use); that decoding is not implemented yet, so a track that only offers
 * cipher-protected audio throws {@link AddonError.Kind#UNSUPPORTED} with a clear message instead of silently failing.
 * In practice an ANDROID_MUSIC client request returns a direct url for the great majority of tracks.
 */
final class YtQuickAdapter extends AddonAdapter {
    private static final String KEY = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30";   // the public web-client key music.youtube.com itself ships
    private static final String SEARCH_URL = "https://music.youtube.com/youtubei/v1/search?key=" + KEY + "&prettyPrint=false";
    private static final String PLAYER_URL = "https://music.youtube.com/youtubei/v1/player?key=" + KEY + "&prettyPrint=false";

    private static AddonStore.Addon BUILTIN;

    /** 14.10: set by StreamPlayer when Android's player rejected an Opus/WebM stream; from then on AAC (m4a) is chosen first. */
    static volatile boolean preferAac;
    /** og56: last-resort flag set by StreamPlayer when even the AAC stream failed through the loopback proxy: use the direct address. */
    static volatile boolean noProxy;

    /** og56: the YouTube audio quality the listener picked (saved). auto = highest bitrate, aac = best AAC/m4a, medium ~128 kbps, low = data saver. */
    static volatile String mode = "auto";
    static final String[][] MODES = {
            {"auto", "Best available", "Highest bitrate YouTube offers (usually Opus, ~160 kbps)"},
            {"aac", "Best AAC (m4a)", "Highest AAC, the most compatible format on every phone"},
            {"medium", "Standard", "About 128 kbps, uses less data"},
            {"low", "Data saver", "About 48 to 70 kbps, smallest data use"}};

    static void loadMode(android.content.Context c) {
        try {
            String m = c.getApplicationContext().getSharedPreferences("ampc_yt_quality", 0).getString("mode", "auto");
            for (String[] k : MODES) {
                if (k[0].equals(m)) {
                    mode = m;
                    return;
                }
            }
        } catch (Exception ignored) {
        }
    }

    static void setMode(android.content.Context c, String m) {
        mode = m;
        preferAac = false;   // a new choice starts fresh; the Opus-to-AAC safety net still works
        try {
            c.getApplicationContext().getSharedPreferences("ampc_yt_quality", 0).edit().putString("mode", m).apply();
        } catch (Exception ignored) {
        }
    }

    static String modeLabel() {
        for (String[] k : MODES) {
            if (k[0].equals(mode)) {
                return k[1];
            }
        }
        return MODES[0][1];
    }

    /** The single, shared, in-memory add-on object. Never read from or written to disk: it cannot be "removed" by mistake. */
    static synchronized AddonStore.Addon builtin() {
        if (BUILTIN == null) {
            AddonJson.Manifest m = new AddonJson.Manifest();
            m.id = "ytquick";
            m.name = "YouTube (quick)";
            m.description = "Built in. Searches YouTube Music directly and streams the song as it plays, with no download step first, so it starts right away.";
            m.version = "1";
            m.protocol = "ytquick";
            m.format = "ytquick";
            m.caps.add("search");
            m.caps.add("stream");
            m.hosts.add("*.googlevideo.com");
            m.hosts.add("music.youtube.com");
            m.hosts.add("youtubei.googleapis.com");
            m.auth.type = "none";
            AddonJson.Quality q = new AddonJson.Quality();
            q.id = "auto";
            q.label = "Auto";
            m.qualities.add(q);
            AddonStore.Addon a = new AddonStore.Addon();
            a.base = "ytquick://builtin";
            a.manifestJson = "{}";
            a.enabled = true;
            a.quality = "auto";
            a.m = m;
            BUILTIN = a;
        }
        return BUILTIN;
    }

    @Override
    String id() {
        return "ytquick";
    }

    @Override
    String label() {
        return "YouTube (quick)";
    }

    @Override
    JSONObject detect(String base) {
        return null;   // never added by address; only the built-in instance above is ever used
    }

    @Override
    List<AddonJson.Track> search(AddonStore.Addon a, String q, int limit) throws Exception {
        try {
            List<AddonJson.Track> np = NpYt.search(q, limit);   // og62: NewPipeExtractor first, it follows YouTube's changes
            if (np != null && !np.isEmpty()) {
                return np;
            }
        } catch (Throwable ignored) {
        }
        return searchLegacy(q, limit);
    }

    private List<AddonJson.Track> searchLegacy(String q, int limit) throws Exception {
        JSONObject client = new JSONObject().put("clientName", "WEB_REMIX").put("clientVersion", "1.20231213.01.00")
                .put("hl", "en").put("gl", "US");
        JSONObject body = new JSONObject().put("context", new JSONObject().put("client", client)).put("query", q);
        JSONObject resp = postJson(SEARCH_URL, body, null);

        List<JSONObject> renderers = new ArrayList<>();
        collect(resp, "musicResponsiveListItemRenderer", renderers);

        List<AddonJson.Track> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JSONObject r : renderers) {
            if (out.size() >= limit) {
                break;
            }
            String vid = firstString(r, "videoId");
            String title = flexText(r, 0);
            if (vid == null || title == null || title.trim().length() == 0 || !seen.add(vid)) {
                continue;
            }
            String sub = flexText(r, 1);
            String artists = "";
            Integer durationSec = null;
            if (sub != null) {
                for (String part : sub.split("\\s*\u2022\\s*")) {
                    String p = part.trim();
                    if (p.length() == 0 || p.equalsIgnoreCase("Song") || p.equalsIgnoreCase("Video")) {
                        continue;
                    }
                    if (p.matches("\\d{1,2}(:\\d{2}){1,2}")) {
                        durationSec = parseDuration(p);
                        continue;
                    }
                    if (artists.length() == 0) {
                        artists = p;
                    }
                }
            }
            AddonJson.Track t = new AddonJson.Track();
            t.id = vid;
            t.title = title.trim();
            t.artists = artists;
            t.duration = durationSec == null ? 0 : durationSec;
            t.artwork = thumbUrl(r);
            out.add(t);
        }
        return out;
    }

    /** One way of asking YouTube for a song: the client identity, the User-Agent it goes with, and whether the account cookie belongs with it. */
    private static final class Client {
        final String name, version, ua;
        final JSONObject extra;
        final boolean web;

        Client(String name, String version, String ua, JSONObject extra, boolean web) {
            this.name = name;
            this.version = version;
            this.ua = ua;
            this.extra = extra;
            this.web = web;
        }

        JSONObject context() throws Exception {
            JSONObject c = new JSONObject().put("clientName", name).put("clientVersion", version).put("hl", "en").put("gl", "US");
            if (extra != null) {
                Iterator<String> it = extra.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    c.put(k, extra.get(k));
                }
            }
            return c;
        }
    }

    /**
     * 14.7: clients are tried in turn. A guest used to stop at the first "Please sign in" from the single music-app client;
     * now the next client is asked, and only when every one of them refuses does the player report it. When the person has
     * signed in with Google, the web client goes first because it is the one that carries the account.
     */
    private static List<Client> clients() throws Exception {
        List<Client> l = new ArrayList<>();
        Client web = new Client("WEB_REMIX", "1.20231213.01.00", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36", null, true);
        Client vr = new Client("ANDROID_VR", "1.60.19", "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                new JSONObject().put("androidSdkVersion", 32).put("deviceMake", "Oculus").put("deviceModel", "Quest 3").put("osName", "Android").put("osVersion", "12L"), false);
        Client music = new Client("ANDROID_MUSIC", "7.27.52", "com.google.android.apps.youtube.music/7.27.52 (Linux; U; Android 11) gzip",
                new JSONObject().put("androidSdkVersion", 30), false);
        Client ios = new Client("IOS", "20.10.4", "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                new JSONObject().put("deviceMake", "Apple").put("deviceModel", "iPhone16,2").put("osName", "iPhone").put("osVersion", "18.3.2.22D82"), false);
        if (YtSession.signedIn()) {
            l.add(web);
        }
        l.add(vr);
        l.add(music);
        l.add(ios);
        return l;
    }

    @Override
    AddonJson.Stream resolve(AddonStore.Addon a, AddonJson.Track t, AddonJson.Quality q) throws Exception {
        String npWhy = null;
        try {
            AddonJson.Stream ns = resolveNp(t);   // og62: NewPipeExtractor (deciphered, un-throttled, checked address)
            if (ns != null) {
                return ns;
            }
        } catch (AddonError e) {
            if (e.kind == AddonError.Kind.NETWORK || e.kind == AddonError.Kind.RATE) {
                throw e;
            }
            npWhy = e.getMessage();
        } catch (Throwable e) {
            npWhy = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        }
        AddonError first = null;
        for (Client c : clients()) {
            try {
                return resolveWith(c, t);
            } catch (AddonError e) {
                if (e.kind == AddonError.Kind.NETWORK || e.kind == AddonError.Kind.RATE) {
                    throw e;   // the connection itself is the problem: another client will not help
                }
                if (first == null) {
                    first = e;
                }
            }
        }
        if (first != null && first.kind == AddonError.Kind.AUTH) {
            throw new AddonError(AddonError.Kind.AUTH, (YtSession.signedIn()
                    ? "YouTube still asks for a sign-in for this song even with your account. Try another song or sign in again."
                    : "YouTube asks for a sign-in for this song. Stream > Add-ons > YouTube account: sign in with Google, or keep using it as a guest and try another song."));
        }
        String extra = npWhy != null && npWhy.length() > 0 ? " [" + (npWhy.length() > 140 ? npWhy.substring(0, 140) : npWhy) + "]" : "";
        if (first != null) {
            throw new AddonError(first.kind, first.getMessage() + extra);
        }
        throw new AddonError(AddonError.Kind.NOT_FOUND, "YouTube cannot play this right now" + extra);
    }

    /** og62: resolve with NewPipeExtractor. Every candidate address is probed first; a dead one is never given to the player. */
    private AddonJson.Stream resolveNp(AddonJson.Track t) throws Exception {
        List<NpYt.Pick> picks = NpYt.resolve(t.id, mode, preferAac);
        int tried = 0;
        for (NpYt.Pick p : picks) {
            if (tried++ >= 4) {
                break;
            }
            if (!NpYt.probe(p.url, p.ua)) {
                continue;
            }
            AddonJson.Stream s = new AddonJson.Stream();
            s.url = p.url;
            String mime = p.mime == null ? "" : p.mime;
            if (p.len > 0 && !noProxy) {
                try {
                    String local = downloadToCache(p.url, p.ua, p.len, mime, t.id, p.bitrate);
                    if (local != null) {
                        s.url = "file://" + local;
                    }
                } catch (Exception ignored) {
                }
                if (!s.url.startsWith("file://")) {
                    s.url = YtProxy.register(p.url, p.ua, p.len, mime.length() > 0 ? mime : "audio/webm");
                }
            }
            s.format = mime.contains("opus") || mime.contains("webm") ? "opus" : mime.contains("mp4") ? "aac" : "";
            s.bitrate = p.bitrate / 1000;
            s.sampleRate = p.sampleRate;
            if (!s.url.startsWith("file://")) {
                s.headers.put("User-Agent", p.ua);
            }
            return s;
        }
        throw new AddonError(AddonError.Kind.NOT_FOUND, "YouTube refused every audio address for this song (blocked). Try another song.");
    }

    private AddonJson.Stream resolveWith(Client c, AddonJson.Track t) throws Exception {
        JSONObject body = new JSONObject().put("context", new JSONObject().put("client", c.context())).put("videoId", t.id)
                .put("contentCheckOk", true).put("racyCheckOk", true);
        JSONObject resp = postJson(PLAYER_URL, body, c);

        JSONObject playability = resp.optJSONObject("playabilityStatus");
        String status = playability == null ? "" : playability.optString("status", "");
        if (!"OK".equals(status)) {
            String reason = playability == null ? "" : playability.optString("reason", "");
            if ("LOGIN_REQUIRED".equals(status)) {
                throw new AddonError(AddonError.Kind.AUTH, reason.length() > 0 ? reason : "This video needs a sign-in");
            }
            throw new AddonError(AddonError.Kind.NOT_FOUND, reason.length() > 0 ? reason : "YouTube cannot play this right now");
        }
        JSONObject sd = resp.optJSONObject("streamingData");
        JSONArray formats = sd == null ? null : sd.optJSONArray("adaptiveFormats");
        JSONObject best = null;
        long bestBitrate = Long.MIN_VALUE;
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                JSONObject f = formats.optJSONObject(i);
                if (f == null) {
                    continue;
                }
                String mime = f.optString("mimeType", "");
                if (!mime.startsWith("audio/")) {
                    continue;
                }
                String url = f.optString("url", "");
                if (url.length() == 0) {
                    continue;   // signature-protected; not decoded in this version, so skipped rather than guessed at
                }
                int br = f.optInt("bitrate", 0);
                // 14.9: maximum quality = the highest-bitrate audio YouTube offers (usually Opus). Buffering is handled by YtProxy.
                boolean aac = mime.contains("mp4a");
                long score;
                if ("aac".equals(mode)) {
                    score = aac ? 1000000000L + br : br;
                } else if ("medium".equals(mode)) {
                    score = br <= 140000 ? 500000000L + br : -br;   // best at or under ~128 kbps, otherwise the smallest above it
                } else if ("low".equals(mode)) {
                    score = br <= 70000 ? 500000000L + br : -br;
                } else {
                    score = br;
                }
                if (preferAac && aac) {
                    score += 2000000000L;   // 14.10 safety net: Android rejected Opus, so AAC wins whatever the mode
                }
                if (score > bestBitrate) {
                    bestBitrate = score;
                    best = f;
                }
            }
        }
        if (best == null) {
            throw new AddonError(AddonError.Kind.UNSUPPORTED, "This track only offered signature-protected audio, which this version cannot decode yet \u2014 try a download add-on for it instead");
        }
        AddonJson.Stream s = new AddonJson.Stream();
        s.url = best.getString("url");
        long len = 0;
        try {
            len = Long.parseLong(best.optString("contentLength", "0"));
        } catch (NumberFormatException ignored) {
        }
        if (len <= 0) {
            java.util.regex.Matcher cm = java.util.regex.Pattern.compile("[?&]clen=(\\d+)").matcher(s.url);
            if (cm.find()) {
                len = Long.parseLong(cm.group(1));
            }
        }
        String mimeType = best.optString("mimeType", "audio/webm");
        if (len > 0 && !noProxy) {
            // og58: the phone's MediaPlayer hangs on live googlevideo streaming, so fetch the song to the app cache first
            // (ranged pieces, which YouTube always serves) and play the local file. Any failure falls back to the proxy below.
            try {
                String local = downloadToCache(s.url, c.ua, len, mimeType, t.id, best.optInt("bitrate", 0));
                if (local != null) {
                    s.url = "file://" + local;
                }
            } catch (Exception ignored) {
            }
        }
        if (len > 0 && !noProxy && !s.url.startsWith("file://")) {
            s.url = YtProxy.register(s.url, c.ua, len, best.optString("mimeType", "audio/webm"));   // ranged, throttle-safe delivery to MediaPlayer
        }
        String mime = best.optString("mimeType", "");
        s.format = mime.contains("opus") ? "opus" : mime.contains("mp4a") ? "aac" : mime.contains("webm") ? "webm" : "";
        s.bitrate = best.optInt("bitrate", 0) / 1000;
        if (!s.url.startsWith("file://")) {
            s.headers.put("User-Agent", c.ua);   // the CDN address is tied to the client that asked for it
        }
        s.sampleRate = best.optInt("audioSampleRate", 0);
        return s;
    }

    // ------------------------------------------------------------------ og58: local cache of the song

    private static java.io.File cacheDir() {
        java.io.File d = new java.io.File(Main.I.getCacheDir(), "ytaudio");
        d.mkdirs();
        return d;
    }

    /** True for a file this adapter wrote in its own cache folder (the add-on file check lets those through). */
    static boolean ownsFile(String url) {
        try {
            return url != null && url.startsWith("file://" + cacheDir().getPath() + "/") && !url.contains("..");
        } catch (Throwable e) {
            return false;
        }
    }

    private static String downloadToCache(String url, String ua, long len, String mime, String id, int bitrate) throws Exception {
        String safe = id == null ? "x" : id.replaceAll("[^A-Za-z0-9_-]", "");
        if (safe.length() == 0) {
            return null;
        }
        java.io.File dir = cacheDir();
        java.io.File f = new java.io.File(dir, safe + "_" + bitrate + (mime.contains("mp4") ? ".m4a" : ".webm"));
        if (f.exists() && f.length() == len) {
            f.setLastModified(System.currentTimeMillis());
            return f.getPath();
        }
        java.io.File part = new java.io.File(dir, f.getName() + ".part");
        long deadline = System.currentTimeMillis() + 120000;
        try (java.io.OutputStream out = new java.io.FileOutputStream(part)) {
            long pos = 0;
            final long piece = 1024 * 1024;
            byte[] buf = new byte[16384];
            while (pos < len) {
                long end = Math.min(len - 1, pos + piece - 1);
                boolean ok = false;
                for (int attempt = 0; attempt < 3 && !ok; attempt++) {
                    if (System.currentTimeMillis() > deadline) {
                        throw new java.io.IOException("download too slow");
                    }
                    HttpURLConnection h = null;
                    long got = 0;
                    try {
                        h = (HttpURLConnection) new URL(url + (url.indexOf('?') >= 0 ? "&" : "?") + "range=" + pos + "-" + end).openConnection();
                        h.setConnectTimeout(10000);
                        h.setReadTimeout(10000);
                        h.setRequestProperty("User-Agent", ua);
                        h.setRequestProperty("Accept", "*/*");
                        int code = h.getResponseCode();
                        if (code != 200 && code != 206) {
                            continue;
                        }
                        java.io.InputStream in = h.getInputStream();
                        int n;
                        long want = end - pos + 1;
                        while (got < want && (n = in.read(buf, 0, (int) Math.min(buf.length, want - got))) > 0) {
                            out.write(buf, 0, n);
                            got += n;
                        }
                        if (got == want) {
                            ok = true;
                        } else {
                            throw new java.io.IOException("short piece");
                        }
                    } catch (java.io.IOException e) {
                        if (got > 0) {
                            throw e;   // part of this piece is already in the file, a clean retry is not possible
                        }
                    } finally {
                        if (h != null) {
                            h.disconnect();
                        }
                    }
                }
                if (!ok) {
                    throw new java.io.IOException("CDN refused piece at " + pos);
                }
                pos = end + 1;
            }
        } catch (Exception e) {
            part.delete();
            throw e;
        }
        if (part.length() != len || !part.renameTo(f)) {
            part.delete();
            return null;
        }
        // keep the cache small: newest 12 songs only
        java.io.File[] all = dir.listFiles();
        if (all != null && all.length > 12) {
            java.util.Arrays.sort(all, new java.util.Comparator<java.io.File>() {
                @Override
                public int compare(java.io.File x, java.io.File y) {
                    return Long.compare(y.lastModified(), x.lastModified());
                }
            });
            for (int i = 12; i < all.length; i++) {
                if (!all[i].equals(f)) {
                    all[i].delete();
                }
            }
        }
        return f.getPath();
    }

    // ------------------------------------------------------------------ InnerTube plumbing

    private static JSONObject postJson(String url, JSONObject body, Client c) throws Exception {
        byte[] out = body.toString().getBytes("UTF-8");
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(12000);
            h.setReadTimeout(12000);
            h.setInstanceFollowRedirects(true);
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json");
            h.setRequestProperty("Accept", "application/json");
            h.setRequestProperty("User-Agent", c == null ? "com.google.android.apps.youtube.music/7.27.52 (Linux; U; Android 11) gzip" : c.ua);
            if (c != null && c.web) {
                // signed in with Google: the same headers music.youtube.com's own web player sends, to YouTube only
                String auth = YtSession.authorization();
                if (auth != null) {
                    h.setRequestProperty("Cookie", YtSession.cookie());
                    h.setRequestProperty("Authorization", auth);
                    h.setRequestProperty("Origin", YtSession.ORIGIN);
                    h.setRequestProperty("X-Origin", YtSession.ORIGIN);
                    h.setRequestProperty("X-Goog-AuthUser", "0");
                }
            }
            h.getOutputStream().write(out);
            int code;
            try {
                code = h.getResponseCode();
            } catch (IOException e) {
                throw new AddonError(AddonError.Kind.NETWORK, "Cannot reach YouTube (" + (e.getMessage() == null ? "network error" : e.getMessage()) + ")");
            }
            if (code == 429) {
                throw new AddonError(AddonError.Kind.RATE, "YouTube says: too many requests");
            }
            if (code < 200 || code > 299) {
                throw new AddonError(AddonError.Kind.NETWORK, "YouTube answered " + code);
            }
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    b.write(buf, 0, n);
                    if (b.size() > 4 << 20) {
                        throw new AddonError(AddonError.Kind.PROTOCOL, "The answer is too large");
                    }
                }
            } catch (IOException e) {
                throw new AddonError(AddonError.Kind.NETWORK, "The connection broke while reading");
            }
            try {
                return new JSONObject(new String(b.toByteArray(), "UTF-8"));
            } catch (org.json.JSONException e) {
                throw new AddonError(AddonError.Kind.PROTOCOL, "YouTube did not answer with JSON");
            }
        } finally {
            h.disconnect();
        }
    }

    private static int parseDuration(String s) {
        try {
            int sec = 0;
            for (String p : s.trim().split(":")) {
                sec = sec * 60 + Integer.parseInt(p.trim());
            }
            return sec;
        } catch (Exception e) {
            return 0;
        }
    }

    private static String flexText(JSONObject r, int idx) {
        JSONArray cols = r.optJSONArray("flexColumns");
        if (cols == null || idx >= cols.length()) {
            return null;
        }
        JSONObject col = cols.optJSONObject(idx);
        JSONObject fc = col == null ? null : col.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        JSONObject text = fc == null ? null : fc.optJSONObject("text");
        JSONArray runs = text == null ? null : text.optJSONArray("runs");
        if (runs == null) {
            return null;
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) {
                b.append(run.optString("text", ""));
            }
        }
        return b.toString();
    }

    private static String thumbUrl(JSONObject r) {
        try {
            JSONArray thumbs = r.getJSONObject("thumbnail").getJSONObject("musicThumbnailRenderer").getJSONObject("thumbnail").getJSONArray("thumbnails");
            return thumbs.getJSONObject(thumbs.length() - 1).optString("url", "");
        } catch (Exception e) {
            return "";
        }
    }

    /** Depth-first search of a JSON tree for every object value stored under {@code key}, wherever it is nested. */
    private static void collect(Object node, String key, List<JSONObject> out) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            Object v = o.opt(key);
            if (v instanceof JSONObject) {
                out.add((JSONObject) v);
            }
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                collect(o.opt(it.next()), key, out);
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collect(a.opt(i), key, out);
            }
        }
    }

    /** Depth-first search of a JSON tree for the first string value stored under {@code key}. */
    private static String firstString(Object node, String key) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            Object v = o.opt(key);
            if (v instanceof String) {
                return (String) v;
            }
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String found = firstString(o.opt(it.next()), key);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = firstString(a.opt(i), key);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
