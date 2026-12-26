package com.aura.player;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.List;
import org.json.JSONObject;

/** Regression test for the 13.6 Subsonic adapter against a tiny mock Subsonic server (detect, sign-in, search, stream address, errors). */
public class SubsonicTest {
    static void eq(Object a, Object b, String w) {
        if (!String.valueOf(a).equals(String.valueOf(b))) {
            throw new AssertionError(w + ": expected <" + b + "> got <" + a + ">");
        }
    }

    public static void main(String[] args) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/rest/", ex -> {
            String p = ex.getRequestURI().getPath(), q = String.valueOf(ex.getRequestURI().getQuery());
            String body;
            if (p.endsWith("ping.view")) {
                body = "{\"subsonic-response\":{\"status\":\"ok\",\"version\":\"1.16.1\"}}";
            } else if (!q.contains("u=alice") || !q.contains("t=")) {
                body = "{\"subsonic-response\":{\"status\":\"failed\",\"error\":{\"code\":40,\"message\":\"Wrong\"}}}";
            } else if (p.endsWith("search3.view")) {
                body = "{\"subsonic-response\":{\"status\":\"ok\",\"searchResult3\":{\"song\":[{\"id\":\"42\",\"title\":\"Sub Song\",\"artist\":\"Sub Artist\",\"album\":\"Sub Album\",\"duration\":180,\"coverArt\":\"c1\"}]}}}";
            } else {
                body = "{\"subsonic-response\":{\"status\":\"ok\"}}";
            }
            byte[] b = body.getBytes("UTF-8");
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        s.start();
        String base = "http://127.0.0.1:" + s.getAddress().getPort();
        SubsonicAdapter ad = new SubsonicAdapter();
        JSONObject m = ad.detect(base);
        eq(m.getString("protocol"), "subsonic", "detected");
        AddonStore.Addon a = new AddonStore.Addon();
        a.base = base;
        a.manifestJson = m.toString();
        a.m = AddonJson.manifest(m);
        a.cred = "alice:secret";
        List<AddonJson.Track> t = ad.search(a, "sub", 10);
        eq(t.size(), 1, "results");
        eq(t.get(0).title + "/" + t.get(0).artists + "/" + t.get(0).album + "/" + t.get(0).duration, "Sub Song/Sub Artist/Sub Album/180", "metadata");
        if (!t.get(0).artwork.contains("getCoverArt.view")) {
            throw new AssertionError("artwork");
        }
        AddonJson.Stream st = ad.resolve(a, t.get(0), a.m.qualities.get(0));
        if (!st.url.contains("/rest/stream.view?") || !st.url.contains("id=42")) {
            throw new AssertionError("stream url " + st.url);
        }
        a.cred = "bob:x";
        try {
            ad.search(a, "sub", 10);
            throw new AssertionError("wrong login accepted");
        } catch (AddonError e) {
            eq(e.kind, AddonError.Kind.AUTH, "wrong password");
        }
        s.stop(0);
        System.out.println("SUBSONIC TESTS PASSED");
    }
}
