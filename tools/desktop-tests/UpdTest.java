package com.aura.player;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Desktop tests of the 10.1 updater (UpdLogic + UpdNet) against a real local HTTP server.
 * Build: javac -d out app/src/main/java/com/aura/player/{UpdLogic,UpdNet}.java tools/desktop-tests/UpdTest.java && java -cp out com.aura.player.UpdTest
 */
public class UpdTest {
    static int fails, checks;

    static void ck(boolean c, String m) {
        checks++;
        if (!c) {
            fails++;
            System.out.println("FAIL  " + m);
        }
    }

    static final String SHA_A = "a".repeat(64), SHA_B = "b".repeat(64);

    static String releaseJson(String tag, String body, boolean draft, boolean pre, String assets) {
        return "{\"url\":\"x\",\"html_url\":\"https://github.com/Mahathir15c/-AMP.C-Y2k/releases/tag/" + tag + "\",\"tag_name\":\"" + tag + "\",\"name\":\"AMP.C " + tag
                + " \\u2013 test\",\"draft\":" + draft + ",\"prerelease\":" + pre + ",\"published_at\":\"2026-12-08T10:00:00Z\",\"body\":\"" + body + "\",\"assets\":[" + assets + "]}";
    }

    static String asset(String name, long size, String url, String digest) {
        return "{\"name\":\"" + name + "\",\"size\":" + size + ",\"content_type\":\"application/vnd.android.package-archive\",\"browser_download_url\":\"" + url + "\""
                + (digest == null ? "" : ",\"digest\":\"" + digest + "\"") + "}";
    }

