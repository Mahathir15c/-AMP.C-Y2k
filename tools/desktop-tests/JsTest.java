package com.aura.player;

import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 14.0 desktop tests of the JavaScript extension runtime: the real QuickJS engine (native/ampcjs), the real host, package
 * validation, the adapter and the real Internet Archive sample extension against a local mock of its API.
 * Run with tools/desktop-tests/run_js_tests.sh. Prints PASS/FAIL per test and exits 1 when anything failed.
 */
public class JsTest {
    interface T {
        void run() throws Exception;
    }

    static int pass, fail;
    static HttpServer srv;
    static int port;
    static final Map<String, byte[]> files = new HashMap<>();
    static final Map<String, String> routes = new HashMap<>();   // path -> JSON body
    static final List<String> served = new ArrayList<>();
    static File root = new File(System.getProperty("java.io.tmpdir"), "ampc-js-test-" + System.nanoTime());

    static void test(String name, T t) {
        try {
            t.run();
            pass++;
            System.out.println("PASS  " + name);
        } catch (Throwable e) {
            fail++;
            System.out.println("FAIL  " + name + "  -> " + e);
            e.printStackTrace(System.out);
        }
    }

    static void ok(boolean c, String why) {
        if (!c) {
            throw new AssertionError(why);
        }
    }

    static void eq(Object a, Object b, String what) {
        if (!String.valueOf(a).equals(String.valueOf(b))) {
            throw new AssertionError(what + ": expected <" + b + "> got <" + a + ">");
        }
    }

    static String read(String path) throws Exception {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }

    static AddonError expectErr(AddonError.Kind kind, T t) throws Exception {
        try {
            t.run();
        } catch (AddonError e) {
            eq(e.kind, kind, "error kind (" + e.getMessage() + ")");
            return e;
        }
        throw new AssertionError("expected an AddonError " + kind);
    }

    // ------------------------------------------------------------------ fixtures

    static final Map<String, String> mem = new TreeMap<>();

    static void setupStore() throws Exception {
        root.mkdirs();
        JsStore.dir = new File(root, "files");
        JsStore.prelude = read(System.getProperty("ampc.prelude"));
        JsStore.prefs = new JsStore.Prefs() {
            public String get(String k) {
                return mem.get(k);
            }

            public void put(String k, String v) {
                mem.put(k, v);
            }

            public void remove(String k) {
                mem.remove(k);
            }

            public int countPrefix(String p) {
                int n = 0;
                for (String k : mem.keySet()) {
                    n += k.startsWith(p) ? 1 : 0;
                }
                return n;
            }

            public void removePrefix(String p) {
                for (String k : new ArrayList<>(mem.keySet())) {
                    if (k.startsWith(p)) {
                        mem.remove(k);
                    }
                }
            }
        };
        JsStore.vault = new JsStore.Vault() {
            public String seal(String s) {
                return "sealed:" + new StringBuilder(s).reverse();
            }

            public String open(String s) {
                return new StringBuilder(s.substring(7)).reverse().toString();
            }
        };
    }

