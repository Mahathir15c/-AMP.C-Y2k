package com.aura.player;

import java.nio.file.Files;
import java.nio.file.Paths;
import org.json.JSONObject;

/** Runs the Java reader and the network layer against the reference server (args: base url, fixtures dir). */
public class AddonTest {
    static int n;

    static void eq(Object a, Object b) {
        n++;
        if (!a.equals(b)) {
            throw new AssertionError("check " + n + ": " + a + " != " + b);
        }
    }

    static void fails(String addr) {
        n++;
        try {
            AddonJson.base(addr);
        } catch (Exception e) {
            return;
        }
        throw new AssertionError("should be refused: " + addr);
    }

    public static void main(String[] a) throws Exception {
        String url = a[0];
        AddonJson.Manifest m = AddonJson.manifest(AddonNet.get(AddonJson.base(url + "/manifest.json") + "/manifest.json", new java.util.HashMap<String, String>()));
        eq(m.name, "Reference Files");
        eq(m.caps.contains("stream"), true);
        eq(m.formats.get(0), "flac");
        eq(m.auth.type, "none");
        eq(m.qualities.get(0).describe(), "Original file · FLAC");
        java.util.List<AddonJson.Track> t = AddonJson.tracks(AddonNet.get(url + "/search?q=first&limit=5", new java.util.HashMap<String, String>()));
        eq(t.size(), 1);
        eq(t.get(0).title, "First Song");
        eq(t.get(0).artists, "Test Artist");
        AddonJson.Stream s = AddonJson.stream(AddonNet.get(url + "/stream/" + t.get(0).id + "?quality=original", new java.util.HashMap<String, String>()));
        eq(s.format, "flac");
        // addresses
        eq(AddonJson.base("music.example.com/addon/manifest.json"), "https://music.example.com/addon");
        eq(AddonJson.base("http://192.168.1.5:8787/"), "http://192.168.1.5:8787");
        fails("http://example.com/addon");
        fails("https://user:pw@example.com");
        fails("ftp://example.com");
        // credentials
        AddonJson.Auth k = new AddonJson.Auth();
        k.type = "api_key";
        eq(AddonJson.authHeaders(k, "abc").get("X-API-Key"), "abc");
        k.type = "bearer";
        eq(AddonJson.authHeaders(k, "tok").get("Authorization"), "Bearer tok");
        k.type = "basic";
        eq(AddonJson.authHeaders(k, "u:p").get("Authorization"), "Basic dTpw");
        eq(AddonJson.authHeaders(k, "").size(), 0);
        // refusing bad manifests
        for (String bad : new String[]{"{\"api\":2,\"id\":\"x\",\"name\":\"x\",\"capabilities\":[\"search\"]}",
                "{\"api\":1,\"id\":\"\",\"name\":\"x\",\"capabilities\":[\"search\"]}",
                "{\"api\":1,\"id\":\"x\",\"name\":\"x\",\"capabilities\":[\"nonsense\"]}",
                "{\"api\":1,\"id\":\"x\",\"name\":\"x\",\"capabilities\":[\"search\"],\"auth\":{\"type\":\"oauth\"}}",
                "{\"api\":1,\"id\":\"x\",\"name\":\"x\",\"capabilities\":[\"search\"],\"auth\":{\"type\":\"api_key\",\"header\":\"A\\r\\nB\"}}"}) {
            n++;
            try {
                AddonJson.manifest(new JSONObject(bad));
                throw new AssertionError("should be refused: " + bad);
            } catch (AssertionError e) {
                throw e;
            } catch (Exception expected) {
                // ok
            }
        }
        // a keyed server answers 401 without the key and works with it
        try {
            AddonNet.get(a[1] + "/search?q=a", new java.util.HashMap<String, String>());
            throw new AssertionError("expected 401");
        } catch (AssertionError e) {
            throw e;
        } catch (Exception e) {
            eq(e.getMessage().contains("sign-in"), true);
        }
        k.type = "api_key";
        eq(AddonJson.tracks(AddonNet.get(a[1] + "/search?q=a", AddonJson.authHeaders(k, "SECRET"))).size(), 2);
        // hostile stream answer
        eq(AddonJson.stream(new JSONObject("{\"url\":\"https://a/b\",\"headers\":{\"X-A\":\"1\",\"Bad Name\":\"2\",\"X-B\":\"x\\ny\"}}")).headers.size(), 1);
        System.out.println("ADD-ON TESTS PASSED (" + n + " checks)");
    }
}
