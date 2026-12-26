package com.aura.player;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Map;
import org.json.JSONObject;

/** The only network code that talks to add-ons: GET, JSON in, 2 MB cap, 12 s limit, no cookies. 13.6: typed errors. */
final class AddonNet {
    static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    static JSONObject get(String url, Map<String, String> headers) throws Exception {
        try {
            return new JSONObject(new String(bytes(url, headers, 2 << 20), "UTF-8"));
        } catch (org.json.JSONException e) {
            throw new AddonError(AddonError.Kind.PROTOCOL, "The answer is not JSON");
        }
    }

    /** 14.0: the raw answer (used for extension scripts too), capped at {@code max} bytes. Same rules as {@link #get}. */
    static byte[] bytes(String url, Map<String, String> headers, int max) throws Exception {
        AddonJson.check(url);
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(12000);
            h.setReadTimeout(12000);
            h.setInstanceFollowRedirects(false);   // an add-on cannot bounce the app to another host unseen
            h.setRequestProperty("Accept", "application/json, text/javascript, */*;q=0.5");
            h.setRequestProperty("User-Agent", "AMP.C-addon/1");
            for (Map.Entry<String, String> e : headers.entrySet()) {
                h.setRequestProperty(e.getKey(), e.getValue());
            }
            int code;
            try {
                code = h.getResponseCode();
            } catch (IOException e) {
                throw new AddonError(AddonError.Kind.NETWORK, "Cannot reach the add-on (" + (e.getMessage() == null ? "network error" : e.getMessage()) + ")");
            }
            if (code == 401 || code == 403) {
                throw new AddonError(AddonError.Kind.AUTH, "The add-on needs a sign-in (" + code + ")");
            }
            if (code == 404) {
                throw new AddonError(AddonError.Kind.NOT_FOUND, "Not found (404)");
            }
            if (code == 429) {
                throw new AddonError(AddonError.Kind.RATE, "The add-on says: too many requests");
            }
            if (code < 200 || code > 299) {
                throw new AddonError(AddonError.Kind.NETWORK, "The add-on answered " + code);
            }
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    b.write(buf, 0, n);
                    if (b.size() > max) {
                        throw new AddonError(AddonError.Kind.PROTOCOL, "The answer is too large");
                    }
                }
            } catch (IOException e) {
                throw new AddonError(AddonError.Kind.NETWORK, "The connection broke while reading");
            }
            return b.toByteArray();
        } finally {
            h.disconnect();
        }
    }
}
