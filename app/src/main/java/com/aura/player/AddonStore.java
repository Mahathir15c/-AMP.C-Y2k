package com.aura.player;

import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** 13.0: the user's saved add-ons. Credentials are kept encrypted with the Keystore (same vault as the TIDAL login). */
final class AddonStore {
    static final class Addon {
        String base = "", manifestJson = "", quality = "", cred = "";
        boolean enabled = true;
        AddonJson.Manifest m;

        String credential() {
            try {
                return cred.length() == 0 ? "" : Tidal.open(cred);
            } catch (Exception e) {
                return "";
            }
        }

        /** 14.7: YouTube add-ons (the installed YouTube Music extension and the built-in source) can be turned off, never removed. */
        boolean isYoutube() {
            String n = (m == null ? "" : m.name + " " + m.id).toLowerCase(java.util.Locale.US);
            return n.contains("youtube") || base.toLowerCase(java.util.Locale.US).contains("youtube") || base.startsWith("ytquick:");
        }

        boolean needsSignIn() {
            return !m.auth.type.equals("none");
        }

        boolean signedIn() {
            return !needsSignIn() || cred.length() > 0;
        }

        java.util.Map<String, String> headers() {
            return AddonJson.authHeaders(m.auth, credential());
        }

        AddonJson.Quality quality() {
            for (AddonJson.Quality q : m.qualities) {
                if (q.id.equals(quality)) {
                    return q;
                }
            }
            return m.qualities.isEmpty() ? null : m.qualities.get(0);
        }
    }

    private static SharedPreferences sp() {
        return Main.I.getSharedPreferences("addons", 0);
    }

    static List<Addon> all() {
        List<Addon> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp().getString("list", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Addon x = new Addon();
                x.base = o.getString("base");
                x.manifestJson = o.getString("manifest");
                x.enabled = o.optBoolean("enabled", true);
                x.quality = o.optString("quality", "");
                x.cred = o.optString("cred", "");
                x.m = AddonJson.manifest(new JSONObject(x.manifestJson));
                l.add(x);
            }
        } catch (Exception ignored) {
            // a damaged entry is skipped rather than crashing the tab
        }
        return l;
    }

    static void save(List<Addon> l) {
        try {
            JSONArray a = new JSONArray();
            for (Addon x : l) {
                a.put(new JSONObject().put("base", x.base).put("manifest", x.manifestJson).put("enabled", x.enabled)
                        .put("quality", x.quality).put("cred", x.cred));
            }
            sp().edit().putString("list", a.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    static Addon find(String base) {
        for (Addon a : all()) {
            if (a.base.equals(base)) {
                return a;
            }
        }
        return null;
    }

    static void update(Addon changed) {
        List<Addon> l = all();
        boolean found = false;
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).base.equals(changed.base)) {
                l.set(i, changed);
                found = true;
            }
        }
        if (!found) {
            l.add(changed);
        }
        save(l);
    }

    static void remove(String base) {
        List<Addon> l = all();
        Addon gone = find(base);
        if (gone != null && gone.isYoutube()) {
            return;   // 14.7: protected, only "Enabled" can be switched off
        }
        if (gone != null && gone.m.protocol.equals("ampc-js")) {
            JsStore.delete(base);   // 14.0: script, storage, settings and log go with it
        }
        for (int i = l.size() - 1; i >= 0; i--) {
            if (l.get(i).base.equals(base)) {
                l.remove(i);
            }
        }
        save(l);
    }
}
