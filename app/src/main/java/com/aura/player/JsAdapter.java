package com.aura.player;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 14.0: the "ampc-js" protocol: add-ons that are JavaScript run by AMP.C itself (see addon-sdk/JS_EXTENSIONS.md). It is an
 * ordinary adapter, so search, permissions, health, playlists, lyrics and playback reuse the add-on host unchanged. The
 * script is verified, cached on the phone (works offline) and runs only inside the JsEngine sandbox.
 */
final class JsAdapter extends AddonAdapter {
    @Override
    String id() {
        return "ampc-js";
    }

    @Override
    String label() {
        return "JavaScript extension";
    }

    @Override
    JSONObject detect(String base) throws Exception {
        JsPackage.Pkg p = JsPackage.inspect(base);
        return p == null ? null : new JSONObject(p.manifestJson);
    }

    private static JsRuntime rt(AddonStore.Addon a) throws AddonError {
        try {
            return JsStore.runtime(a);
        } catch (AddonError e) {
            throw e;
        } catch (Exception e) {
            throw new AddonError(AddonError.Kind.PROTOCOL, a.m.name + ": " + (e.getMessage() == null ? "cannot start" : e.getMessage()));
        }
    }

    /** The song as the extension sees it. */
    static JSONObject json(AddonJson.Track t) throws Exception {
        JSONArray artists = new JSONArray();
        for (String s : t.artists.split(", ")) {
            if (s.length() > 0) {
                artists.put(s);
            }
        }
        JSONObject o = new JSONObject().put("id", t.id).put("title", t.title).put("artists", artists).put("album", t.album)
                .put("duration", t.duration).put("artwork", t.artwork);
        if (t.extra.length() > 0) {
            o.put("extra", new JSONObject(t.extra));
        }
        return o;
    }

    @Override
    List<AddonJson.Track> search(AddonStore.Addon a, String q, int limit) throws Exception {
        JSONObject r = rt(a).call("search", new JSONArray().put(q).put(limit));
        return r == null ? new ArrayList<AddonJson.Track>() : AddonJson.tracks(r);
    }

    @Override
    AddonJson.Stream resolve(AddonStore.Addon a, AddonJson.Track t, AddonJson.Quality q) throws Exception {
        return resolveFrom(a, a, t, q);
    }

