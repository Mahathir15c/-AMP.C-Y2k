package com.aura.player;

import java.util.List;

/** Desktop-test stub of NpYt (the real one needs the NewPipeExtractor library, which only the Android build has). */
final class NpYt {
    private NpYt() {
    }

    static final class Pick {
        String url, mime, ua;
        long len;
        int bitrate, sampleRate;
    }

    static List<AddonJson.Track> search(String q, int limit) throws Exception {
        throw new Exception("NewPipeExtractor is not available in the desktop tests");
    }

    static List<Pick> resolve(String videoId, String mode, boolean preferAac) throws Exception {
        throw new Exception("NewPipeExtractor is not available in the desktop tests");
    }

    static boolean probe(String url, String ua) {
        return false;
    }

    static String uaFor(String url) {
        return "";
    }
}
