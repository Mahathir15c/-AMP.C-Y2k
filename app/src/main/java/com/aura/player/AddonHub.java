package com.aura.player;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/**
 * 13.6: the add-on host. Unified search across every enabled add-on, playback routing and tests. It never talks to a
 * music service itself: every call goes through the adapter of the add-on's protocol, after the compatibility,
 * sign-in, health and permission checks.
 */
final class AddonHub {
    static final class Hit {
        AddonStore.Addon a;
        AddonJson.Track t;
    }

    static final class Outcome {
        List<Hit> hits = new ArrayList<>();
        List<String> problems = new ArrayList<>();
    }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);

    private AddonHub() {
    }

    private static AddonAdapter adapter(AddonStore.Addon a) throws AddonError {
        String why = AdapterRegistry.compat(a.m);
        AddonAdapter ad = AdapterRegistry.byId(a.m.protocol);
        if (why != null || ad == null) {
            throw new AddonError(AddonError.Kind.INCOMPATIBLE, why == null ? "No adapter" : why);
        }
        return ad;
    }

    /** Why this add-on cannot be used right now, or null when it can. */
    static String blocked(AddonStore.Addon a) {
        String why = AdapterRegistry.compat(a.m);
        if (why != null) {
            return why;
        }
        if (!a.signedIn()) {
            return "sign-in needed";
        }
        if (a.m.protocol.equals("ampc-js")) {
            for (AddonJson.Setting st : a.m.config) {
                String v = st.required ? JsStore.config(a, st) : "x";
                if (st.required && (v == null || v.length() == 0) && st.def.length() == 0) return "open the add-on and fill in \"" + st.label + "\"";
            }
        }
        if (!AddonHealth.usable(a.base)) {
            return "paused for a few minutes after repeated errors";
        }
        return null;
    }

    /** Searches all enabled add-ons at the same time and interleaves the answers, so no single add-on fills the list. */
    static Outcome search(final String q) {
        return search(q, null);
    }

    /** 14.0: {@code only} limits the search to one extension (the source selector next to the search bar); null searches all. */
    static Outcome search(final String q, AddonStore.Addon only) {
        Outcome out = new Outcome();
        List<AddonStore.Addon> used = new ArrayList<>();
        List<Future<List<AddonJson.Track>>> fs = new ArrayList<>();
        List<AddonStore.Addon> pool = new ArrayList<>();   // 15.0: YouTube only, no installed add-ons
        pool.add(YtQuickAdapter.builtin());   // 14.6: built in, always present, never persisted or removable
        for (final AddonStore.Addon a : pool) {
            if (!a.enabled || !a.m.caps.contains("search") || (only != null && !only.base.equals(a.base))) {
                continue;
            }
            String why = blocked(a);
            if (why != null) {
                out.problems.add(a.m.name + ": " + why);
                continue;
            }
            used.add(a);
            fs.add(POOL.submit(new Callable<List<AddonJson.Track>>() {
                @Override
                public List<AddonJson.Track> call() throws Exception {
                    return adapter(a).search(a, q, 20);
                }
            }));
        }
        List<List<Hit>> lists = new ArrayList<>();
        for (int i = 0; i < used.size(); i++) {
            AddonStore.Addon a = used.get(i);
            List<Hit> l = new ArrayList<>();
            try {
                for (AddonJson.Track t : fs.get(i).get(15, TimeUnit.SECONDS)) {
                    Hit h = new Hit();
                    h.a = a;
                    h.t = t;
                    l.add(h);
                }
                AddonHealth.ok(a.base);
            } catch (java.util.concurrent.TimeoutException e) {
                fs.get(i).cancel(true);
                AddonHealth.fail(a.base, AddonError.Kind.NETWORK);
                out.problems.add(a.m.name + ": too slow");
            } catch (java.util.concurrent.ExecutionException e) {
                Throwable c = e.getCause();
                AddonError.Kind k = c instanceof AddonError ? ((AddonError) c).kind : AddonError.Kind.NETWORK;
                AddonHealth.fail(a.base, k);
                out.problems.add(a.m.name + ": " + (c == null || c.getMessage() == null ? "error" : c.getMessage()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            lists.add(l);
        }
        Set<String> seen = new HashSet<>();
        for (int round = 0; ; round++) {
            boolean any = false;
            for (List<Hit> l : lists) {
                if (round < l.size()) {
                    any = true;
                    Hit h = l.get(round);
                    String key = (h.t.title + "|" + h.t.artists + "|" + h.t.duration / 5).toLowerCase();
                    if (seen.add(key)) {
                        out.hits.add(h);
                    }
                }
            }
            if (!any) {
                break;
            }
        }
        return out;
    }

    /** Asks the add-on's adapter for the playable address and checks it against the add-on's permissions. */
    static AddonJson.Stream resolve(AddonStore.Addon a, AddonJson.Track t) throws Exception {
        String last = null;
        // A SpotiFLAC metadata extension can find a track while a separate download_provider supplies the audio.
        // Route by the original provider track ID; each provider still runs in its own permission-checked sandbox.
        List<AddonStore.Addon> candidates = new ArrayList<>();
        if (a.m.format.equals("spotiflac")) {
            for (AddonStore.Addon x : AddonStore.all()) {
                if (x.enabled && x.m.format.equals("spotiflac") && x.m.caps.contains("stream") && x.m.file)
                    candidates.add(x);
            }
        }
        if (!candidates.contains(a)) candidates.add(0, a);
        for (AddonStore.Addon target : candidates) {
            try {
                String why = blocked(target);
                if (why != null) { last = target.m.name + ": " + why; continue; }
                AddonJson.Stream stream = target.m.format.equals("spotiflac") ? JsAdapter.resolveFrom(target, a, t, target.quality()) : adapter(target).resolve(target, t, target.quality());
                if (YtQuickAdapter.ownsFile(stream.url)) {
                    // og58: song fetched into YtQuickAdapter's own cache folder
                } else if (stream.url != null && stream.url.startsWith("file://")) {
                    if (!JsStore.isManagedDownload(target, stream.url))
                        throw new AddonError(AddonError.Kind.PERMISSION, "Blocked: extension returned a file outside its private download area");
                } else if (YtProxy.owns(stream.url)) {
                    // 14.9: loopback address issued by YtProxy; the CDN host was checked when it was registered
                } else {
                    AddonPerm.checkStream(target, stream.url);
                }
                AddonHealth.ok(target.base);
                return stream;
            } catch (Exception e) {
                last = e.getMessage() == null ? target.m.name + " failed" : e.getMessage();
                if (e instanceof AddonError) AddonHealth.fail(target.base, ((AddonError)e).kind);
                if (!a.m.format.equals("spotiflac")) throw e;
            }
        }
        throw new AddonError(AddonError.Kind.NOT_FOUND, last == null ? a.m.name + " has no compatible download provider installed" : last);
    }

    /** 14.0: lyrics from the add-on that supplied the song; null when it has none. Never invented. */
    static AddonJson.Lyrics lyrics(AddonStore.Addon a, AddonJson.Track t) throws Exception {
        if (!a.m.caps.contains("lyrics") || blocked(a) != null) {
            return null;
        }
        try {
            AddonJson.Lyrics l = adapter(a).lyrics(a, t);
            AddonHealth.ok(a.base);
            return l;
        } catch (AddonError e) {
            AddonHealth.fail(a.base, e.kind);
            throw e;
        }
    }

    static List<AddonJson.Playlist> playlists(AddonStore.Addon a) throws Exception {
        return adapter(a).playlists(a);
    }

    static List<AddonJson.Track> playlistTracks(AddonStore.Addon a, String id) throws Exception {
        return adapter(a).playlistTracks(a, id);
    }

    /** What the Test button shows. */
    static List<String> test(AddonStore.Addon a) {
        List<String> r = new ArrayList<>();
        String why = AdapterRegistry.compat(a.m);
        r.add("Protocol " + a.m.protocol + (why == null ? " · compatible" : ""));
        if (why != null) {
            r.add(why);
            return r;
        }
        AddonAdapter ad = AdapterRegistry.byId(a.m.protocol);
        AddonJson.Track first = null;
        long t0;
        if (a.m.caps.contains("search")) {
            try {
                t0 = System.currentTimeMillis();
                List<AddonJson.Track> l = ad.search(a, "a", 3);
                r.add("Search OK · " + l.size() + " results · " + (System.currentTimeMillis() - t0) + " ms");
                first = l.isEmpty() ? null : l.get(0);
            } catch (Exception e) {
                r.add("Search: " + e.getMessage());
            }
        }
        if (a.m.caps.contains("stream") && first != null) {
            try {
                t0 = System.currentTimeMillis();
                AddonJson.Stream s = a.m.format.equals("spotiflac") ? resolve(a, first) : ad.resolve(a, first, a.quality());
                if (s.url != null && s.url.startsWith("file://")) {
                    boolean managed = false;
                    for (AddonStore.Addon owner : AddonStore.all()) managed |= JsStore.isManagedDownload(owner, s.url);
                    if (!managed)
                        throw new AddonError(AddonError.Kind.PERMISSION, "download is outside an installed extension's private storage");
                    java.io.File f = new java.io.File(android.net.Uri.parse(s.url).getPath());
                    String detected;
                    try { detected = AudioFileProbe.detect(f); }
                    catch (java.io.IOException invalid) { throw new AddonError(AddonError.Kind.PROTOCOL, "download rejected: " + invalid.getMessage()); }
                    r.add("Download OK · verified " + detected + " · " + (f.length() / 1024) + " KB · " + (System.currentTimeMillis() - t0) + " ms");
                } else {
                    AddonPerm.checkStream(a, s.url);
                    r.add("Stream address OK · " + (s.format.length() > 0 ? s.format.toUpperCase() : "format not stated") + " · " + (System.currentTimeMillis() - t0) + " ms");
                }
            } catch (Exception e) {
                r.add("Playback test: " + e.getMessage());
            }
        }
        if (a.m.caps.contains("playlists")) {
            try {
                r.add("Playlists OK · " + ad.playlists(a).size());
            } catch (Exception e) {
                r.add("Playlists: " + e.getMessage());
            }
        }
        return r;
    }

    // ------------------------------------------------------------------ adding

    static final class Preview {
        String base, manifestJson;
        AddonJson.Manifest m;
        List<String> report = new ArrayList<>();
    }

    /**
     * 14.0: saves a reviewed add-on. A JavaScript extension is fetched once more and must still match the SHA-256 the user
     * reviewed, then its script is stored for offline use; an update restarts its runtime.
     */
    static AddonStore.Addon save(Preview p) throws Exception {
        if (p.m.protocol.equals("ampc-js")) {
            JsPackage.Pkg pk = JsPackage.inspect(p.base);
            if (pk == null || !pk.m.sha256.equals(p.m.sha256)) {
                throw new AddonError(AddonError.Kind.PROTOCOL, "The extension changed since you reviewed it. Add it again to review the new version");
            }
            JsStore.unload(p.base);
            JsStore.saveScript(p.base, pk.script);
        }
        AddonStore.Addon a = AddonStore.find(p.base);
        if (a == null) {
            a = new AddonStore.Addon();
            a.base = p.base;
        }
        a.manifestJson = p.manifestJson;
        a.m = p.m;
        AddonStore.update(a);
        return a;
    }

    /** Detects the protocol of an address, checks compatibility and builds the screen shown before saving. */
    static Preview inspect(String input) throws Exception {
        String base = JsPackage.accepts(input) ? JsPackage.base(input) : AddonJson.base(input);
        Preview p = new Preview();
        p.base = base;
        long t0 = System.currentTimeMillis();
        AdapterRegistry.Found f = AdapterRegistry.detect(base);
        p.m = f.m;
        JSONObject j = f.json;
        try {
            j.put("protocol", f.adapter.id());
        } catch (Exception ignored) {
        }
        p.manifestJson = j.toString();
        p.report.add("Recognised as " + f.adapter.label() + " · " + (System.currentTimeMillis() - t0) + " ms");
        if (p.m.format.equals("spotiflac")) p.report.add(p.m.file && p.m.caps.contains("stream")
                ? "SpotiFLAC .sflx download provider detected · private file bridge available; actual service compatibility is checked when tested."
                : "SpotiFLAC metadata provider detected · playback requires a compatible download_provider with file permission.");
        String why = AdapterRegistry.compat(p.m);
        if (why != null) {
            p.report.add(why);
        }
        if (f.adapter instanceof JsAdapter) {
            // the script is not saved yet, so there is nothing to call; the package checks already ran in the sandbox
            p.report.add("Checksum verified (SHA-256 " + p.m.sha256.substring(0, 12) + "...) · script loads in the sandbox · exports match its capabilities");
        } else if (p.m.auth.type.equals("none") && why == null) {
            AddonStore.Addon tmp = new AddonStore.Addon();
            tmp.base = base;
            tmp.m = p.m;
            for (String line : test(tmp)) {
                if (!line.startsWith("Protocol")) {
                    p.report.add(line);
                }
            }
        } else if (why == null) {
            p.report.add("Sign in after saving, then use Test");
        }
        return p;
    }
}