    /**
     * Plays {@code t}, a song that {@code origin} found, through {@code a}. When they differ (a metadata extension found it, a
     * download extension supplies the audio) the song is first looked up in {@code a} with checkAvailability(), which returns the
     * download extension's own track id and an opaque prepared context that download() must get back.
     */
    static AddonJson.Stream resolveFrom(AddonStore.Addon a, AddonStore.Addon origin, AddonJson.Track t, AddonJson.Quality q) throws Exception {
        if (a.m.format.equals("spotiflac") && a.m.caps.contains("stream")) {
            if (!a.m.file) throw new AddonError(AddonError.Kind.PERMISSION, a.m.name + " has no file permission");
            String id = t.id;
            Object prepared = null;
            JsRuntime run = rt(a);
            if (a != origin) {
                JSONObject song = json(t);
                JSONObject ex = song.optJSONObject("extra");
                if (ex == null) ex = new JSONObject();
                if (!ex.has("provider_id")) ex.put("provider_id", origin.m.id.replaceFirst("^sflx\\.", ""));
                song.put("extra", ex);
                JSONObject av = run.call("checkAvailability", new JSONArray().put(song));
                if ((av == null || !av.optBoolean("available", false)) && t.artists.contains(",")) {
                    // Spotify lists every credited artist; the download service usually knows the song under the first one
                    JSONObject first = json(t);
                    first.put("artists", t.artists.split(",")[0].trim());
                    first.put("extra", ex);
                    av = run.call("checkAvailability", new JSONArray().put(first));
                }
                if (av == null || !av.optBoolean("available", false) || av.optString("track_id", "").length() == 0)
                    throw new AddonError(AddonError.Kind.NOT_FOUND, a.m.name + " does not have this song");
                id = av.optString("track_id");
                prepared = av.opt("prepared_context");
            }
            String ext = q != null && q.format.length() > 0 ? q.format : "flac";
            if (!ext.matches("[A-Za-z0-9]{2,8}")) ext = "flac";
            String relative = JsStore.digest("SHA-256", (a.base + "|" + id + "|" + (q == null ? "" : q.id)).getBytes("UTF-8")).substring(0, 24) + "." + ext.toLowerCase(java.util.Locale.US);
            JSONObject o = new JSONObject().put("track", json(t));
            if (prepared != null && prepared != JSONObject.NULL) o.put("preparedContext", prepared);
            o.put("output_dir", JsStore.downloadRoot(a).getAbsolutePath());
            JSONObject result = run.call("download", new JSONArray().put(id).put(q == null ? "best" : q.id).put(relative).put(o));
            if (result == null) throw new AddonError(AddonError.Kind.PROTOCOL, a.m.name + " returned nothing from download()");
            if (!result.optBoolean("success", false)) {
                String why = result.optString("error_message", result.optString("error", "download failed"));
                String type = result.optString("error_type", "");
                throw new AddonError(type.equals("not_found") ? AddonError.Kind.NOT_FOUND : type.equals("rate_limit") ? AddonError.Kind.RATE
                        : type.equals("auth") ? AddonError.Kind.AUTH : AddonError.Kind.PROTOCOL, a.m.name + ": " + why);
            }
            String reported = result.optString("file_path", "");
            java.io.File audio = JsStore.downloadFile(a, reported.length() > 0 ? reported : relative);
            String detected;
            try { detected = AudioFileProbe.detect(audio); }
            catch (java.io.IOException invalid) {
                audio.delete();
                throw new AddonError(AddonError.Kind.PROTOCOL, a.m.name + " download rejected: " + invalid.getMessage());
            }
            JsStore.pruneDownloads(a, audio, 6);
            AddonJson.Stream stream = new AddonJson.Stream();
            stream.url = "file://" + audio.getAbsolutePath();
            stream.format = detected;
            int bd = result.optInt("bit_depth", q == null ? 0 : q.bitDepth), sr = result.optInt("sample_rate", q == null ? 0 : q.sampleRate);
            stream.bitDepth = bd; stream.sampleRate = sr; if (q != null) stream.bitrate = q.bitrate;
            return stream;
        }
        JSONObject r = rt(a).call("getStream", new JSONArray().put(json(t)).put(q == null ? JSONObject.NULL : q.id));
        if (r == null) throw new AddonError(AddonError.Kind.NOT_FOUND, a.m.name + " has no playable stream for this song");
        return AddonJson.stream(r);
    }

    @Override
    AddonJson.Lyrics lyrics(AddonStore.Addon a, AddonJson.Track t) throws Exception {
        if (!a.m.caps.contains("lyrics")) {
            return super.lyrics(a, t);
        }
        JSONObject r = rt(a).call("getLyrics", new JSONArray().put(json(t)));
        if (r == null) {
            return null;
        }
        AddonJson.Lyrics l = new AddonJson.Lyrics();
        l.synced = r.optString("synced", "").trim();
        l.plain = r.optString("plain", "").trim();
        return l.synced.length() + l.plain.length() == 0 ? null : l;
    }

    @Override
    List<AddonJson.Playlist> playlists(AddonStore.Addon a) throws Exception {
        JSONObject r = rt(a).call("getPlaylists", new JSONArray());
        return r == null ? new ArrayList<AddonJson.Playlist>() : AddonJson.playlists(r);
    }

    @Override
    List<AddonJson.Track> playlistTracks(AddonStore.Addon a, String id) throws Exception {
        JSONObject r = rt(a).call("getPlaylistTracks", new JSONArray().put(id));
        return r == null ? new ArrayList<AddonJson.Track>() : AddonJson.tracks(r);
    }
}
