package com.aura.player;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 13.5: lyrics for streamed songs, from LRCLIB (lrclib.net, a free community lyrics database). Synced lyrics are used
 * when they exist, plain lyrics otherwise. Only the song title, artist and length are sent. Runs on a background thread.
 */
final class Lrclib {
    private Lrclib() {
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    private static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(8000);
        h.setRequestProperty("User-Agent", "AMP.C (Android music player)");
        if (h.getResponseCode() != 200) {
            return null;
        }
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (InputStream in = h.getInputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && b.size() < (2 << 20)) {
                b.write(buf, 0, n);
            }
        }
        return b.toString("UTF-8");
    }

    /** "Song (feat. X)" -> "Song"; the featured artists make the database miss. */
    static String cleanTitle(String t) {
        String s = t == null ? "" : t;
        s = s.replaceAll("\\s*[\\(\\[](feat|ft|with)\\.?[^\\)\\]]*[\\)\\]]", "");
        return s.trim();
    }

    private static String firstArtist(String a) {
        if (a == null) {
            return "";
        }
        int i = a.indexOf(',');
        return (i > 0 ? a.substring(0, i) : a).trim();
    }

    private static LyrParse.Result pick(JSONObject o) {
        if (o == null) {
            return null;
        }
        String sync = o.isNull("syncedLyrics") ? "" : o.optString("syncedLyrics");
        if (sync.trim().length() > 0) {
            return LyrParse.fromText(sync);
        }
        String plain = o.isNull("plainLyrics") ? "" : o.optString("plainLyrics");
        if (plain.trim().length() > 0) {
            return LyrParse.fromText(plain);
        }
        return null;
    }

    /** Returns the lyrics, or null when none are found or the network fails. */
    static LyrParse.Result find(String title, String artist, long durMs) {
        try {
            String t = cleanTitle(title), a = firstArtist(artist);
            if (t.length() == 0) {
                return null;
            }
            String q = "track_name=" + enc(t) + "&artist_name=" + enc(a);
            if (durMs > 0) {
                q += "&duration=" + Math.round(durMs / 1000.0);
            }
            String body = get("https://lrclib.net/api/get?" + q);
            LyrParse.Result r = body == null ? null : pick(new JSONObject(body));
            if (r != null) {
                return r;
            }
            body = get("https://lrclib.net/api/search?track_name=" + enc(t) + (a.length() > 0 ? "&artist_name=" + enc(a) : ""));
            if (body == null) {
                return null;
            }
            JSONArray arr = new JSONArray(body);
            LyrParse.Result plain = null;
            for (int i = 0; i < arr.length() && i < 10; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                double d = o.optDouble("duration", 0);
                if (durMs > 0 && d > 0 && Math.abs(d * 1000.0 - durMs) > 6000) {
                    continue;   // a different recording
                }
                LyrParse.Result x = pick(o);
                if (x != null && x.synced) {
                    return x;
                }
                if (x != null && plain == null) {
                    plain = x;
                }
            }
            return plain;
        } catch (Throwable e) {
            return null;
        }
    }
}
