package com.aura.player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** 12.7: reads TIDAL's JSON:API answers. No Android types, so it is desktop-tested. */
final class TidalJson {
    static final class Item {
        final String id, title, sub;

        Item(String id, String title, String sub) {
            this.id = id;
            this.title = title;
            this.sub = sub;
        }
    }

    private static Map<String, JSONObject> included(JSONObject doc) {
        Map<String, JSONObject> m = new HashMap<>();
        JSONArray a = doc.optJSONArray("included");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) {
                m.put(o.optString("type") + ":" + o.optString("id"), o);
            }
        }
        return m;
    }

    private static JSONArray rel(JSONObject resource, String name) {
        JSONObject r = resource == null ? null : resource.optJSONObject("relationships");
        r = r == null ? null : r.optJSONObject(name);
        return r == null ? null : r.optJSONArray("data");
    }

    private static Item track(String id, Map<String, JSONObject> inc) {
        JSONObject t = inc.get("tracks:" + id);
        if (t == null) {
            return null;
        }
        JSONObject at = t.optJSONObject("attributes");
        String title = at == null ? "" : at.optString("title");
        String version = at == null || at.isNull("version") ? "" : at.optString("version");
        StringBuilder artists = new StringBuilder();
        JSONArray a = rel(t, "artists");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject ar = inc.get("artists:" + a.optJSONObject(i).optString("id"));
            JSONObject x = ar == null ? null : ar.optJSONObject("attributes");
            if (x != null) {
                artists.append(artists.length() > 0 ? ", " : "").append(x.optString("name"));
            }
        }
        return new Item(id, version.length() > 0 ? title + " (" + version + ")" : title, artists.toString());
    }

    private static List<Item> tracks(JSONArray ids, Map<String, JSONObject> inc) {
        List<Item> l = new ArrayList<>();
        for (int i = 0; ids != null && i < ids.length(); i++) {
            JSONObject o = ids.optJSONObject(i);
            if (o != null && "tracks".equals(o.optString("type"))) {
                Item t = track(o.optString("id"), inc);
                if (t != null) {
                    l.add(t);
                }
            }
        }
        return l;
    }

    /** GET /searchResults?filter[query]=..: the order comes from the result's tracks relationship. */
    static List<Item> search(JSONObject doc) {
        JSONObject first = doc.optJSONObject("data");
        if (first == null && doc.optJSONArray("data") != null) {
            first = doc.optJSONArray("data").optJSONObject(0);
        }
        return tracks(rel(first, "tracks"), included(doc));
    }

    /** GET /playlists/{id}/relationships/items?include=items.artists */
    static List<Item> playlistItems(JSONObject doc) {
        return tracks(doc.optJSONArray("data"), included(doc));
    }

    static List<Item> playlists(JSONObject doc) {
        List<Item> l = new ArrayList<>();
        JSONArray a = doc.optJSONArray("data");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i), at = o == null ? null : o.optJSONObject("attributes");
            if (at != null) {
                int n = at.optInt("numberOfItems", -1);
                l.add(new Item(o.optString("id"), at.optString("name"), n < 0 ? "Playlist" : n + " tracks"));
            }
        }
        return l;
    }

    static String next(JSONObject doc) {
        JSONObject l = doc.optJSONObject("links");
        return l == null || l.isNull("next") ? "" : l.optString("next");
    }
}
