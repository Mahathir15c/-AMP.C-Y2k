package com.aura.player;

import java.util.List;
import org.json.JSONObject;

/**
 * 13.6: a protocol adapter. The add-on host (AddonHub) knows nothing about any one music service; it asks the adapter
 * that matches the add-on's protocol. To support a new protocol, write one subclass and list it in AdapterRegistry.
 * An adapter only fetches metadata and a playable address. It never decodes, downloads or stores audio, and it never
 * bypasses sign-in, DRM or licensing of the service it talks to.
 */
abstract class AddonAdapter {
    /** Protocol id, lower case, the value of "protocol" in a manifest. */
    abstract String id();

    abstract String label();

    /**
     * Recognises an address. Returns a manifest-shaped description (Add-on API 1 fields) when the address speaks this
     * protocol, or null when it does not. Throws {@link AddonError} for network problems.
     */
    abstract JSONObject detect(String base) throws Exception;

    abstract List<AddonJson.Track> search(AddonStore.Addon a, String q, int limit) throws Exception;

    /** A playable address for a track. The host checks it against the add-on's permissions before playing. */
    AddonJson.Stream resolve(AddonStore.Addon a, AddonJson.Track t, AddonJson.Quality q) throws Exception {
        throw new AddonError(AddonError.Kind.UNSUPPORTED, a.m.name + " cannot stream");
    }

    /** 14.0: lyrics the provider supplies for a track, or null when it has none for this song. */
    AddonJson.Lyrics lyrics(AddonStore.Addon a, AddonJson.Track t) throws Exception {
        throw new AddonError(AddonError.Kind.UNSUPPORTED, a.m.name + " has no lyrics");
    }

    List<AddonJson.Playlist> playlists(AddonStore.Addon a) throws Exception {
        throw new AddonError(AddonError.Kind.UNSUPPORTED, a.m.name + " has no playlists");
    }

    List<AddonJson.Track> playlistTracks(AddonStore.Addon a, String playlistId) throws Exception {
        throw new AddonError(AddonError.Kind.UNSUPPORTED, a.m.name + " has no playlists");
    }
}
