package com.aura.player;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 14.0: fetching and validating a JavaScript extension before it can be shown to the user, saved or updated.
 * Two formats: the AMP.C package (manifest.json + a script whose SHA-256 the manifest pins) and a single MusicFree-format
 * plugin file. Validation: size limits, SHA-256, only modules AMP.C provides, the script really loads in an empty sandbox,
 * and it exports what its declared capabilities need.
 */
final class JsPackage {
    static final int RUNTIME = 1, MAX_SCRIPT = 1 << 20, MAX_MANIFEST = 64 << 10;
    static final List<String> MODULES = Arrays.asList("axios", "qs");
    private static final java.util.Map<String, String> EXPECTED_PACKAGE_SHA = new java.util.concurrent.ConcurrentHashMap<>();
    static void expectPackageSha(String url, String sha) { if (url != null && sha != null && sha.matches("[0-9a-fA-F]{64}")) EXPECTED_PACKAGE_SHA.put(url, sha.toLowerCase(java.util.Locale.US)); }
    private static final Pattern PATH = Pattern.compile("[A-Za-z0-9._-]{1,60}(/[A-Za-z0-9._-]{1,60}){0,3}"), REQ = Pattern.compile("\\brequire\\s*\\(\\s*[\"']([^\"']+)[\"']\\s*\\)");

    /** Reads a file by address: https, http on a private network, or asset:// for extensions bundled in the app. */
    interface Source {
        byte[] read(String url, int max) throws Exception;
    }

