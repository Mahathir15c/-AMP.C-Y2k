package com.aura.player;

import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 13.6: add-on repositories: a repository is a JSON list of add-on addresses ({@code "format": "ampc-registry"}, see
 * addon-sdk/REGISTRY.md). It only lists addresses; every add-on is still inspected and confirmed by the user before it
 * is saved. A list written for some other app's extensions is recognised and reported as not compatible.
 */
final class AddonRepo {
    static final class Entry {
        String id = "", name = "", description = "", url = "", protocol = "ampc-http", version = "", author = "", sha256 = "", category = "";
        /** 14.5: shown in the repository list. icon = https address or ""; repos = names of the repositories that list it; tags; unsupported = "" (works), a reason, or null (not checked yet). */
        String icon = "", updated = "";
        List<String> tags = new ArrayList<>(), repos = new ArrayList<>();
        String unsupported;
        int minApp;
    }

    static final class Repo {
        String url = "", name = "";
    }

    private AddonRepo() {
    }

    private static SharedPreferences sp() {
        return Main.I.getSharedPreferences("addons", 0);
    }

    static List<Repo> all() {
        List<Repo> l = new ArrayList<>();
        try {
            String saved = sp().getString("repos", null);
            if (saved == null) {
                List<Repo> defaults = new ArrayList<>();
                Repo mornye = new Repo(); mornye.url = "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/registry.json"; mornye.name = "Mornye Extensions"; defaults.add(mornye);
                Repo spotiflac = new Repo(); spotiflac.url = "https://raw.githubusercontent.com/zarzet/spotiflac-extension/main/registry.json"; spotiflac.name = "SpotiFLAC Community"; defaults.add(spotiflac);
                save(defaults);
                return defaults;
            }
            JSONArray a = new JSONArray(saved);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Repo r = new Repo();
                r.url = o.getString("url");
                r.name = o.optString("name", r.url);
                l.add(r);
            }
        } catch (Exception ignored) {
        }
        return l;
    }

    private static void save(List<Repo> l) {
        try {
            JSONArray a = new JSONArray();
            for (Repo r : l) {
                a.put(new JSONObject().put("url", r.url).put("name", r.name));
            }
            sp().edit().putString("repos", a.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    static void remove(String url) {
        List<Repo> l = all();
        for (int i = l.size() - 1; i >= 0; i--) {
            if (l.get(i).url.equals(url)) {
                l.remove(i);
            }
        }
        save(l);
    }

    /** Downloads and checks a repository, then remembers it. Returns its entries. */
    static List<Entry> add(String input) throws Exception {
        String url = input == null ? "" : input.trim();
        if (!url.contains("://")) {
            url = "https://" + url;
        }
        AddonJson.check(url);
        JSONObject doc = AddonNet.get(url, new HashMap<String, String>());
        List<Entry> e = parse(doc);
        List<Repo> l = all();
        for (Repo r : l) {
            if (r.url.equals(url)) {
                return e;
            }
        }
        Repo r = new Repo();
        r.url = url;
        r.name = doc.optString("name", "").trim().length() > 0 ? doc.optString("name").trim() : url;
        l.add(r);
        save(l);
        return e;
    }

    static List<Entry> fetch(String url) throws Exception {
        return parse(AddonNet.get(url, new HashMap<String, String>()));
    }

    /** All saved repositories merged into one list; an extension listed by several repositories (same id and SHA-256) appears once. */
    static List<Entry> fetchAll(List<String> errors) {
        java.util.LinkedHashMap<String, Entry> merged = new java.util.LinkedHashMap<>();
        for (Repo r : all()) {
            try {
                for (Entry e : fetch(r.url)) {
                    String key = e.id + "|" + e.sha256 + "|" + (e.sha256.length() == 0 ? e.url : "");
                    Entry have = merged.get(key);
                    if (have == null) { merged.put(key, e); have = e; }
                    String label = r.name.length() > 0 ? r.name : r.url;
                    if (!have.repos.contains(label)) have.repos.add(label);
                }
            } catch (Exception ex) {
                if (errors != null) errors.add(r.name + ": " + (ex.getMessage() == null ? "failed" : ex.getMessage()));
            }
        }
        List<Entry> out = new ArrayList<>(merged.values());
        for (Entry e : out) e.unsupported = cached(e);
        return out;
    }

    /** "owner/repo" for a raw.githubusercontent.com registry address, otherwise the host. */
    static String label(String url) {
        try {
            java.net.URI u = java.net.URI.create(url);
            String[] p = u.getPath().split("/");
            if (u.getHost().equals("raw.githubusercontent.com") && p.length > 2) return p[1] + "/" + p[2];
            return u.getHost();
        } catch (Exception e) {
            return url;
        }
    }

    /** The saved verdict for a package (keyed by its SHA-256), or null when not probed yet. */
    static String cached(Entry e) {
        if (e.sha256.length() != 64) return null;
        return sp().getString("probe." + e.sha256, null);
    }

    /** Reads the manifest of each not-yet-checked package once (in the background) and remembers whether AMP.C can run it. */
    static void probe(List<Entry> entries) {
        for (Entry e : entries) {
            if (e.unsupported != null || e.sha256.length() != 64) continue;
            String r = JsPackage.probe(e.url, e.sha256);
            if (r == null) continue;
            sp().edit().putString("probe." + e.sha256, r).apply();
            e.unsupported = r;
        }
    }

    static List<Entry> parse(JSONObject doc) throws Exception {
        if (doc.has("plugins") && !doc.has("format")) return parseMusicFreeList(doc);
        // SpotiFLAC/Mornye registry v1: {version, extensions:[{id,name,display_name,version,description,download_url,sha256,...}]}
        if (doc.has("extensions") && !doc.has("format")) return parseSpotiflacList(doc);
        if (!"ampc-registry".equals(doc.optString("format", "")))
            throw new AddonError(AddonError.Kind.INCOMPATIBLE, "Unknown repository format. Expected AMP.C registry, MusicFree list, or SpotiFLAC extensions list.");
        List<Entry> l = new ArrayList<>();
        JSONArray a = doc.optJSONArray("addons");
        for (int i = 0; a != null && i < a.length() && l.size() < 200; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) {
                continue;
            }
            Entry e = new Entry();
            e.id = o.optString("id", "");
            e.name = o.optString("name", e.id);
            e.description = o.optString("description", "");
            e.url = o.optString("url", "");
            String p = o.optString("protocol", "ampc-http").toLowerCase();
            e.protocol = p.indexOf('/') > 0 ? p.substring(0, p.indexOf('/')) : p;
            e.minApp = Math.max(0, o.optInt("minApp", 0));
            e.version = o.optString("version", "");
            e.author = o.optString("author", "");
            if (e.name.length() > 0 && (e.url.startsWith("https://") || e.url.startsWith("http://"))) {
                l.add(e);
            }
        }
        return l;
    }

    /** SpotiFLAC-compatible registry entries. Package hashes are carried through to the package installer. */
    private static List<Entry> parseSpotiflacList(JSONObject doc) throws Exception {
        List<Entry> l = new ArrayList<>();
        JSONArray a = doc.optJSONArray("extensions");
        if (a == null) throw new AddonError(AddonError.Kind.PROTOCOL, "The extensions field must be an array");
        for (int i = 0; i < a.length() && l.size() < 200; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Entry e = new Entry();
            e.id = o.optString("id", o.optString("name", ""));
            e.name = o.optString("display_name", o.optString("displayName", o.optString("name", e.id)));
            e.description = o.optString("description", "");
            e.url = o.optString("download_url", o.optString("downloadUrl", o.optString("url", "")));
            e.version = o.optString("version", "");
            e.sha256 = o.optString("sha256", "").toLowerCase(java.util.Locale.US);
            e.author = o.optString("author", "");
            e.category = o.optString("category", "");
            e.icon = o.optString("icon_url", o.optString("iconUrl", ""));
            if (!e.icon.startsWith("https://")) e.icon = "";
            e.updated = o.optString("updated_at", "");
            JSONArray tg = o.optJSONArray("tags");
            for (int k = 0; tg != null && k < tg.length() && k < 8; k++) e.tags.add(tg.optString(k, ""));
            e.protocol = "ampc-js";
            if (e.name.length() > 0 && (e.url.startsWith("https://") || e.url.startsWith("http://"))
                    && (e.url.toLowerCase(java.util.Locale.US).endsWith(".sflx") || e.url.toLowerCase(java.util.Locale.US).endsWith(".spotiflac-ext"))) {
                if (e.sha256.length() > 0 && !e.sha256.matches("[0-9a-f]{64}"))
                    throw new AddonError(AddonError.Kind.PROTOCOL, "Invalid SHA-256 for " + e.name);
                l.add(e);
            }
        }
        return l;
    }

    /** The public MusicFree plugin-subscription list: {"plugins":[{"name","url","version"}]}; each url is a single plugin file. */
    private static List<Entry> parseMusicFreeList(JSONObject doc) {
        List<Entry> l = new ArrayList<>();
        JSONArray a = doc.optJSONArray("plugins");
        for (int i = 0; a != null && i < a.length() && l.size() < 200; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) {
                continue;
            }
            Entry e = new Entry();
            e.name = o.optString("name", "");
            e.id = e.name;
            e.url = o.optString("url", "");
            e.version = o.optString("version", "");
            e.protocol = "ampc-js";
            e.description = "MusicFree-format plugin";
            if (e.name.length() > 0 && (e.url.startsWith("https://") || e.url.startsWith("http://"))) {
                l.add(e);
            }
        }
        return l;
    }

    /** Null when AMP.C can run the entry, otherwise why not. */
    static String compat(Entry e) {
        if (e.unsupported != null && e.unsupported.length() > 0) return e.unsupported;
        if (e.url.toLowerCase(java.util.Locale.US).endsWith(".sflx") || e.url.toLowerCase(java.util.Locale.US).endsWith(".spotiflac-ext")) {
            return null; // JsPackage performs package/runtime compatibility checks after inspecting the archive.
        }
        if (AdapterRegistry.byId(e.protocol) == null) {
            return "needs the \"" + e.protocol + "\" adapter";
        }
        if (e.minApp > AdapterRegistry.appCode()) {
            return "needs a newer AMP.C";
        }
        return null;
    }
}
