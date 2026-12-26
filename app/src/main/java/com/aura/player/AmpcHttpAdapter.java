package com.aura.player;

import java.util.HashMap;
import java.util.List;
import org.json.JSONObject;

/** 13.6: the AMP.C Add-on API (see addon-sdk/ADDON_API.md): a small HTTPS + JSON service. This was the only protocol in 13.0. */
final class AmpcHttpAdapter extends AddonAdapter {
    @Override
    String id() {
        return "ampc-http";
    }

    @Override
    String label() {
        return "AMP.C Add-on API";
    }

    @Override
    JSONObject detect(String base) throws Exception {
        JSONObject j;
        try {
            j = AddonNet.get(base + "/manifest.json", new HashMap<String, String>());
        } catch (AddonError e) {
            if (e.kind == AddonError.Kind.NOT_FOUND || e.kind == AddonError.Kind.PROTOCOL) {
                return null;
            }
            throw e;
        }
        if (j.optInt("api", 0) != AddonJson.API) {
            return null;
        }
        String p = j.optString("protocol", "ampc-http").toLowerCase();
        return p.equals("ampc-http") || p.startsWith("ampc-http/") ? j : null;
    }

    @Override
    List<AddonJson.Track> search(AddonStore.Addon a, String q, int limit) throws Exception {
        return AddonJson.tracks(AddonNet.get(a.base + "/search?q=" + AddonNet.enc(q) + "&limit=" + limit, a.headers()));
    }

    @Override
    AddonJson.Stream resolve(AddonStore.Addon a, AddonJson.Track t, AddonJson.Quality q) throws Exception {
        return AddonJson.stream(AddonNet.get(a.base + "/stream/" + AddonNet.enc(t.id) + "?quality=" + AddonNet.enc(q == null ? "default" : q.id), a.headers()));
    }

    @Override
    List<AddonJson.Playlist> playlists(AddonStore.Addon a) throws Exception {
        return AddonJson.playlists(AddonNet.get(a.base + "/playlists", a.headers()));
    }

    @Override
    List<AddonJson.Track> playlistTracks(AddonStore.Addon a, String id) throws Exception {
        return AddonJson.tracks(AddonNet.get(a.base + "/playlists/" + AddonNet.enc(id), a.headers()));
    }
}
