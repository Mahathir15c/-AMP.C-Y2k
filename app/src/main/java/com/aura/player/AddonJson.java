package com.aura.player;

import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** 13.0: AMP.C Add-on API 1 (see addon-sdk/ADDON_API.md). Pure Java, desktop-tested. Never reads more than the spec names. */
final class AddonJson {
    static final int API = 1;
    private static final Set<String> KNOWN = new LinkedHashSet<>(java.util.Arrays.asList("search", "stream", "metadata", "artwork", "playlists", "lyrics"));
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9._-]{1,32}"), HEADER = Pattern.compile("[A-Za-z0-9-]{1,40}");

    static final class Quality {
        String id = "", label = "", format = "";
        int bitrate, sampleRate, bitDepth;

        String describe() {
            StringBuilder b = new StringBuilder(label);
            String d = (format.length() > 0 ? format.toUpperCase() : "") + (bitDepth > 0 ? " " + bitDepth + "-bit" : "")
                    + (sampleRate > 0 ? " " + (sampleRate % 1000 == 0 ? sampleRate / 1000 + "" : sampleRate / 1000.0 + "") + " kHz" : "")
                    + (bitrate > 0 ? " " + bitrate + " kbps" : "");
            return d.trim().length() > 0 ? b.append(" · ").append(d.trim()).toString() : b.toString();
        }
    }

    static final class Auth {
        String type = "none", header = "X-API-Key", label = "";
        boolean stream;
    }

    static final class Manifest {
        String id = "", name = "", version = "", description = "", icon = "", website = "", terms = "";
        Set<String> caps = new LinkedHashSet<>();
        List<String> formats = new ArrayList<>();
        List<Quality> qualities = new ArrayList<>();
        Auth auth = new Auth();
        /** 13.6: which protocol adapter talks to this add-on ("ampc-http" when the manifest does not say). */
        String protocol = "ampc-http";
        /** 13.6: lowest AMP.C versionCode the add-on works with; 0 = any. */
        int minApp;
        /** 13.6: extra hosts the add-on may stream audio from (its own host is always allowed). */
        List<String> hosts = new ArrayList<>();
        /** 14.0 JavaScript extensions ("ampc-js"): author, entry file, its SHA-256, format ("ampc-js" or "musicfree"), storage permission, user settings. */
        String author = "", main = "main.js", sha256 = "", format = "ampc-js";
        boolean storage, file, allowPrivate;
        /** 14.5: non-empty when the extension needs something AMP.C cannot provide (for example Mornye signed sessions); it cannot be installed. */
        String unsupported = "";
        List<Setting> config = new ArrayList<>();

        /** True when the extension may contact any public host (a MusicFree-format plugin cannot declare hosts). */
        boolean anyHost() {
            return hosts.contains("*");
        }
    }

    /** 14.0: a value the user enters for an extension (for example an API key). Secret values are stored in the Keystore vault. */
    static final class Setting {
        String key = "", label = "", type = "string", def = "", desc = "";
        boolean secret, required;
        List<String> options = new ArrayList<>();
    }

    /** 14.0: lyrics a provider really supplied: time-stamped LRC text and/or plain text. Either may be empty, never invented. */
    static final class Lyrics {
        String synced = "", plain = "";
    }

    static final class Playlist {
        String id = "", title = "";
        int count;
    }

    static final class Track {
        String id = "", title = "", artists = "", album = "", artwork = "";
        int duration;
        /** 14.0: opaque JSON an extension attached to the result and gets back when the song is played (at most 8 KB). */
        String extra = "";
    }

    static final class Stream {
        String url = "", format = "";
        int bitrate, sampleRate, bitDepth;
        Map<String, String> headers = new LinkedHashMap<>();
    }

    private static String str(JSONObject o, String k, int max) {
        String s = o.isNull(k) ? "" : o.optString(k, "").trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String url(JSONObject o, String k) {
        String s = str(o, k, 500);
        return s.startsWith("https://") || s.startsWith("http://") ? s : "";
    }

    static Manifest manifest(JSONObject o) throws Exception {
        if (o.optInt("api", 0) != API) {
            throw new Exception("This is not an AMP.C add-on (\"api\" must be 1)");
        }
        Manifest m = new Manifest();
        m.id = str(o, "id", 100);
        m.name = str(o, "name", 100);
        if (m.id.length() == 0 || m.name.length() == 0) {
            throw new Exception("The add-on has no id or name");
        }
        String pr = str(o, "protocol", 40).toLowerCase();
        if (pr.length() > 0) {
            int sl = pr.indexOf('/');
            pr = sl > 0 ? pr.substring(0, sl) : pr;
            if (!Pattern.compile("[a-z0-9._-]{1,30}").matcher(pr).matches()) {
                throw new Exception("The add-on names an invalid protocol");
            }
            m.protocol = pr;
        }
        m.minApp = Math.max(0, o.optInt("minApp", 0));
        JSONObject pm = o.optJSONObject("permissions");
        JSONArray ph = pm == null ? null : pm.optJSONArray("hosts");
        for (int i = 0; ph != null && i < ph.length() && m.hosts.size() < 40; i++) {
            String h = ph.optString(i, "").trim().toLowerCase();
            if (Pattern.compile("(\\*\\.)?[a-z0-9.-]{1,100}|\\*").matcher(h).matches() && !m.hosts.contains(h)) {
                m.hosts.add(h);
            }
        }
        m.author = str(o, "author", 100);
        m.storage = pm != null && pm.optBoolean("storage", false);
        m.file = pm != null && pm.optBoolean("file", false);
        m.allowPrivate = pm != null && pm.optBoolean("allowPrivate", false);
        m.unsupported = str(o, "unsupported", 200);
        String fm = str(o, "format", 20).toLowerCase();
        m.format = fm.equals("musicfree") ? "musicfree" : (fm.equals("spotiflac") ? "spotiflac" : "ampc-js");
        if (str(o, "main", 100).length() > 0) {
            m.main = str(o, "main", 100);
        }
        m.sha256 = str(o, "sha256", 64).toLowerCase();
        JSONArray cf = o.optJSONArray("config");
        for (int i = 0; cf != null && i < cf.length() && m.config.size() < 12; i++) {
            JSONObject x = cf.optJSONObject(i);
            if (x != null && Pattern.compile("[A-Za-z0-9_.-]{1,40}").matcher(str(x, "key", 40)).matches()) {
                Setting st = new Setting();
                st.key = str(x, "key", 40);
                st.label = str(x, "label", 60).length() > 0 ? str(x, "label", 60) : st.key;
                st.secret = x.optBoolean("secret", false);
                st.required = x.optBoolean("required", false);
                String ty = str(x, "type", 12).toLowerCase();
                st.type = ty.length() == 0 ? "string" : ty;
                st.def = x.has("default") && !x.isNull("default") ? str(x, "default", 200) : "";
                st.desc = str(x, "description", 160);
                JSONArray op = x.optJSONArray("options");
                for (int k = 0; op != null && k < op.length() && k < 24; k++) st.options.add(op.optString(k, ""));
                m.config.add(st);
            }
        }
        m.version = str(o, "version", 30);
        m.description = str(o, "description", 300);
        m.icon = url(o, "icon");
        m.website = url(o, "website");
        m.terms = url(o, "terms");
        JSONArray c = o.optJSONArray("capabilities");
        for (int i = 0; c != null && i < c.length(); i++) {
            String s = c.optString(i, "");
            if (KNOWN.contains(s)) {
                m.caps.add(s);
            }
        }
        if (m.caps.isEmpty()) {
            throw new Exception("The add-on declares no capabilities I know");
        }
        JSONArray q = o.optJSONArray("qualities");
        for (int i = 0; q != null && i < q.length() && m.qualities.size() < 12; i++) {
            JSONObject x = q.optJSONObject(i);
            if (x == null || !ID.matcher(str(x, "id", 40)).matches()) {
                continue;
            }
            Quality k = new Quality();
            k.id = str(x, "id", 32);
            k.label = str(x, "label", 40).length() > 0 ? str(x, "label", 40) : k.id;
            k.format = str(x, "format", 12).toLowerCase();
            k.bitrate = Math.max(0, x.optInt("bitrate", 0));
            k.sampleRate = Math.max(0, x.optInt("sampleRate", 0));
            k.bitDepth = Math.max(0, x.optInt("bitDepth", 0));
            m.qualities.add(k);
        }
        if (m.qualities.isEmpty() && m.caps.contains("stream")) {
            Quality k = new Quality();
            k.id = "default";
            k.label = "Default";
            m.qualities.add(k);
        }
        JSONArray f = o.optJSONArray("formats");
        for (int i = 0; f != null && i < f.length() && m.formats.size() < 12; i++) {
            String s = f.optString(i, "").trim().toLowerCase();
            if (s.length() > 0 && s.length() <= 12 && !m.formats.contains(s)) {
                m.formats.add(s);
            }
        }
        for (Quality k : m.qualities) {
            if (k.format.length() > 0 && !m.formats.contains(k.format)) {
                m.formats.add(k.format);
            }
        }
        JSONObject a = o.optJSONObject("auth");
        if (a != null) {
            String t = str(a, "type", 20).length() > 0 ? str(a, "type", 20) : "none";
            if (!java.util.Arrays.asList("none", "api_key", "basic", "bearer").contains(t)) {
                throw new Exception("Unsupported sign-in type: " + t);
            }
            m.auth.type = t;
            String h = str(a, "header", 40);
            if (h.length() > 0) {
                if (!HEADER.matcher(h).matches()) {
                    throw new Exception("The add-on names an invalid header");
                }
                m.auth.header = h;
            }
            m.auth.label = str(a, "label", 60);
            m.auth.stream = a.optBoolean("stream", false);
        }
        return m;
    }

    static List<Track> tracks(JSONObject doc) {
        List<Track> l = new ArrayList<>();
        JSONArray a = doc.optJSONArray("tracks");
        for (int i = 0; a != null && i < a.length() && l.size() < 50; i++) {
            Track t = track(a.optJSONObject(i));
            if (t != null) {
                l.add(t);
            }
        }
        return l;
    }

    static List<Playlist> playlists(JSONObject doc) {
        List<Playlist> l = new ArrayList<>();
        JSONArray a = doc.optJSONArray("playlists");
        for (int i = 0; a != null && i < a.length() && l.size() < 100; i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) {
                continue;
            }
            Playlist p = new Playlist();
            p.id = str(x, "id", 200);
            p.title = str(x, "title", 200);
            p.count = Math.max(0, x.optInt("count", 0));
            if (p.id.length() > 0 && p.title.length() > 0) {
                l.add(p);
            }
        }
        return l;
    }

    static Track track(JSONObject x) {
        if (x == null) {
            return null;
        }
        Track t = new Track();
        t.id = str(x, "id", 200);
        t.title = str(x, "title", 200);
        if (t.id.length() == 0 || t.title.length() == 0) {
            return null;
        }
        JSONArray ar = x.optJSONArray("artists");
        StringBuilder b = new StringBuilder();
        for (int i = 0; ar != null && i < ar.length() && i < 6; i++) {
            String n = ar.optString(i, "").trim();
            if (n.length() > 0) {
                b.append(b.length() > 0 ? ", " : "").append(n.length() > 80 ? n.substring(0, 80) : n);
            }
        }
        t.artists = b.length() > 0 ? b.toString() : str(x, "artist", 120);
        t.album = str(x, "album", 160);
        t.duration = Math.max(0, x.optInt("duration", 0));
        t.artwork = url(x, "artwork");
        JSONObject ex = x.optJSONObject("extra");
        if (ex != null && ex.toString().length() <= 8192) {
            t.extra = ex.toString();
        }
        return t;
    }

    static Stream stream(JSONObject o) throws Exception {
        Stream s = new Stream();
        s.url = str(o, "url", 2000);
        if (!s.url.startsWith("https://") && !s.url.startsWith("http://")) {
            throw new Exception("The add-on gave no playable address");
        }
        s.format = str(o, "format", 12).toLowerCase();
        s.bitrate = Math.max(0, o.optInt("bitrate", 0));
        s.sampleRate = Math.max(0, o.optInt("sampleRate", 0));
        s.bitDepth = Math.max(0, o.optInt("bitDepth", 0));
        JSONObject h = o.optJSONObject("headers");
        if (h != null) {
            java.util.Iterator<String> it = h.keys();
            while (it.hasNext() && s.headers.size() < 8) {
                String k = it.next(), v = str(h, k, 500);
                if (HEADER.matcher(k).matches() && v.length() > 0 && v.indexOf('\n') < 0 && v.indexOf('\r') < 0) {
                    s.headers.put(k, v);
                }
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ addresses and credentials

    static boolean privateHost(String host) {
        String h = host == null ? "" : host.toLowerCase();
        if (h.equals("localhost") || h.equals("[::1]") || h.endsWith(".local") || h.endsWith(".lan")) {
            return true;
        }
        String[] p = h.split("\\.");
        if (p.length != 4) {
            return false;
        }
        try {
            int a = Integer.parseInt(p[0]), b = Integer.parseInt(p[1]);
            return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b >= 16 && b <= 31) || (a == 100 && b >= 64 && b <= 127);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** Throws unless the address is https, or http on a private network. No credentials inside the address. */
    static URI check(String s) throws Exception {
        URI u;
        try {
            u = new URI(s);
        } catch (Exception e) {
            throw new Exception("That is not a valid address");
        }
        String sch = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
        if (u.getHost() == null || u.getUserInfo() != null || !(sch.equals("https") || sch.equals("http"))) {
            throw new Exception("Use an address like https://example.com/addon");
        }
        if (sch.equals("http") && !privateHost(u.getHost())) {
            throw new Exception("Plain http is only allowed on your own network. Use https");
        }
        return u;
    }

    /** What the user pasted, reduced to the add-on's base address (no manifest.json, no trailing slash). */
    static String base(String input) throws Exception {
        String s = input == null ? "" : input.trim();
        if (!s.contains("://")) {
            s = "https://" + s;
        }
        int q = s.indexOf('?');
        if (q >= 0) {
            s = s.substring(0, q);
        }
        s = s.replaceAll("/+$", "");
        if (s.endsWith("/manifest.json")) {
            s = s.substring(0, s.length() - "/manifest.json".length());
        }
        check(s);
        return s;
    }

    static Map<String, String> authHeaders(Auth a, String cred) {
        Map<String, String> h = new LinkedHashMap<>();
        if (a == null || cred == null || cred.length() == 0 || a.type.equals("none")) {
            return h;
        }
        if (a.type.equals("api_key")) {
            h.put(a.header, cred);
        } else if (a.type.equals("bearer")) {
            h.put("Authorization", "Bearer " + cred);
        } else {
            h.put("Authorization", "Basic " + Base64.getEncoder().encodeToString(cred.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        return h;
    }
}