    static Source source = new Source() {
        @Override
        public byte[] read(String url, int max) throws Exception {
            if (url.startsWith("asset://")) {
                String path = url.substring("asset://".length());
                if (!PATH.matcher(path).matches() || path.contains("..")) {
                    throw new AddonError(AddonError.Kind.PROTOCOL, "Invalid bundled extension path");
                }
                try (java.io.InputStream in = Main.I.getAssets().open("ampc/ext/" + path)) {
                    java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        b.write(buf, 0, n);
                        if (b.size() > max) {
                            throw new AddonError(AddonError.Kind.PROTOCOL, "The file is too large");
                        }
                    }
                    return b.toByteArray();
                } catch (java.io.FileNotFoundException e) {
                    throw new AddonError(AddonError.Kind.NOT_FOUND, "Not found: " + path);
                }
            }
            return AddonNet.bytes(url, new HashMap<String, String>(), max);
        }
    };

    static final class Pkg {
        String base, script, manifestJson;
        AddonJson.Manifest m;
    }

    private JsPackage() {
    }

    /** True for an address this package code handles: bundled, or a single plugin file. */
    static boolean accepts(String input) {
        String s = input == null ? "" : input.trim();
        int q = s.indexOf('?');
        s = q >= 0 ? s.substring(0, q) : s;
        return s.startsWith("asset://") || s.toLowerCase().endsWith(".js") || s.toLowerCase().endsWith(".sflx") || s.toLowerCase().endsWith(".spotiflac-ext");
    }

    static String base(String input) throws Exception {
        String s = input.trim();
        if (s.startsWith("asset://")) {
            return s.replaceAll("/+$", "").replaceAll("/manifest\\.json$", "");
        }
        int q = s.indexOf('?');
        s = q >= 0 ? s.substring(0, q) : s;
        AddonJson.check(s);
        return s;
    }

    private static String text(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    /** Null when the address is not a JavaScript extension. Throws AddonError when it is one but cannot be used. */
    static Pkg inspect(String base) throws Exception {
        Pkg p = new Pkg();
        p.base = base;
        JSONObject j;
        if (base.toLowerCase().endsWith(".sflx") || base.toLowerCase().endsWith(".spotiflac-ext")) {
            byte[] archive = source.read(base, 8 << 20);
            String expected = EXPECTED_PACKAGE_SHA.get(base);
            if (expected != null && !JsStore.digest("SHA-256", archive).equals(expected))
                throw new AddonError(AddonError.Kind.PROTOCOL, "Package SHA-256 mismatch; the downloaded extension was rejected");
            JSONObject sfManifest = null;
            byte[] entryScript = null;
            java.util.HashSet<String> names = new java.util.HashSet<>();
            int total = 0;
            try (java.util.zip.ZipInputStream zin = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(archive))) {
                java.util.zip.ZipEntry ze;
                byte[] buf = new byte[8192];
                while ((ze = zin.getNextEntry()) != null) {
                    String n = ze.getName();
                    if (n.startsWith("/") || n.indexOf('\\') >= 0 || n.contains("../") || n.equals("..") || n.contains("/../") || !names.add(n))
                        throw new AddonError(AddonError.Kind.PROTOCOL, "Unsafe or duplicate path in .sflx package");
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(); int k;
                    while ((k = zin.read(buf)) > 0) { total += k; if (total > (2 << 20)) throw new AddonError(AddonError.Kind.PROTOCOL, "Expanded .sflx package is too large"); if (n.equals("manifest.json") || n.equals("index.js")) out.write(buf,0,k); }
                    if (n.equals("manifest.json")) { if (out.size() > MAX_MANIFEST) throw new AddonError(AddonError.Kind.PROTOCOL,"Extension manifest is too large"); sfManifest = new JSONObject(text(out.toByteArray())); }
                    else if (n.equals("index.js")) { if (out.size() > MAX_SCRIPT) throw new AddonError(AddonError.Kind.PROTOCOL,"Extension script is too large"); entryScript = out.toByteArray(); }
                }
            }
            if (sfManifest == null || entryScript == null) throw new AddonError(AddonError.Kind.PROTOCOL, ".sflx must contain manifest.json and index.js at its root");
            p.script = text(entryScript);
            j = spotiflacManifest(sfManifest, p.script);
            p.m = manifest(j);
        } else if (base.toLowerCase().endsWith(".js")) {
            p.script = text(source.read(base, MAX_SCRIPT));
            checkModules(p.script);   // before running it: a missing module would only show up as a confusing load error
            j = musicFreeManifest(p);
        } else {
            try {
                j = new JSONObject(text(source.read(base + "/manifest.json", MAX_MANIFEST)));
            } catch (AddonError e) {
                if (e.kind == AddonError.Kind.NOT_FOUND) {
                    return null;
                }
                throw e;
            } catch (org.json.JSONException e) {
                return null;
            }
            String proto = j.optString("protocol", "").toLowerCase();
            if (!proto.equals("ampc-js") && !proto.startsWith("ampc-js/")) {
                return null;
            }
            if (j.optInt("runtime", 0) != RUNTIME) {
                throw new AddonError(AddonError.Kind.INCOMPATIBLE, "Needs extension runtime " + j.optInt("runtime", 0) + "; this AMP.C provides runtime " + RUNTIME);
            }
            String main = j.optString("main", "main.js");
            if (!PATH.matcher(main).matches() || main.contains("..")) {
                throw new AddonError(AddonError.Kind.PROTOCOL, "The manifest names an invalid script path");
            }
            p.m = manifest(j);
            if (!p.m.sha256.matches("[0-9a-f]{64}")) {
                throw new AddonError(AddonError.Kind.PROTOCOL, "The manifest has no \"sha256\" for the script, so it cannot be verified");
            }
            byte[] b = source.read(base + "/" + main, MAX_SCRIPT);
            if (!JsStore.digest("SHA-256", b).equals(p.m.sha256)) {
                throw new AddonError(AddonError.Kind.PROTOCOL, "Integrity check failed: the script does not match the SHA-256 in the manifest");
            }
            p.script = text(b);
        }
        if (p.m == null) p.m = manifest(j);
        checkModules(p.script);
        loadCheck(p);
        p.manifestJson = j.toString();
        return p;
    }

    /** Why AMP.C cannot run this package (it needs Mornye's server-side signed sessions), or "" when it can. */
    static String unsupportedFeature(JSONObject sf) {
        JSONArray rf = sf.optJSONArray("requiredRuntimeFeatures");
        for (int i = 0; rf != null && i < rf.length(); i++) {
            String f = rf.optString(i, "").replaceAll("@.*$", "");
            if (f.equals("signedSession") || f.equals("sessionGrant") || f.equals("deferredPreview") || f.equals("patternedFileTransform"))
                return "Needs Mornye's signed-session service (" + f + "), which AMP.C does not have";
        }
        return "";
    }

    /** Reads only the manifest of a .sflx package and returns {@link #unsupportedFeature}; null when the package cannot be read. */
    static String probe(String url, String sha256) {
        try {
            byte[] archive = source.read(url, 8 << 20);
            if (sha256 != null && sha256.length() == 64 && !JsStore.digest("SHA-256", archive).equals(sha256)) return null;
            try (java.util.zip.ZipInputStream zin = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(archive))) {
                java.util.zip.ZipEntry ze;
                while ((ze = zin.getNextEntry()) != null) {
                    if (!ze.getName().equals("manifest.json")) continue;
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192]; int k;
                    while ((k = zin.read(buf)) > 0) { out.write(buf, 0, k); if (out.size() > MAX_MANIFEST) return null; }
                    return unsupportedFeature(new JSONObject(text(out.toByteArray())));
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static JSONObject spotiflacManifest(JSONObject sf, String script) throws Exception {
        String id = sf.optString("name", "").trim();
        String name = sf.optString("displayName", id).trim();
        String version = sf.optString("version", "");
        if (!id.matches("[a-z0-9][a-z0-9._-]{0,127}") || version.length() == 0)
            throw new AddonError(AddonError.Kind.PROTOCOL, "Invalid SpotiFLAC manifest: name and version are required");
        JSONArray types = sf.optJSONArray("type");
        boolean metadata = false, downloader = false, lyrics = false;
        for (int i=0; types != null && i<types.length(); i++) { String t=types.optString(i,""); metadata |= t.equals("metadata_provider"); downloader |= t.equals("download_provider"); lyrics |= t.equals("lyrics_provider"); }
        JSONArray caps = new JSONArray();
        if (metadata) caps.put("search");
        if (downloader) caps.put("stream");
        // lyrics_provider packages in the wild export fetchLyrics-style hooks AMP.C does not call; only declare what we can use

        if (caps.length() == 0) throw new AddonError(AddonError.Kind.INCOMPATIBLE, "This package declares no supported provider type");
        JSONObject permissions = sf.optJSONObject("permissions");
        JSONArray hosts = new JSONArray(); JSONArray net = permissions == null ? null : permissions.optJSONArray("network");
        for (int i=0; net != null && i<net.length() && i<40; i++) hosts.put(net.optString(i,""));
        boolean allowHttp = permissions != null && permissions.optBoolean("allowHttp", false);
        JSONObject pm = new JSONObject().put("hosts",hosts).put("allowPrivate",allowHttp)
                .put("storage",permissions != null && permissions.optBoolean("storage",false))
                .put("file",permissions != null && permissions.optBoolean("file",false));
        JSONArray qualities = new JSONArray(), q = sf.optJSONArray("qualityOptions");
        for (int i=0; q != null && i<q.length() && i<12; i++) {
            JSONObject x=q.optJSONObject(i); if(x==null) continue;
            qualities.put(new JSONObject().put("id",x.optString("id","default"))
                    .put("label",x.optString("label",x.optString("id","Default")))
                    .put("format",x.optString("format","flac"))
                    .put("bitDepth",x.optInt("bitDepth",0)).put("sampleRate",x.optInt("sampleRate",0))
                    .put("bitrate",x.optInt("bitrate",0)));
        }
        if (downloader && !(permissions != null && permissions.optBoolean("file",false)))
            throw new AddonError(AddonError.Kind.PERMISSION, "Download provider requires permissions.file=true");
        JSONArray cfg = new JSONArray(), st = sf.optJSONArray("settings");
        for (int i=0; st != null && i<st.length() && i<12; i++) {
            JSONObject x = st.optJSONObject(i);
            if (x == null || "button".equals(x.optString("type",""))) continue;
            JSONObject c = new JSONObject().put("key",x.optString("key","")).put("label",x.optString("label",x.optString("key","")))
                    .put("type",x.optString("type","string")).put("secret",x.optBoolean("secret",false) || "password".equals(x.optString("type","")))
                    .put("required",x.optBoolean("required",false)).put("description",x.optString("description",""));
            if (x.has("default") && !x.isNull("default")) c.put("default",String.valueOf(x.get("default")));
            if (x.optJSONArray("options") != null) c.put("options",x.getJSONArray("options"));
            cfg.put(c);
        }
        String unsupported = unsupportedFeature(sf);
        return new JSONObject().put("api",1).put("protocol","ampc-js").put("format","spotiflac").put("unsupported",unsupported).put("config",cfg).put("runtime",RUNTIME)
                .put("id","sflx."+id).put("name",name).put("version",version).put("description",sf.optString("description","SpotiFLAC extension"))
                .put("author","SpotiFLAC extension author").put("capabilities",caps).put("permissions",pm).put("qualities",qualities)
                .put("sha256",JsStore.digest("SHA-256",script.getBytes(StandardCharsets.UTF_8))).put("main","index.js");
    }

    private static AddonJson.Manifest manifest(JSONObject j) throws Exception {
        try {
            AddonJson.Manifest m = AddonJson.manifest(j);
            if (m.hosts.contains("*") && !m.format.equals("musicfree") && !m.format.equals("spotiflac")) {
                throw new AddonError(AddonError.Kind.PROTOCOL, "An AMP.C extension must list the hosts it needs; \"*\" is only accepted for MusicFree-format plugins");
            }
            return m;
        } catch (AddonError e) {
            throw e;
        } catch (Exception e) {
            throw new AddonError(AddonError.Kind.PROTOCOL, e.getMessage());
        }
    }

    private static void checkModules(String script) throws AddonError {
        List<String> bad = unsupportedModules(script);
        if (!bad.isEmpty()) {
            throw new AddonError(AddonError.Kind.INCOMPATIBLE, "Uses modules AMP.C does not provide: " + bad + " (available: " + MODULES + ")");
        }
    }

    static List<String> unsupportedModules(String script) {
        List<String> bad = new ArrayList<>();
        Matcher m = REQ.matcher(script);
        while (m.find()) {
            if (!MODULES.contains(m.group(1)) && !bad.contains(m.group(1))) {
                bad.add(m.group(1));
            }
        }
        return bad;
    }

    private static JsRuntime sandbox(Pkg p, String format, String name) throws Exception {
        JsHost host = new JsHost("inspect", new ArrayList<String>(), false, false, new NoStore());
        JsRuntime r = new JsRuntime(JsStore.prelude(), p.script, format, name, host);
        r.inspectOnly = true;
        return r;
    }

    /** Runs the script's top level in an empty sandbox (no network, no storage) and checks its exports against its capabilities. */
    private static void loadCheck(Pkg p) throws Exception {
        JsRuntime rt = sandbox(p, p.m.format, p.m.name);
        try {
            JSONObject ex = rt.describe();
            String[][] need = p.m.format.equals("musicfree")
                    ? new String[][]{{"search", "search"}, {"stream", "getMediaSource"}, {"lyrics", "getLyric"}}
                    : p.m.format.equals("spotiflac") ? new String[][]{}
                    : new String[][]{{"search", "search"}, {"stream", "getStream"}, {"lyrics", "getLyrics"}, {"playlists", "getPlaylists"}, {"metadata", "getTrack"}};
            for (String[] n : need) {
                if (p.m.caps.contains(n[0]) && !"function".equals(ex.optString(n[1], ""))) {
                    throw new AddonError(AddonError.Kind.PROTOCOL, "The extension declares \"" + n[0] + "\" but does not export " + n[1] + "()");
                }
            }
        } finally {
            rt.close();
        }
    }

    /** MusicFree format: a single file, module.exports = {platform, version, search, getMediaSource, getLyric, ...}. */
    private static JSONObject musicFreeManifest(Pkg p) throws Exception {
        JsRuntime rt = sandbox(p, "musicfree", "plugin");
        JSONObject ex;
        try {
            ex = rt.describe();
        } finally {
            rt.close();
        }
        String platform = ex.optString("platform", "").trim();
        if (platform.length() == 0 || !(platform.length() < 100)) {
            throw new AddonError(AddonError.Kind.PROTOCOL, "Not a MusicFree plugin: it exports no \"platform\"");
        }
        JSONArray caps = new JSONArray();
        if ("function".equals(ex.optString("search"))) {
            caps.put("search");
            caps.put("artwork");
        }
        if ("function".equals(ex.optString("getMediaSource"))) {
            caps.put("stream");
        }
        if ("function".equals(ex.optString("getLyric"))) {
            caps.put("lyrics");
        }
        if (caps.length() == 0) {
            throw new AddonError(AddonError.Kind.INCOMPATIBLE, "The plugin has neither search() nor getMediaSource(), nothing AMP.C can use");
        }
        String slug = platform.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        JSONObject perm = new JSONObject().put("hosts", new JSONArray().put("*")).put("storage", false);
        return new JSONObject().put("api", 1).put("protocol", "ampc-js").put("format", "musicfree").put("runtime", RUNTIME)
                .put("id", "musicfree." + (slug.length() == 0 ? "plugin" : slug)).put("name", platform)
                .put("version", ex.optString("version", "")).put("author", ex.optString("author", ""))
                .put("description", ex.optString("description", "MusicFree-format plugin")).put("capabilities", caps)
                .put("permissions", perm).put("sha256", JsStore.digest("SHA-256", p.script.getBytes(StandardCharsets.UTF_8)));
    }

    /** True when {@code b} is a later version than {@code a} (numeric dotted parts; anything else compares as text). */
    static boolean newer(String a, String b) {
        String[] x = a.split("[.-]"), y = b.split("[.-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            String s = i < x.length ? x[i] : "0", t = i < y.length ? y[i] : "0";
            int c;
            if (s.matches("\\d{1,9}") && t.matches("\\d{1,9}")) {
                c = Integer.compare(Integer.parseInt(s), Integer.parseInt(t));
            } else {
                c = s.compareTo(t);
            }
            if (c != 0) {
                return c < 0;
            }
        }
        return false;
    }

    static final class NoStore implements JsHost.Store {
        @Override
        public String get(String key) {
            return null;
        }

        @Override
        public void set(String key, String value) {
        }

        @Override
        public void remove(String key) {
        }

        @Override
        public int count() {
            return 0;
        }

        @Override
        public String config(String key) {
            return null;
        }

        @Override
        public List<String> secrets() {
            return new ArrayList<>();
        }
    }
}