    static void logic() throws Exception {
        // JSON reader
        Object o = UpdLogic.json("{\"a\":[1,2.5,true,null,\"\\u00e9\\n\"],\"b\":{}}");
        ck(o instanceof Map && ((List<?>) ((Map<?, ?>) o).get("a")).size() == 5, "json structure");
        ck("é\n".equals(((List<?>) ((Map<?, ?>) o).get("a")).get(4)), "json unicode / newline escape");
        for (String bad : new String[]{"{", "{\"a\":}", "[1,2", "\"abc", "{\"a\":1} x", "", "nul"}) {
            try {
                UpdLogic.json(bad);
                ck(false, "json should reject: " + bad);
            } catch (IOException e) {
                ck(true, "");
            }
        }
        // release parsing
        String body = "## What\\u0027s new\\n- Smooth slider\\n- **DSP Studio**\\n\\nversionCode: 45\\nSHA-256: " + SHA_A + "\\n";
        UpdLogic.Release r = UpdLogic.parseRelease(releaseJson("v10.1", body, false, false,
                asset("AMP.C-10_1.apk", 1234567, "https://github.com/x/AMP.C-10_1.apk", "sha256:" + SHA_B) + "," + asset("notes.txt", 5, "https://github.com/x/notes.txt", null)));
        ck("10.1".equals(r.versionName()) && r.versionCode == 45 && !r.draft && !r.prerelease, "release fields: " + r.versionName() + " " + r.versionCode);
        ck(r.assets.size() == 2 && r.assets.get(0).size == 1234567, "assets parsed");
        ck(UpdLogic.pickApk(r) != null && UpdLogic.pickApk(r).name.equals("AMP.C-10_1.apk"), "apk picked");
        ck(UpdLogic.plainNotes(r.body).contains("• Smooth slider") && !UpdLogic.plainNotes(r.body).toLowerCase().contains("versioncode") && !UpdLogic.plainNotes(r.body).contains("SHA-256"),
                "notes cleaned: " + UpdLogic.plainNotes(r.body));
        UpdLogic.Release noCode = UpdLogic.parseRelease(releaseJson("v10.1", "just text", false, false, ""));
        ck(noCode.versionCode == -1 && UpdLogic.pickApk(noCode) == null, "no marker, no apk");
        try {
            UpdLogic.parseRelease("{\"message\":\"Not Found\"}");
            ck(false, "release without tag must fail");
        } catch (IOException e) {
            ck(true, "");
        }
        UpdLogic.Release ob = UpdLogic.parseRelease(releaseJson("v10.1", "versionCode: 45", false, false, asset("other.apk", 10, "https://github.com/x/o.apk", null)
                + "," + asset("AMP.C-10_1.apk", 10, "https://github.com/x/a.apk", null)));
        ck(UpdLogic.pickApk(ob).name.equals("AMP.C-10_1.apk"), "AMP.C-* apk preferred over other apks");

        // versionCode comparison
        UpdLogic.Release r45 = UpdLogic.parseRelease(releaseJson("v10.1", "versionCode: 45", false, false, ""));
        ck(UpdLogic.isNewer(44, "10.0", r45), "45 > 44");
        ck(!UpdLogic.isNewer(45, "10.1", r45), "same version: no update");
        ck(!UpdLogic.isNewer(46, "10.2", r45), "installed newer: no update");
        UpdLogic.Release trick = UpdLogic.parseRelease(releaseJson("v99.0", "versionCode: 40", false, false, ""));
        ck(!UpdLogic.isNewer(44, "10.0", trick), "versionCode wins over a higher-looking name");
        UpdLogic.Release nameOnly = UpdLogic.parseRelease(releaseJson("v10.1", "", false, false, ""));
        ck(UpdLogic.isNewer(44, "10.0", nameOnly) && !UpdLogic.isNewer(44, "10.1", nameOnly) && !UpdLogic.isNewer(44, "10.10", nameOnly), "name fallback (10.10 > 10.1)");
        ck(UpdLogic.compareNames("9.7", "10.0") < 0 && UpdLogic.compareNames("10.0", "10.0.0") == 0 && UpdLogic.compareNames("10.1", "10.0") > 0, "dotted compare");
        ck(!UpdLogic.isNewer(1, "1", UpdLogic.parseRelease(releaseJson("v9", "versionCode: 99", true, false, ""))), "draft ignored");
        ck(!UpdLogic.isNewer(1, "1", UpdLogic.parseRelease(releaseJson("v9", "versionCode: 99", false, true, ""))), "prerelease ignored");
        ck(!UpdLogic.isNewer(1, "1", null), "null release");

        // trusted checksum sources
        UpdLogic.Asset apk = UpdLogic.pickApk(r);
        ck(SHA_A.equals(UpdLogic.expectedSha256(r, apk, SHA_A + "  AMP.C-10_1.apk\n")), "sidecar 'hex  name'");
        ck(SHA_A.equals(UpdLogic.expectedSha256(r, apk, SHA_A.toUpperCase() + "\n")), "sidecar bare hex, upper case");
        ck(SHA_B.equals(UpdLogic.expectedSha256(r, apk, SHA_B + "  *AMP.C-10_1.apk\n" + SHA_A + "  other.apk\n")), "sums file picks the matching name, binary marker");
        ck(SHA_B.equals(UpdLogic.expectedSha256(r, apk, SHA_A + "  other.apk\n" + SHA_B + "  AMP.C-10_1.apk\n")), "sums file: second line");
        ck(SHA_B.equals(UpdLogic.expectedSha256(r, apk, SHA_A + "  other.apk\n")), "no matching name in sums -> falls back to GitHub digest");
        UpdLogic.Release nd = UpdLogic.parseRelease(releaseJson("v10.1", "SHA-256: " + SHA_A, false, false, asset("AMP.C-10_1.apk", 1, "https://github.com/x/a.apk", null)));
        ck(SHA_A.equals(UpdLogic.expectedSha256(nd, UpdLogic.pickApk(nd), null)), "release-notes line");
        UpdLogic.Release none = UpdLogic.parseRelease(releaseJson("v10.1", "nothing", false, false, asset("AMP.C-10_1.apk", 1, "https://github.com/x/a.apk", null)));
        ck(UpdLogic.expectedSha256(none, UpdLogic.pickApk(none), null) == null, "no checksum published -> null");
        ck(UpdLogic.expectedSha256(none, UpdLogic.pickApk(none), "not a hash\n") == null, "garbage sidecar -> null");
        ck(UpdLogic.expectedSha256(none, UpdLogic.pickApk(none), SHA_A + "xx  AMP.C-10_1.apk") == null, "65-char hex is not accepted");
        UpdLogic.Release side = UpdLogic.parseRelease(releaseJson("v10.1", "", false, false, asset("AMP.C-10_1.apk", 1, "https://github.com/x/a.apk", null) + "," + asset("AMP.C-10_1.apk.sha256", 90, "https://github.com/x/a.sha", null)));
        ck(UpdLogic.pickChecksumAsset(side, UpdLogic.pickApk(side)).name.equals("AMP.C-10_1.apk.sha256"), "sidecar asset found");

        // URL policy
        String[][] urls = {{"https://api.github.com/repos/x", "1"}, {"https://github.com/a/b", "1"}, {"https://objects.githubusercontent.com/x", "1"}, {"https://release-assets.githubusercontent.com/x", "1"},
                {"http://github.com/a", "0"}, {"https://evil.com/github.com", "0"}, {"https://github.com.evil.com/x", "0"}, {"https://evilgithubusercontent.com/x", "0"},
                {"https://user@github.com/x", "0"}, {"https://github.com:8443/x", "0"}, {"ftp://github.com/x", "0"}, {"https://githubusercontent.com/x", "0"}};
        for (String[] u : urls) {
            ck(UpdLogic.allowedUrl(new URL(u[0])) == u[1].equals("1"), "url policy " + u[0]);
        }
        // rate limit and scheduling
        long now = 1_000_000_000_000L;
        ck(UpdLogic.backoffMs(200, "", "", "", now) == 0, "200 no back-off");
        ck(UpdLogic.backoffMs(403, "0", String.valueOf(now / 1000 + 600), "", now) == 600_000L, "403 + reset header");
        ck(UpdLogic.backoffMs(429, "", "", "120", now) == 120_000L, "429 Retry-After");
        ck(UpdLogic.backoffMs(403, "0", String.valueOf(now / 1000 - 50), "", now) == 60_000L, "reset in the past -> at least a minute");
        ck(UpdLogic.backoffMs(403, "5", "", "", now) == 15 * 60_000L, "plain 403 -> 15 min");
        ck(UpdLogic.backoffMs(429, "", "", "999999999", now) == 24 * 3600_000L, "capped at 24 h");
        ck(!UpdLogic.shouldCheck(now, now - 1000, 12 * 3600_000L, 0), "checked a second ago");
        ck(UpdLogic.shouldCheck(now, now - 13 * 3600_000L, 12 * 3600_000L, 0), "checked 13 h ago");
        ck(!UpdLogic.shouldCheck(now, now - 13 * 3600_000L, 12 * 3600_000L, now + 1000), "inside a back-off");
        ck(UpdLogic.shouldCheck(now, now + 5000, 12 * 3600_000L, 0), "clock moved back");
        // APK acceptance
        Set<String> c1 = new HashSet<>(Arrays.asList("c1")), c2 = new HashSet<>(Arrays.asList("c2"));
        ck(UpdLogic.checkApk("com.aura.player", 44, c1, "com.aura.player", 45, c1) == null, "good update accepted");
        ck(UpdLogic.checkApk("com.aura.player", 44, c1, null, 45, c1) != null, "unreadable apk");
        ck(UpdLogic.checkApk("com.aura.player", 44, c1, "com.other", 45, c1).contains("different app"), "other package");
        ck(UpdLogic.checkApk("com.aura.player", 44, c1, "com.aura.player", 44, c1).contains("not newer"), "same versionCode");
        ck(UpdLogic.checkApk("com.aura.player", 44, c1, "com.aura.player", 43, c1).contains("not newer"), "downgrade");
        ck(UpdLogic.checkApk("com.aura.player", 44, c1, "com.aura.player", 45, c2).contains("different certificate"), "signature mismatch");
        ck(UpdLogic.checkApk("com.aura.player", 44, c1, "com.aura.player", 45, new HashSet<String>()).contains("not signed"), "unsigned");
        ck(UpdLogic.checkApk("com.aura.player", 44, new HashSet<String>(), "com.aura.player", 45, c1).contains("different certificate"), "installed certs unknown -> refuse");
        ck(UpdLogic.fmtSize(1536 * 1024).equals("1.5 MB") && UpdLogic.fmtSize(-1).equals("size unknown"), "sizes");
        // hashing
        File t = File.createTempFile("abc", ".bin");
        Files.write(t.toPath(), "abc".getBytes("UTF-8"));
        ck(UpdLogic.sha256Hex(t).equals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"), "sha256 test vector");
        ck(!UpdLogic.looksLikeZip(t), "text is not a zip");
        Files.write(t.toPath(), new byte[]{'P', 'K', 3, 4, 0});
        ck(UpdLogic.looksLikeZip(t), "zip magic");
        t.delete();
    }

    // ---------------------------------------------------------------- HTTP
    static byte[] APK;
    static final AtomicInteger flakyCalls = new AtomicInteger();

    static void net() throws Exception {
        APK = new byte[300_000];
        new Random(5).nextBytes(APK);
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final String base = "http://127.0.0.1:" + s.getAddress().getPort();
        s.createContext("/api", ex -> {
            String inm = ex.getRequestHeaders().getFirst("If-None-Match");
            if ("\"v1\"".equals(inm)) {
                ex.sendResponseHeaders(304, -1);
                ex.close();
                return;
            }
            byte[] b = releaseJson("v10.1", "versionCode: 45", false, false, "").getBytes("UTF-8");
            ex.getResponseHeaders().add("ETag", "\"v1\"");
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        s.createContext("/limited", ex -> {
            ex.getResponseHeaders().add("X-RateLimit-Remaining", "0");
            ex.getResponseHeaders().add("X-RateLimit-Reset", String.valueOf(System.currentTimeMillis() / 1000 + 900));
            byte[] b = "{\"message\":\"API rate limit exceeded\"}".getBytes();
            ex.sendResponseHeaders(403, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        s.createContext("/missing", ex -> {
            byte[] b = "{\"message\":\"Not Found\"}".getBytes();
            ex.sendResponseHeaders(404, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        s.createContext("/redir", ex -> {
            ex.getResponseHeaders().add("Location", "/apk");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        s.createContext("/evilredir", ex -> {
            ex.getResponseHeaders().add("Location", "http://example.com/apk");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        s.createContext("/loop", ex -> {
            ex.getResponseHeaders().add("Location", "/loop");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        s.createContext("/apk", ex -> serve(ex, APK, -1));
        s.createContext("/flaky", ex -> serve(ex, APK, flakyCalls.getAndIncrement() == 0 ? 100_000 : -1));
        s.createContext("/norange", ex -> {            // ignores Range, always sends 200 with the whole file
            ex.sendResponseHeaders(200, APK.length);
            ex.getResponseBody().write(APK);
            ex.close();
        });
        s.createContext("/badrange", ex -> {           // answers 206 with a Content-Range that starts somewhere else
            ex.getResponseHeaders().add("Content-Range", "bytes 0-" + (APK.length - 1) + "/" + APK.length);
            ex.sendResponseHeaders(206, APK.length);
            ex.getResponseBody().write(APK);
            ex.close();
        });
        s.createContext("/toobig", ex -> {
            byte[] big = new byte[APK.length + 5000];
            ex.sendResponseHeaders(200, 0);                  // chunked, longer than announced elsewhere
            ex.getResponseBody().write(big);
            ex.close();
        });
        s.createContext("/htmlpage", ex -> {
            byte[] b = "<html>login</html>".getBytes();
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        s.start();
        try {
            // default policy refuses plain http and non-GitHub hosts
            try {
                UpdNet.getText(base + "/api", null, true, 3000);
                ck(false, "default policy must block http://127.0.0.1");
            } catch (IOException e) {
                ck(e.getMessage().contains("blocked"), "default policy blocks local http: " + e.getMessage());
            }
            UpdNet.policy = u -> u.getHost().equals("127.0.0.1");
            UpdNet.Resp r = UpdNet.getText(base + "/api", null, true, 3000);
            ck(r.status == 200 && r.etag.equals("\"v1\"") && UpdLogic.parseRelease(r.body).versionCode == 45, "API 200 + ETag");
            UpdNet.Resp r2 = UpdNet.getText(base + "/api", r.etag, true, 3000);
            ck(r2.status == 304 && r2.body.isEmpty(), "conditional request -> 304");
            UpdNet.Resp lim = UpdNet.getText(base + "/limited", null, true, 3000);
            ck(lim.status == 403 && "0".equals(lim.remaining) && UpdLogic.backoffMs(lim.status, lim.remaining, lim.reset, lim.retryAfter, System.currentTimeMillis()) >= 800_000L, "rate limit answer");
            ck(UpdNet.getText(base + "/missing", null, true, 3000).status == 404, "404 surfaced");
            ck(UpdNet.getText(base + "/redir", null, false, 3000).status == 200, "redirect followed");
            try {
                UpdNet.getText(base + "/loop", null, false, 3000);
                ck(false, "redirect loop must fail");
            } catch (IOException e) {
                ck(e.getMessage().contains("redirect"), "redirect loop stops");
            }
            try {
                UpdNet.getText(base + "/evilredir", null, false, 3000);
                ck(false, "redirect to another host must be blocked");
            } catch (IOException e) {
                ck(e.getMessage().contains("blocked"), "redirect to a foreign host is blocked");
            }
            try {
                UpdNet.getText("http://127.0.0.1:1/x", null, true, 800);
                ck(false, "connection refused expected");
            } catch (IOException e) {
                ck(true, "");
            }

            // plain download through a redirect, then hash
            File d = Files.createTempDirectory("upd").toFile();
            File p = new File(d, "a.part");
            long n = UpdNet.download(base + "/redir", p, APK.length, new UpdNet.Cancel(), null, 5000);
            ck(n == APK.length && UpdLogic.sha256Hex(p).equals(UpdLogic.hex(java.security.MessageDigest.getInstance("SHA-256").digest(APK))), "full download + sha256 matches");
            // already complete part -> no request needed
            ck(UpdNet.download(base + "/apk", p, APK.length, null, null, 5000) == APK.length, "complete file is not downloaded again");
            // tamper: flip one byte -> hash must differ (checksum mismatch detection)
            byte[] cp = Files.readAllBytes(p.toPath());
            cp[1000] ^= 1;
            Files.write(p.toPath(), cp);
            ck(!UpdLogic.sha256Hex(p).equals(UpdLogic.hex(java.security.MessageDigest.getInstance("SHA-256").digest(APK))), "tampered file has a different sha256");
            p.delete();

            // interrupted download then resume
            File f2 = new File(d, "flaky.part");
            try {
                UpdNet.download(base + "/flaky", f2, APK.length, null, null, 5000);
                ck(false, "interrupted download must throw");
            } catch (IOException e) {
                ck(!(e instanceof UpdNet.CancelledException), "interruption is an IOException");
            }
            ck(f2.exists() && f2.length() > 0 && f2.length() < APK.length, "partial file kept after the interruption (" + f2.length() + ")");
            long part = f2.length();
            long n2 = UpdNet.download(base + "/flaky", f2, APK.length, null, null, 5000);
            ck(n2 == APK.length && Arrays.equals(Files.readAllBytes(f2.toPath()), APK), "resume with Range completes a byte-identical file (from " + part + ")");

            // cancellation
            File f3 = new File(d, "cancel.part");
            final UpdNet.Cancel cc = new UpdNet.Cancel();
            try {
                UpdNet.download(base + "/apk", f3, APK.length, cc, (dn, tt) -> cc.flag = true, 5000);
                ck(false, "cancel expected");
            } catch (UpdNet.CancelledException e) {
                ck(true, "");
            }
            ck(f3.exists() && f3.length() < APK.length, "cancel keeps the partial file for a later resume");
            cc.flag = false;
            ck(UpdNet.download(base + "/apk", f3, APK.length, cc, null, 5000) == APK.length && Arrays.equals(Files.readAllBytes(f3.toPath()), APK), "resume after cancel");

            // server ignores Range -> restarts cleanly, no corruption
            File f4 = new File(d, "norange.part");
            Files.write(f4.toPath(), Arrays.copyOf(APK, 5000));
            ck(UpdNet.download(base + "/norange", f4, APK.length, null, null, 5000) == APK.length && Arrays.equals(Files.readAllBytes(f4.toPath()), APK), "server without Range support: restart from 0");
            // wrong Content-Range
            File f5 = new File(d, "badrange.part");
            Files.write(f5.toPath(), Arrays.copyOf(APK, 5000));
            try {
                UpdNet.download(base + "/badrange", f5, APK.length, null, null, 5000);
                ck(false, "bad Content-Range must fail");
            } catch (IOException e) {
                ck(!f5.exists(), "bad Content-Range: partial file discarded");
            }
            // more data than the release announced
            File f6 = new File(d, "big.part");
            try {
                UpdNet.download(base + "/toobig", f6, APK.length, null, null, 5000);
                ck(false, "oversized download must fail");
            } catch (IOException e) {
                ck(!f6.exists(), "oversized download discarded: " + e.getMessage());
            }
            // an HTML error page instead of an APK
            File f7 = new File(d, "html.part");
            try {
                UpdNet.download(base + "/htmlpage", f7, APK.length, null, null, 5000);
                ck(false, "wrong-size body must fail");
            } catch (IOException e) {
                ck(true, "");
            }
            ck(!f7.exists(), "wrong-size (HTML) body rejected up front, nothing kept");
            File h = new File(d, "h.bin");
            Files.write(h.toPath(), "<html>login</html>".getBytes());
            ck(!UpdLogic.looksLikeZip(h), "non-APK body is detected by the magic check");
            h.delete();
            for (File x : d.listFiles()) {
                x.delete();
            }
            d.delete();
        } finally {
            s.stop(0);
        }
    }

    static void serve(HttpExchange ex, byte[] data, int cutAfter) throws IOException {
        String rg = ex.getRequestHeaders().getFirst("Range");
        int from = 0;
        int status = 200;
        if (rg != null && rg.startsWith("bytes=")) {
            from = Integer.parseInt(rg.substring(6, rg.indexOf('-')));
            if (from >= data.length) {
                ex.sendResponseHeaders(416, -1);
                ex.close();
                return;
            }
            status = 206;
            ex.getResponseHeaders().add("Content-Range", "bytes " + from + "-" + (data.length - 1) + "/" + data.length);
        }
        int len = data.length - from;
        ex.sendResponseHeaders(status, len);
        OutputStream o = ex.getResponseBody();
        if (cutAfter >= 0) {
            o.write(data, from, cutAfter);
            o.flush();
            ex.getHttpContext().getServer();      // drop the connection with bytes missing
            ex.close();
            return;
        }
        o.write(data, from, len);
        ex.close();
    }

    public static void main(String[] a) throws Exception {
        logic();
        net();
        if (fails == 0) {
            System.out.println("ALL UPDATER TESTS PASSED (" + checks + " checks)");
        } else {
            System.out.println(fails + " of " + checks + " UPDATER CHECKS FAILED");
            System.exit(1);
        }
    }
}
