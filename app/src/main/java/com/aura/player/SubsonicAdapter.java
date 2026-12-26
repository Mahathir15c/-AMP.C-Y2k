package com.aura.player;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 13.6: Subsonic / OpenSubsonic servers (Navidrome, Airsonic, Gonic, ...). A second protocol, to show that the host does
 * not assume every add-on works like the AMP.C Add-on API. It serves the user's own library from their own server.
 * Sign-in is the user's Subsonic username and password (salted token, the password itself is never sent).
 */
final class SubsonicAdapter extends AddonAdapter {
    private static final String V = "1.16.1";

    @Override
    String id() {
        return "subsonic";
    }

    @Override
    String label() {
        return "Subsonic / OpenSubsonic";
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) {
            s.append(String.format("%02x", x));
        }
        return s.toString();
    }

    private static String auth(AddonStore.Addon a) throws Exception {
        String cred = a.credential();
        int i = cred.indexOf(':');
        if (i < 0) {
            throw new AddonError(AddonError.Kind.AUTH, "Sign in with your Subsonic username and password");
        }
        byte[] r = new byte[6];
        new SecureRandom().nextBytes(r);
        String salt = hex(r);
        String token = hex(MessageDigest.getInstance("MD5").digest((cred.substring(i + 1) + salt).getBytes("UTF-8")));
        return "u=" + AddonNet.enc(cred.substring(0, i)) + "&t=" + token + "&s=" + salt + "&v=" + V + "&c=AMP.C&f=json";
    }

    private static JSONObject call(AddonStore.Addon a, String method, String extra) throws Exception {
        JSONObject j = AddonNet.get(a.base + "/rest/" + method + ".view?" + auth(a) + extra, new HashMap<String, String>());
        return unwrap(j);
    }

    private static JSONObject unwrap(JSONObject j) throws Exception {
        JSONObject r = j.optJSONObject("subsonic-response");
        if (r == null) {
            throw new AddonError(AddonError.Kind.PROTOCOL, "This is not a Subsonic server");
        }
        if (!"ok".equals(r.optString("status"))) {
            JSONObject e = r.optJSONObject("error");
            int code = e == null ? 0 : e.optInt("code", 0);
            String msg = e == null ? "error" : e.optString("message", "error");
            if (code == 40 || code == 41 || code == 44) {
                throw new AddonError(AddonError.Kind.AUTH, "Wrong username or password");
            }
            if (code == 70) {
                throw new AddonError(AddonError.Kind.NOT_FOUND, "Not found");
            }
            throw new AddonError(AddonError.Kind.PROTOCOL, "The server says: " + msg);
        }
        return r;
    }

    @Override
    JSONObject detect(String base) throws Exception {
        JSONObject j;
        try {
            j = AddonNet.get(base + "/rest/ping.view?v=" + V + "&c=AMP.C&f=json", new HashMap<String, String>());
        } catch (AddonError e) {
            if (e.kind == AddonError.Kind.NOT_FOUND || e.kind == AddonError.Kind.PROTOCOL || e.kind == AddonError.Kind.AUTH) {
                return null;
            }
            throw e;
        }
        if (j.optJSONObject("subsonic-response") == null) {
            return null;
        }
        String host = java.net.URI.create(base).getHost();
        return new JSONObject()
                .put("api", 1).put("protocol", "subsonic")
                .put("id", "subsonic." + host.replaceAll("[^A-Za-z0-9.-]", "-"))
                .put("name", "Subsonic · " + host).put("version", V)
                .put("description", "A Subsonic-compatible server (Navidrome, Airsonic, Gonic...): your own library.")
                .put("capabilities", new JSONArray().put("search").put("stream").put("playlists").put("artwork"))
                .put("qualities", new JSONArray()
                        .put(new JSONObject().put("id", "original").put("label", "Original"))
                        .put(new JSONObject().put("id", "mp3_320").put("label", "MP3 320k").put("format", "mp3").put("bitrate", 320))
                        .put(new JSONObject().put("id", "mp3_192").put("label", "MP3 192k").put("format", "mp3").put("bitrate", 192)))
                .put("auth", new JSONObject().put("type", "basic").put("label", "Username"));
    }

    private static AddonJson.Track song(AddonStore.Addon a, JSONObject x) {
        AddonJson.Track t = new AddonJson.Track();
        t.id = x.optString("id", "");
        t.title = x.optString("title", "");
        if (t.id.length() == 0 || t.title.length() == 0) {
            return null;
        }
        t.artists = x.optString("artist", "");
        t.album = x.optString("album", "");
        t.duration = Math.max(0, x.optInt("duration", 0));
        String cover = x.optString("coverArt", "");
        if (cover.length() > 0) {
            try {
                t.artwork = a.base + "/rest/getCoverArt.view?" + auth(a) + "&size=600&id=" + AddonNet.enc(cover);
            } catch (Exception ignored) {
            }
        }
        return t;
    }

    private static List<AddonJson.Track> songs(AddonStore.Addon a, JSONArray arr, int limit) {
        List<AddonJson.Track> l = new ArrayList<>();
        for (int i = 0; arr != null && i < arr.length() && l.size() < limit; i++) {
            JSONObject o = arr.optJSONObject(i);
            AddonJson.Track t = o == null ? null : song(a, o);
            if (t != null) {
                l.add(t);
            }
        }
        return l;
    }

    @Override
    List<AddonJson.Track> search(AddonStore.Addon a, String q, int limit) throws Exception {
        JSONObject r = call(a, "search3", "&query=" + AddonNet.enc(q) + "&songCount=" + limit + "&artistCount=0&albumCount=0");
        JSONObject sr = r.optJSONObject("searchResult3");
        return songs(a, sr == null ? null : sr.optJSONArray("song"), limit);
    }

    @Override
    AddonJson.Stream resolve(AddonStore.Addon a, AddonJson.Track t, AddonJson.Quality q) throws Exception {
        AddonJson.Stream s = new AddonJson.Stream();
        String id = q == null ? "original" : q.id;
        String extra = "&id=" + AddonNet.enc(t.id);
        if (id.startsWith("mp3_")) {
            extra += "&format=mp3&maxBitRate=" + id.substring(4);
            s.format = "mp3";
            s.bitrate = q.bitrate;
        } else {
            extra += "&format=raw";
        }
        s.url = a.base + "/rest/stream.view?" + auth(a) + extra;
        return s;
    }

    @Override
    List<AddonJson.Playlist> playlists(AddonStore.Addon a) throws Exception {
        JSONObject r = call(a, "getPlaylists", "");
        JSONObject p = r.optJSONObject("playlists");
        JSONArray arr = p == null ? null : p.optJSONArray("playlist");
        List<AddonJson.Playlist> l = new ArrayList<>();
        for (int i = 0; arr != null && i < arr.length() && l.size() < 100; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && o.optString("id", "").length() > 0) {
                AddonJson.Playlist x = new AddonJson.Playlist();
                x.id = o.optString("id");
                x.title = o.optString("name", x.id);
                x.count = o.optInt("songCount", 0);
                l.add(x);
            }
        }
        return l;
    }

    @Override
    List<AddonJson.Track> playlistTracks(AddonStore.Addon a, String id) throws Exception {
        JSONObject r = call(a, "getPlaylist", "&id=" + AddonNet.enc(id));
        JSONObject p = r.optJSONObject("playlist");
        return songs(a, p == null ? null : p.optJSONArray("entry"), 200);
    }
}