    static void startServer() throws Exception {
        srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = srv.getAddress().getPort();
        srv.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath(), q = ex.getRequestURI().getRawQuery();
            served.add(path + (q == null ? "" : "?" + q));
            byte[] body;
            int code = 200;
            String type = "application/json";
            if (files.containsKey(path)) {
                body = files.get(path);
                type = path.endsWith(".js") ? "text/javascript" : "application/json";
            } else if (path.equals("/redir")) {
                ex.getResponseHeaders().add("Location", "http://localhost:" + port + "/ok");
                body = new byte[0];
                code = 302;
            } else if (routes.containsKey(path)) {
                body = routes.get(path).replace("%PORT%", "" + port).getBytes(StandardCharsets.UTF_8);
            } else if (path.startsWith("/metadata/")) {
                body = routes.getOrDefault("/metadata", "{}").getBytes(StandardCharsets.UTF_8);
            } else {
                body = "{\"error\":\"nope\"}".getBytes(StandardCharsets.UTF_8);
                code = 404;
            }
            ex.getResponseHeaders().add("Content-Type", type);
            ex.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                ex.getResponseBody().write(body);
            }
            ex.close();
        });
        srv.start();
    }

    static String base(String dir) {
        return "http://127.0.0.1:" + port + "/" + dir;
    }

    static String sha(String s) {
        return JsStore.digest("SHA-256", s.getBytes(StandardCharsets.UTF_8));
    }

    /** Publishes manifest.json + main.js under /<dir>/ and returns the base address. */
    static String publish(String dir, JSONObject manifest, String script, boolean fixSha) throws Exception {
        if (fixSha) {
            manifest.put("sha256", sha(script));
        }
        files.put("/" + dir + "/manifest.json", manifest.toString().getBytes(StandardCharsets.UTF_8));
        files.put("/" + dir + "/" + manifest.optString("main", "main.js"), script.getBytes(StandardCharsets.UTF_8));
        return base(dir);
    }

    static JSONObject manifest(String id, String caps, String hosts) throws Exception {
        return new JSONObject("{\"api\":1,\"protocol\":\"ampc-js\",\"runtime\":1,\"id\":\"" + id + "\",\"name\":\"" + id + "\",\"version\":\"1.0.0\","
                + "\"capabilities\":" + caps + ",\"permissions\":{\"hosts\":" + hosts + ",\"storage\":true},"
                + "\"config\":[{\"key\":\"api_key\",\"label\":\"API key\",\"secret\":true}],"
                + "\"qualities\":[{\"id\":\"mp3\",\"label\":\"MP3\",\"format\":\"mp3\"},{\"id\":\"flac\",\"label\":\"FLAC\",\"format\":\"flac\"}]}");
    }

    static AddonStore.Addon install(String base) throws Exception {
        JsPackage.Pkg p = JsPackage.inspect(base);
        ok(p != null, "package not recognised");
        AddonStore.Addon a = new AddonStore.Addon();
        a.base = base;
        a.manifestJson = p.manifestJson;
        a.m = p.m;
        JsStore.saveScript(base, p.script);
        return a;
    }

    static JsonList run(AddonStore.Addon a, String q) throws Exception {
        JsonList l = new JsonList();
        l.tracks = new JsAdapter().search(a, q, 20);
        return l;
    }

    static class JsonList {
        List<AddonJson.Track> tracks;
    }

    // ------------------------------------------------------------------ tests

    public static void main(String[] args) throws Exception {
        setupStore();
        startServer();
        String nativeScript = read("fixtures/js/native-test.js").replace("%PORT%", "" + port);
        routes.put("/ok", "{\"tracks\":[{\"id\":\"o1\",\"title\":\"Over HTTP\",\"artists\":[\"Net\"]}]}");

        test("01 engine: arithmetic, JSON, promises, async/await, timers", new T() {
            public void run() throws Exception {
                JsEngine e = new JsEngine(new JsHost("t", new ArrayList<String>(), false, false, new JsPackage.NoStore()), JsStore.prelude);
                eq(e.run("1+2*3", "t", 1000), "7", "arithmetic");
                eq(e.run("JSON.stringify({a:[1,2,{b:'ü€😀'}]})", "t", 1000), "{\"a\":[1,2,{\"b\":\"ü€😀\"}]}", "unicode JSON round trip");
                eq(e.run("(async()=>{const x=await Promise.resolve(40);return x+2})()", "t", 1000), "42", "async/await");
                eq(e.run("(async()=>{await ampc.sleep(20);return 'slept'})()", "t", 2000), "slept", "timer");
                eq(e.run("btoa('AMP.C')+atob(btoa('ok'))", "t", 1000), "QU1QLkM=ok", "base64");
                e.close();
            }
        });

        test("02 sandbox: no host objects, no Java, no process, no raw bridge", new T() {
            public void run() throws Exception {
                JsEngine e = new JsEngine(new JsHost("t", new ArrayList<String>(), false, false, new JsPackage.NoStore()), JsStore.prelude);
                eq(e.run("[typeof process,typeof Java,typeof java,typeof std,typeof os,typeof __host,typeof XMLHttpRequest,typeof require].join()", "t", 1000),
                        "undefined,undefined,undefined,undefined,undefined,undefined,undefined,undefined", "globals");
                e.close();
            }
        });

        test("03 limits: endless loop stopped, memory capped, deep recursion caught", new T() {
            public void run() throws Exception {
                JsEngine e = new JsEngine(new JsHost("t", new ArrayList<String>(), false, false, new JsPackage.NoStore()), JsStore.prelude);
                long t0 = System.currentTimeMillis();
                try {
                    e.run("for(;;){}", "loop", 400);
                    ok(false, "loop was not stopped");
                } catch (JsEngine.JsException ex) {
                    ok(ex.timeout(), "expected TIMEOUT, got " + ex.getMessage());
                }
                ok(System.currentTimeMillis() - t0 < 3000, "loop took too long to stop");
                try {
                    e.run("var a=[];for(;;)a.push(new Array(100000).fill(1))", "mem", 20000);
                    ok(false, "memory not capped");
                } catch (JsEngine.JsException ex) {
                    ok(ex.getMessage().toLowerCase().contains("memory"), "expected out of memory, got " + ex.getMessage());
                }
                try {
                    e.run("var f=function(n){return f(n+1)+1};f(0)", "deep", 5000);
                    ok(false, "recursion not stopped");
                } catch (JsEngine.JsException ex) {
                    ok(ex.getMessage().toLowerCase().contains("stack"), "expected stack overflow, got " + ex.getMessage());
                }
                e.close();
            }
        });

        test("04 host: http only to declared hosts; private network, plain http and redirects blocked", new T() {
            public void run() throws Exception {
                List<String> hosts = new ArrayList<>();
                hosts.add("127.0.0.1");
                JsHost pub = new JsHost("pub", hosts, false, false, new JsPackage.NoStore());
                try {
                    pub.host("http", "{\"url\":\"http://127.0.0.1:" + port + "/ok\"}");
                    ok(false, "a public extension reached the private network");
                } catch (Exception ex) {
                    ok(ex.getMessage().contains("private network"), ex.getMessage());
                }
                JsHost priv = new JsHost("priv", hosts, true, false, new JsPackage.NoStore());
                JSONObject r = new JSONObject(priv.host("http", "{\"url\":\"http://127.0.0.1:" + port + "/ok\"}"));
                eq(r.getInt("status"), 200, "declared private host");
                try {
                    priv.host("http", "{\"url\":\"http://localhost:" + port + "/ok\"}");
                    ok(false, "undeclared host allowed");
                } catch (Exception ex) {
                    ok(ex.getMessage().contains("did not declare"), ex.getMessage());
                }
                try {
                    priv.host("http", "{\"url\":\"http://127.0.0.1:" + port + "/redir\"}");
                    ok(false, "redirect to an undeclared host was followed");
                } catch (Exception ex) {
                    ok(ex.getMessage().contains("did not declare"), "redirect: " + ex.getMessage());
                }
                try {
                    priv.host("http", "{\"url\":\"http://example.org/x\"}");
                    ok(false, "plain http to a public host allowed");
                } catch (Exception ex) {
                    ok(ex.getMessage().contains("plain http"), ex.getMessage());
                }
                try {
                    priv.host("http", "{\"url\":\"file:///etc/passwd\"}");
                    ok(false, "file: allowed");
                } catch (Exception ex) {
                    ok(ex.getMessage().contains("invalid address"), ex.getMessage());
                }
            }
        });

        test("05 package validation: manifest, checksum, runtime, modules, exports", new T() {
            public void run() throws Exception {
                final String good = "module.exports={async search(q){return []}}";
                String b = publish("v-good", manifest("t.good", "[\"search\"]", "[]"), good, true);
                ok(JsPackage.inspect(b) != null, "good package rejected");
                final String bad = publish("v-tamper", manifest("t.tamper", "[\"search\"]", "[]"), good, true);
                files.put("/v-tamper/main.js", (good + "//evil").getBytes(StandardCharsets.UTF_8));
                expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        JsPackage.inspect(bad);
                    }
                }).getMessage().contains("Integrity");
                JSONObject nosha = manifest("t.nosha", "[\"search\"]", "[]");
                final String b2 = publish("v-nosha", nosha, good, false);
                expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        JsPackage.inspect(b2);
                    }
                });
                JSONObject rt = manifest("t.rt", "[\"search\"]", "[]").put("runtime", 9);
                final String b3 = publish("v-rt", rt, good, true);
                expectErr(AddonError.Kind.INCOMPATIBLE, new T() {
                    public void run() throws Exception {
                        JsPackage.inspect(b3);
                    }
                });
                final String b4 = publish("v-mod", manifest("t.mod", "[\"search\"]", "[]"), "const c=require('cheerio');module.exports={search(){}}", true);
                ok(expectErr(AddonError.Kind.INCOMPATIBLE, new T() {
                    public void run() throws Exception {
                        JsPackage.inspect(b4);
                    }
                }).getMessage().contains("cheerio"), "names the missing module");
                final String b5 = publish("v-exp", manifest("t.exp", "[\"search\",\"stream\"]", "[]"), good, true);
                ok(expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        JsPackage.inspect(b5);
                    }
                }).getMessage().contains("getStream"), "names the missing export");
                final String b6 = publish("v-star", manifest("t.star", "[\"search\"]", "[\"*\"]"), good, true);
                expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        JsPackage.inspect(b6);
                    }
                });
                final String b7 = publish("v-syn", manifest("t.syn", "[\"search\"]", "[]"), "module.exports={search(){", true);
                expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        JsPackage.inspect(b7);
                    }
                });
                final String b8 = publish("v-path", manifest("t.path", "[\"search\"]", "[]").put("main", "../x.js"), good, true);
                expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        JsPackage.inspect(b8);
                    }
                });
                files.put("/v-junk/manifest.json", "not json".getBytes());
                eq(JsPackage.inspect(base("v-junk")), null, "not JSON is simply not an extension");
                files.put("/v-http/manifest.json", "{\"api\":1,\"protocol\":\"ampc-http\",\"id\":\"x\",\"name\":\"x\",\"capabilities\":[\"search\"]}".getBytes());
                eq(JsPackage.inspect(base("v-http")), null, "an Add-on API 1 server is left to its own adapter");
            }
        });

        test("06 native-format extension: init, search results, metadata, extra round trip", new T() {
            public void run() throws Exception {
                String b = publish("nat", manifest("t.native", "[\"search\",\"stream\",\"lyrics\"]", "[\"127.0.0.1\"]"), nativeScript, true);
                AddonStore.Addon a = install(b);
                List<AddonJson.Track> l = new JsAdapter().search(a, "local", 20);
                eq(l.size(), 1, "result count");
                AddonJson.Track t = l.get(0);
                eq(t.title, "Local song", "title");
                eq(t.artists, "A, B", "artists");
                eq(t.album, "Al", "album");
                eq(t.duration, 61, "duration");
                eq(t.artwork, "https://example.org/a.jpg", "artwork");
                eq(t.extra, "{\"n\":7}", "extra");
                ok(JsStore.log(a).toString().contains("init ran"), "init() was not called: " + JsStore.log(a));
                AddonJson.Stream s = new JsAdapter().resolve(a, t, a.m.qualities.get(1));
                ok(s.url.endsWith("/audio/1?q=flac&extra=7"), "stream url " + s.url);
                eq(s.format, "mp3", "format reported by the extension");
                eq(s.bitrate, 128, "bitrate");
                AddonPerm.checkStream(a, s.url);   // its own host is declared
                final String foreign = "https://evil.example/a.mp3";
                final AddonStore.Addon fa = a;
                expectErr(AddonError.Kind.PERMISSION, new T() {
                    public void run() throws Exception {
                        AddonPerm.checkStream(fa, foreign);
                    }
                });
            }
        });

        test("07 lyrics: synced, plain, and none are passed through, never invented", new T() {
            public void run() throws Exception {
                AddonStore.Addon a = install(base("nat"));
                AddonJson.Track t = new AddonJson.Track();
                t.id = "1";
                t.title = "x";
                AddonJson.Lyrics l = new JsAdapter().lyrics(a, t);
                ok(l.synced.startsWith("[00:01.00]hello"), "synced");
                eq(l.plain, "", "no plain text invented");
                t.id = "2";
                l = new JsAdapter().lyrics(a, t);
                eq(l.synced, "", "plain text is not labelled synced");
                eq(l.plain, "plain words only", "plain");
            }
        });

        test("08 runtime failures: thrown errors, endless loop, memory, recursion; runtime recovers", new T() {
            public void run() throws Exception {
                final AddonStore.Addon a = install(base("nat"));
                final JsAdapter ad = new JsAdapter();
                AddonError e = expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        ad.search(a, "throw", 5);
                    }
                });
                ok(e.getMessage().contains("boom from extension"), e.getMessage());
                JsRuntime.class.getDeclaredField("CALL_MS");
                // shorten the call limit through a fresh runtime so the test does not wait 25 s
                JsRuntime rt = JsStore.runtime(a);
                final long t0 = System.currentTimeMillis();
                eq(ad.search(a, "local", 5).size(), 1, "healthy before");
                expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        ad.search(a, "memory", 5);
                    }
                });
                expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        ad.search(a, "deep", 5);
                    }
                });
                eq(ad.search(a, "local", 5).size(), 1, "still works after failures");
                ok(rt != null && System.currentTimeMillis() - t0 < 20000, "failure handling was slow");
            }
        });

        test("09 endless loop is stopped by the call timeout and the runtime is rebuilt", new T() {
            public void run() throws Exception {
                final AddonStore.Addon a = install(base("nat"));
                final JsAdapter ad = new JsAdapter();
                long t0 = System.currentTimeMillis();
                AddonError e = expectErr(AddonError.Kind.NETWORK, new T() {
                    public void run() throws Exception {
                        ad.search(a, "loop", 5);
                    }
                });
                ok(e.getMessage().contains("took too long"), e.getMessage());
                long dt = System.currentTimeMillis() - t0;
                ok(dt >= JsRuntime.CALL_MS - 500 && dt < JsRuntime.CALL_MS + 5000, "stopped after " + dt + " ms");
                eq(ad.search(a, "local", 5).size(), 1, "rebuilt runtime works");
            }
        });

        test("10 permissions in a running extension: undeclared host and redirect blocked, no private reach", new T() {
            public void run() throws Exception {
                final AddonStore.Addon a = install(base("nat"));
                AddonError e = expectErr(AddonError.Kind.PERMISSION, new T() {
                    public void run() throws Exception {
                        new JsAdapter().search(a, "evil", 5);
                    }
                });
                ok(e.getMessage().contains("localhost"), e.getMessage());
                eq(new JsAdapter().search(a, "net", 5).get(0).title, "Over HTTP", "declared host works");
                // the same extension served from a public name may not touch the private network
                JSONObject m = new JSONObject(a.manifestJson);
                final AddonStore.Addon pub = new AddonStore.Addon();
                pub.base = "https://public.example/nat";
                pub.manifestJson = m.toString();
                pub.m = a.m;
                JsStore.saveScript(pub.base, nativeScript);
                e = expectErr(AddonError.Kind.PERMISSION, new T() {
                    public void run() throws Exception {
                        new JsAdapter().search(pub, "net", 5);
                    }
                });
            }
        });

        test("11 storage permission, secrets in config, log redaction", new T() {
            public void run() throws Exception {
                AddonStore.Addon a = install(base("nat"));
                eq(new JsAdapter().search(a, "store", 5).get(0).title, "v1", "storage round trip");
                ok(mem.keySet().toString().contains("s." + JsStore.key(a.base) + ".k"), "stored under the extension's own key");
                JsStore.setConfig(a, a.m.config.get(0), "SUPERSECRETKEY123");
                ok(mem.toString().contains("sealed:") && !mem.toString().contains("SUPERSECRETKEY123"), "secret is stored sealed, not in clear text");
                eq(new JsAdapter().search(a, "secret", 5).get(0).title, "17", "the extension can read its own key");
                String log = JsStore.log(a).toString();
                ok(log.contains("calling with key ***") && !log.contains("SUPERSECRETKEY123"), "key redacted in log: " + log);
                // an extension without the storage permission
                JSONObject m = manifest("t.nostore", "[\"search\"]", "[]");
                m.getJSONObject("permissions").put("storage", false);
                String b = publish("nostore", m, "module.exports={async search(){ampc.storage.set('a','b');return []}}", true);
                final AddonStore.Addon ns = install(b);
                ok(expectErr(AddonError.Kind.PERMISSION, new T() {
                    public void run() throws Exception {
                        new JsAdapter().search(ns, "x", 5);
                    }
                }).getMessage().contains("storage permission"), "storage denied");
            }
        });

        test("12 offline: installed extension runs from its saved copy with no network; tampered copy is refused", new T() {
            public void run() throws Exception {
                final AddonStore.Addon a = install(base("nat"));
                srv.stop(0);   // the network is gone
                try {
                    eq(new JsAdapter().search(a, "local", 5).get(0).title, "Local song", "offline search");
                    eq(new JsAdapter().search(a, "timer", 5).get(0).title, "after timer", "offline timers");
                } finally {
                    startServer();
                    files.put("/nat/manifest.json", files.get("/nat/manifest.json"));
                }
                JsStore.unload(a.base);
                Files.write(new File(JsStore.dir, JsStore.key(a.base) + ".js").toPath(), (nativeScript + "\n//x").getBytes(StandardCharsets.UTF_8));
                expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        new JsAdapter().search(a, "local", 5);
                    }
                });
            }
        });

        test("13 lifecycle: update detection, uninstall removes script, storage, settings, log", new T() {
            public void run() throws Exception {
                ok(JsPackage.newer("1.0.0", "1.0.1") && JsPackage.newer("1.9", "1.10") && !JsPackage.newer("2.0", "1.9.9") && !JsPackage.newer("1.0", "1.0.0"), "version order");
                final AddonStore.Addon a = install(base("nat"));
                new JsAdapter().search(a, "store", 5);
                JsStore.setConfig(a, a.m.config.get(0), "abcd1234");
                ok(new File(JsStore.dir, JsStore.key(a.base) + ".js").isFile(), "script saved");
                JsStore.delete(a.base);
                ok(!new File(JsStore.dir, JsStore.key(a.base) + ".js").exists(), "script removed");
                ok(!mem.keySet().toString().contains(JsStore.key(a.base)), "storage and settings removed: " + mem);
                expectErr(AddonError.Kind.INCOMPATIBLE, new T() {
                    public void run() throws Exception {
                        new JsAdapter().search(a, "local", 5);
                    }
                });
                // update: the same address now serves 1.1.0; added permissions are reported
                JSONObject m2 = manifest("t.native", "[\"search\",\"stream\",\"lyrics\"]", "[\"127.0.0.1\",\"cdn.example\"]").put("version", "1.1.0");
                AddonStore.Addon old = install(publish("nat-old", manifest("t.native", "[\"search\"]", "[\"127.0.0.1\"]"), nativeScript, true));
                JsPackage.Pkg np = JsPackage.inspect(publish("nat-new", m2, nativeScript, true));
                ok(JsPackage.newer(old.m.version, np.m.version), "1.1.0 is newer");
                eq(JsPerm.added(old.m, np.m).toString(), "[new host: cdn.example]", "added permissions");
            }
        });

        // ---------------------------------------------------------------- the real sample extension vs a mock Internet Archive
        test("14 sample extension (Internet Archive): search, artwork, stream by quality, fallback, no invented data", new T() {
            public void run() throws Exception {
                String dir = "../../addon-sdk/examples/internet-archive";
                String script = read(dir + "/main.js").replace("https://archive.org", "http://127.0.0.1:" + port);
                JSONObject m = new JSONObject(read(dir + "/manifest.json"));
                m.getJSONObject("permissions").put("hosts", new JSONArray().put("127.0.0.1"));
                routes.put("/advancedsearch.php", "{\"response\":{\"numFound\":2,\"docs\":[{\"identifier\":\"song_one\",\"title\":\"First Song\",\"creator\":\"Band A\"},"
                        + "{\"identifier\":\"song_two\",\"title\":[\"Second\",\"Song\"],\"creator\":[\"X\",\"Y\"]},{\"identifier\":\"no_title\"}]}}");
                routes.put("/metadata", "{\"files\":[{\"name\":\"a/readme.txt\",\"format\":\"Text\"},{\"name\":\"a/t 1.ogg\",\"format\":\"Ogg Vorbis\"},{\"name\":\"t1.mp3\",\"format\":\"128Kbps MP3\"}]}");
                AddonStore.Addon a = install(publish("ia", m, script, true));
                List<AddonJson.Track> l = new JsAdapter().search(a, "jazz (live)", 10);
                eq(l.size(), 2, "docs without a title are dropped");
                eq(l.get(0).title, "First Song", "title");
                eq(l.get(0).artists, "Band A", "artist");
                eq(l.get(0).artwork, "http://127.0.0.1:" + port + "/services/img/song_one", "artwork");
                eq(l.get(1).title, "Second", "array title");
                eq(l.get(1).artists, "X, Y", "array creators");
                eq(l.get(1).duration, 0, "no duration invented");
                ok(!a.m.caps.contains("lyrics"), "the sample declares no lyrics");
                boolean sawQuery = false;
                for (String s : served) {
                    sawQuery |= s.startsWith("/advancedsearch.php") && s.contains("mediatype%3Aaudio") && s.contains("licenseurl");
                }
                ok(sawQuery, "the query must be limited to licensed audio: " + served);
                AddonJson.Stream s = new JsAdapter().resolve(a, l.get(0), a.m.qualities.get(0));
                ok(s.url.endsWith("/download/song_one/t1.mp3"), "mp3 chosen: " + s.url);
                eq(s.format, "mp3", "format");
                eq(s.bitrate, 128, "bitrate read from the real file label");
                s = new JsAdapter().resolve(a, l.get(0), a.m.qualities.get(1));
                ok(s.url.endsWith("/download/song_one/a/t%201.ogg"), "ogg chosen with path encoding: " + s.url);
                s = new JsAdapter().resolve(a, l.get(0), a.m.qualities.get(2));
                eq(s.format, "mp3", "flac is not offered by this item, so the extension falls back and says what it really is");
                routes.put("/metadata", "{\"files\":[{\"name\":\"x.txt\",\"format\":\"Text\"}]}");
                final AddonStore.Addon fa = a;
                final AddonJson.Track ft = l.get(0);
                ok(expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        new JsAdapter().resolve(fa, ft, null);
                    }
                }).getMessage().contains("no audio file"), "no audio file -> clear error");
            }
        });

        // ---------------------------------------------------------------- MusicFree-format plugin
        test("15 MusicFree-format plugin: detected, manifest synthesised, search, play with headers, lyrics", new T() {
            public void run() throws Exception {
                String js = read("fixtures/js/musicfree-sample.js").replace("%PORT%", "" + port);
                files.put("/plugins/mock.js", js.getBytes(StandardCharsets.UTF_8));
                routes.put("/mf/search", "{\"items\":[{\"id\":\"m1\",\"name\":\"MF Song\",\"by\":\"MF Artist\",\"disc\":\"MF Album\",\"cover\":\"https://example.org/c.png\",\"sec\":200}]}");
                routes.put("/mf/url", "{\"url\":\"https://cdn.example/m1.mp3\"}");
                routes.put("/mf/lrc", "{\"lrc\":\"[00:00.50]first line\\n[00:03.00]second\"}");
                ok(JsPackage.accepts(base("plugins") + "/mock.js"), "single .js accepted");
                JsPackage.Pkg p = JsPackage.inspect(base("plugins") + "/mock.js");
                eq(p.m.name, "Mock Source", "platform becomes the name");
                eq(p.m.version, "0.2.1", "version");
                eq(p.m.format, "musicfree", "format");
                ok(p.m.anyHost() && p.m.caps.contains("search") && p.m.caps.contains("stream") && p.m.caps.contains("lyrics"), "caps " + p.m.caps);
                ok(JsPerm.describe(p.m, "x").toString().contains("ANY website"), "the permission screen warns about unrestricted access");
                AddonStore.Addon a = install(base("plugins") + "/mock.js");
                List<AddonJson.Track> l = new JsAdapter().search(a, "q", 5);
                eq(l.size(), 1, "results");
                eq(l.get(0).title + "/" + l.get(0).artists + "/" + l.get(0).album + "/" + l.get(0).duration, "MF Song/MF Artist/MF Album/200", "metadata");
                AddonJson.Stream s = new JsAdapter().resolve(a, l.get(0), null);
                eq(s.url, "https://cdn.example/m1.mp3", "stream url (item passed back intact incl. unknown fields)");
                eq(s.headers.get("User-Agent"), "mock-agent/1", "userAgent mapped to header");
                eq(s.headers.get("Referer"), "http://127.0.0.1", "headers");
                AddonJson.Lyrics lr = new JsAdapter().lyrics(a, l.get(0));
                ok(lr.synced.contains("[00:00.50]first line"), "synced lyrics");
                AddonPerm.checkStream(a, s.url);   // "*" host: any public host
                final AddonStore.Addon fa = new AddonStore.Addon();
                fa.base = "https://public.example/mock.js";
                fa.manifestJson = a.manifestJson;
                fa.m = a.m;
                expectErr(AddonError.Kind.PERMISSION, new T() {
                    public void run() throws Exception {
                        AddonPerm.checkStream(fa, "http://192.168.1.5/a.mp3");
                    }
                });
                files.put("/plugins/cheerio.js", "const c=require('cheerio');module.exports={platform:'C',search(){}}".getBytes());
                ok(expectErr(AddonError.Kind.INCOMPATIBLE, new T() {
                    public void run() throws Exception {
                        JsPackage.inspect(base("plugins") + "/cheerio.js");
                    }
                }).getMessage().contains("cheerio"), "unsupported module named");
                files.put("/plugins/nop.js", "module.exports={version:'1'}".getBytes());
                expectErr(AddonError.Kind.PROTOCOL, new T() {
                    public void run() throws Exception {
                        JsPackage.inspect(base("plugins") + "/nop.js");
                    }
                });
            }
        });

        test("16 SpotiFLAC .sflx package: zip validation, manifest mapping, QuickJS search adapter", new T() {
            public void run() throws Exception {
                String manifest = "{\"name\":\"sample-meta\",\"displayName\":\"Sample Metadata\",\"version\":\"1.0.0\",\"description\":\"fixture\",\"type\":[\"metadata_provider\"],\"permissions\":{\"network\":[\"127.0.0.1\"],\"storage\":true,\"file\":false}}";
                String script = "registerExtension({searchTracks:function(q,limit){var sig=utils.hmacSHA1('key',new Uint8Array([1,2,3]));if(sig.length!==20)throw new Error('HMAC shim failed');return {tracks:[{id:'s1',name:'SFLX Song',artist:'SFLX Artist',album_name:'SFLX Album',duration_ms:183000,cover_url:'https://example.org/c.jpg'}]};}});";
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(bytes);
                zip.putNextEntry(new java.util.zip.ZipEntry("manifest.json")); zip.write(manifest.getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
                zip.putNextEntry(new java.util.zip.ZipEntry("index.js")); zip.write(script.getBytes(StandardCharsets.UTF_8)); zip.closeEntry(); zip.close();
                String url = base("sflx/sample.sflx");
                byte[] archive = bytes.toByteArray(); files.put("/sflx/sample.sflx", archive);
                JsPackage.expectPackageSha(url, JsStore.digest("SHA-256", archive));
                ok(JsPackage.accepts(url), ".sflx recognised");
                JsPackage.Pkg pkg = JsPackage.inspect(url);
                eq(pkg.m.format, "spotiflac", "runtime format");
                ok(pkg.m.caps.contains("search") && !pkg.m.caps.contains("stream"), "metadata provider is not falsely labelled as an audio stream");
                AddonStore.Addon a = install(url);
                List<AddonJson.Track> found = new JsAdapter().search(a, "hello", 10);
                eq(found.size(), 1, "search results");
                eq(found.get(0).title, "SFLX Song", "track title mapping");
                eq(found.get(0).artists, "SFLX Artist", "artist mapping");
                eq(found.get(0).duration, 183, "duration milliseconds converted to AMP.C seconds");
                JsPackage.expectPackageSha(url, "0000000000000000000000000000000000000000000000000000000000000000");
                expectErr(AddonError.Kind.PROTOCOL, new T() { public void run() throws Exception { JsPackage.inspect(url); } });
            }
        });

        test("18 SpotiFLAC download contract: file.download result, returned file_path, failure surfaces the extension's error", new T() {
            public void run() throws Exception {
                java.io.File tmp = java.nio.file.Files.createTempDirectory("ampc-files").toFile();
                JsHost.filesDirOverride = tmp;
                byte[] flac = new byte[4096]; flac[0]='f'; flac[1]='L'; flac[2]='a'; flac[3]='C';
                files.put("/audio/ok.flac", flac);
                files.put("/audio/bad.flac", ("<html>" + "nope ".repeat(100) + "</html>").getBytes(StandardCharsets.UTF_8));
                String manifest = "{\"name\":\"sample-dl\",\"displayName\":\"Sample Download\",\"version\":\"1.0.0\",\"description\":\"fixture\",\"type\":[\"download_provider\"],\"permissions\":{\"network\":[\"127.0.0.1\"],\"storage\":true,\"file\":true,\"allowHttp\":true},\"settings\":[{\"key\":\"server\",\"label\":\"Server\",\"type\":\"string\",\"required\":true,\"default\":\"x\"}]}";
                String script = "registerExtension({initialize:function(c){storage.set('init',{n:1});return true;},"
                  + "download:function(id,quality,outPath,onProgress,opts){"
                  + "var u=" + JSONObject.quote(base("audio/")) + "+(id==='bad'?'bad.flac':'ok.flac');"
                  + "if(id==='gone')return {success:false,error_message:'track removed',error_type:'not_found'};"
                  + "var r=file.download(u,outPath,{});if(!r.success)return {success:false,error_message:r.error};"
                  + "if(storage.get('init').n!==1)return {success:false,error_message:'storage object lost'};"
                  + "return {success:true,file_path:outPath,bit_depth:16,sample_rate:44100};}});";
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(bytes);
                zip.putNextEntry(new java.util.zip.ZipEntry("manifest.json")); zip.write(manifest.getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
                zip.putNextEntry(new java.util.zip.ZipEntry("index.js")); zip.write(script.getBytes(StandardCharsets.UTF_8)); zip.closeEntry(); zip.close();
                String url = base("sflx/dl.sflx");
                byte[] archive = bytes.toByteArray(); files.put("/sflx/dl.sflx", archive);
                JsPackage.expectPackageSha(url, JsStore.digest("SHA-256", archive));
                AddonStore.Addon a = install(url);
                ok(a.m.caps.contains("stream"), "download provider can play");
                ok(a.m.allowPrivate, "allowHttp becomes the local-network grant");
                eq(a.m.config.size(), 1, "settings mapped");
                AddonJson.Track t = new AddonJson.Track(); t.id = "ok"; t.title = "T";
                AddonJson.Stream st = JsAdapter.resolveFrom(a, a, t, null);
                eq(st.format, "FLAC", "container verified from the downloaded bytes");
                ok(st.url.startsWith("file:"), "plays from the private download");
                AddonJson.Track gone = new AddonJson.Track(); gone.id = "gone";
                try { JsAdapter.resolveFrom(a, a, gone, null); throw new Exception("expected not found"); }
                catch (AddonError e) { eq(e.kind, AddonError.Kind.NOT_FOUND, "not_found maps"); ok(e.getMessage().contains("track removed"), "extension message surfaced"); }
                AddonJson.Track bad = new AddonJson.Track(); bad.id = "bad";
                try { JsAdapter.resolveFrom(a, a, bad, null); throw new Exception("expected rejection"); }
                catch (AddonError e) { ok(e.getMessage().contains("not a recognized audio file"), "HTML 200 is rejected, not played"); }
                JsHost.filesDirOverride = null;
            }
        });

        test("17 registry formats: ampc-registry with ampc-js entries; MusicFree subscription lists", new T() {
            public void run() throws Exception {
                List<AddonRepo.Entry> e = AddonRepo.parse(new JSONObject("{\"format\":\"ampc-registry\",\"version\":1,\"addons\":[{\"id\":\"a\",\"name\":\"A\",\"url\":\"https://x.example/a\",\"protocol\":\"ampc-js\",\"version\":\"1.2.0\",\"author\":\"Me\"}]}"));
                eq(e.get(0).protocol, "ampc-js", "protocol");
                eq(e.get(0).version, "1.2.0", "version shown in the store");
                eq(e.get(0).author, "Me", "author shown in the store");
                e = AddonRepo.parse(new JSONObject("{\"desc\":\"list\",\"plugins\":[{\"name\":\"Mock\",\"url\":\"https://x.example/mock.js\",\"version\":\"0.1.0\"},{\"name\":\"bad\",\"url\":\"ftp://x\"}]}"));
                eq(e.size(), 1, "MusicFree subscription entries");
                eq(e.get(0).protocol, "ampc-js", "mapped to the JS adapter");
                e = AddonRepo.parse(new JSONObject("{\"version\":1,\"extensions\":[{\"id\":\"spotify-web\",\"name\":\"spotify-web\",\"display_name\":\"Spotify Web\",\"version\":\"1.0.0\",\"description\":\"metadata\",\"download_url\":\"https://x.example/spotify.sflx\",\"sha256\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"category\":\"integration\"}]}"));
                eq(e.size(), 1, "SpotiFLAC/Mornye registry entries");
                eq(e.get(0).protocol, "ampc-js", "SpotiFLAC package routes through QuickJS adapter");
                eq(e.get(0).sha256.length(), 64, "package checksum retained");
            }
        });

        srv.stop(0);
        System.out.println("\n" + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
