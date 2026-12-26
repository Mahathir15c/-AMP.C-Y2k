package com.aura.player;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.view.View;
import android.widget.LinearLayout;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.KeyStore;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** 12.6: TIDAL account sign-in on TIDAL's own page. AMP.C never sees the password. Login only: no streaming. */
final class Tidal {
    /** Shown on the account page while a request runs or after it failed. */
    static volatile String status = "";

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("tidal", 0);
    }

    static boolean loggedIn(Context c) {
        return sp(c).contains("token");
    }

    static void login(Context c) {
        try {
            String verifier = TidalPkce.random(), state = TidalPkce.random();
            sp(c).edit().putString("verifier", verifier).putString("state", state).apply();
            status = "Waiting for TIDAL in the browser";
            c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(TidalPkce.authorizeUrl(verifier, state))));
        } catch (Exception e) {
            status = "Could not open the TIDAL login page";
        }
    }

    static void logout(Context c) {
        sp(c).edit().clear().apply();
        status = "Logged out";
    }

    /** Handles ampc://tidal/callback. Only an answer to the request started above is accepted. */
    static void finish(final Context c, Uri u) {
        final String state = sp(c).getString("state", null), verifier = sp(c).getString("verifier", null);
        if (u == null || state == null || verifier == null || !state.equals(u.getQueryParameter("state"))) {
            status = "Login answer did not match. Try again";
            return;
        }
        final String code = u.getQueryParameter("code");
        sp(c).edit().remove("state").remove("verifier").apply();
        if (code == null) {
            status = "Login was cancelled or refused";
            return;
        }
        status = "Signing in...";
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject t = new JSONObject(http("https://auth.tidal.com/v1/oauth2/token", null,
                            "grant_type=authorization_code&client_id=" + TidalPkce.enc(TidalPkce.CLIENT_ID)
                                    + "&code=" + TidalPkce.enc(code) + "&redirect_uri=" + TidalPkce.enc(TidalPkce.REDIRECT)
                                    + "&code_verifier=" + TidalPkce.enc(verifier)));
                    String access = t.getString("access_token");
                    store(c, t);
                    status = "";
                    profile(c, access);
                } catch (Exception e) {
                    status = "Login failed: " + e.getMessage();
                }
            }
        }, "aura-tidal").start();
    }

    /** Name and country of the signed-in account; a failure here does not undo the login. */
    private static void profile(Context c, String access) {
        try {
            JSONObject a = new JSONObject(http("https://openapi.tidal.com/v2/users/me", access, null))
                    .getJSONObject("data").getJSONObject("attributes");
            sp(c).edit().putString("name", a.optString("username", a.optString("email", "")))
                    .putString("country", a.optString("country", "")).apply();
        } catch (Exception e) {
            status = "Signed in, but the profile could not be read";
        }
    }

    static String name(Context c) {
        return sp(c).getString("name", "");
    }

    static String country(Context c) {
        return sp(c).getString("country", "");
    }

    private static void store(Context c, JSONObject t) throws Exception {
        SharedPreferences.Editor ed = sp(c).edit().putString("token", seal(t.getString("access_token")))
                .putLong("expires", System.currentTimeMillis() + t.optLong("expires_in", 3600) * 1000);
        if (t.has("refresh_token")) {
            ed.putString("refresh", seal(t.getString("refresh_token")));
        }
        ed.apply();
    }

    /** A valid access token, refreshed when it is about to run out. Call off the UI thread. */
    private static synchronized String access(Context c, boolean force) throws Exception {
        if (force || System.currentTimeMillis() > sp(c).getLong("expires", 0) - 60000) {
            String r = sp(c).getString("refresh", null);
            if (r == null) {
                throw new Exception("Session ended. Log out and log in again");
            }
            store(c, new JSONObject(http("https://auth.tidal.com/v1/oauth2/token", null,
                    "grant_type=refresh_token&client_id=" + TidalPkce.enc(TidalPkce.CLIENT_ID)
                            + "&refresh_token=" + TidalPkce.enc(open(r)))));
        }
        return open(sp(c).getString("token", ""));
    }

    /** Signed request to the TIDAL API; path starts with "/". A null body means GET. */
    static JSONObject api(Context c, String path, String body) throws Exception {
        String url = "https://openapi.tidal.com/v2" + path, answer;
        try {
            answer = send(url, access(c, false), body, "application/vnd.api+json");
        } catch (Unauthorized e) {
            answer = send(url, access(c, true), body, "application/vnd.api+json");
        }
        return answer.trim().length() == 0 ? new JSONObject() : new JSONObject(answer);
    }

    private static final class Unauthorized extends Exception {
        Unauthorized() {
            super("Session ended. Log out and log in again");
        }
    }

    private static String http(String url, String bearer, String form) throws Exception {
        return send(url, bearer, form, "application/x-www-form-urlencoded");
    }

    private static String send(String url, String bearer, String form, String type) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(15000);
            h.setReadTimeout(15000);
            h.setInstanceFollowRedirects(false);
            h.setRequestProperty("Accept", bearer == null ? "application/json" : "application/vnd.api+json");
            if (bearer != null) {
                h.setRequestProperty("Authorization", "Bearer " + bearer);
            }
            if (form != null) {
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", type);
                try (OutputStream o = h.getOutputStream()) {
                    o.write(form.getBytes("UTF-8"));
                }
            }
            int code = h.getResponseCode();
            if (code == 401 && bearer != null) {
                throw new Unauthorized();
            }
            if (code == 403) {
                throw new Exception("TIDAL refused this (403). Log out, log in again and allow the permissions");
            }
            if (code == 429) {
                throw new Exception("Too many requests. Wait a moment");
            }
            if (code < 200 || code > 299) {
                throw new Exception("TIDAL answered " + code);
            }
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = code == 204 ? null : h.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while (in != null && (n = in.read(buf)) > 0 && b.size() < 1 << 20) {
                    b.write(buf, 0, n);
                }
            }
            return b.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }

    /** Tokens are stored encrypted with a key that never leaves this phone's Keystore. */
    static String seal(String s) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey key = (SecretKey) ks.getKey("ampc_tidal", null);
        if (key == null) {
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder("ampc_tidal", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            key = g.generateKey();
        }
        Cipher x = Cipher.getInstance("AES/GCM/NoPadding");
        x.init(Cipher.ENCRYPT_MODE, key);
        Base64.Encoder b = Base64.getEncoder();
        return b.encodeToString(x.getIV()) + ":" + b.encodeToString(x.doFinal(s.getBytes("UTF-8")));
    }

    static String open(String sealed) throws Exception {
        String[] p = sealed.split(":", 2);
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        Cipher x = Cipher.getInstance("AES/GCM/NoPadding");
        x.init(Cipher.DECRYPT_MODE, (SecretKey) ks.getKey("ampc_tidal", null),
                new GCMParameterSpec(128, Base64.getDecoder().decode(p[0])));
        return new String(x.doFinal(Base64.getDecoder().decode(p[1])), "UTF-8");
    }

    static View screen() {
        final Main m = Main.I;
        final LinearLayout body = Lab.body();
        final String[] shown = {null};
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                String s = loggedIn(m) + "|" + status + "|" + name(m) + country(m);
                if (s.equals(shown[0])) {
                    return;
                }
                shown[0] = s;
                body.removeAllViews();
                View button = Y.rowNav(loggedIn(m) ? "Log out" : "Log in with TIDAL",
                        loggedIn(m) ? "Removes the sign-in from this phone" : "Opens TIDAL’s own login page in your browser",
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                if (loggedIn(m)) {
                                    logout(m);
                                } else {
                                    login(m);
                                }
                            }
                        });
                Lab.card(body, "ACCOUNT",
                        Y.rowInfo("Status", loggedIn(m) ? "Signed in" : "Not signed in"),
                        Y.rowInfo("Name", name(m).length() > 0 ? name(m) : "-"),
                        Y.rowInfo("Country", country(m).length() > 0 ? country(m) : "-"),
                        button,
                        Lab.note((status.length() > 0 ? status + ".\n" : "")
                                + "Search and playlists are in the Stream tab. Songs play in the TIDAL app."));
            }
        };
        refresh.run();
        return Lab.page("TIDAL ACCOUNT", body, 1000, refresh);
    }
}
