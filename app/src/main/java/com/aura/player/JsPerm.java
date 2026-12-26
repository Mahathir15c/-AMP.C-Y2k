package com.aura.player;

import java.util.ArrayList;
import java.util.List;

/** 14.0: the permission list shown before a JavaScript extension is saved or updated, and the comparison used to re-ask on an update. */
final class JsPerm {
    private JsPerm() {
    }

    static List<String> describe(AddonJson.Manifest m, String base) {
        List<String> l = new ArrayList<>();
        l.add("Runs JavaScript in a sandbox inside AMP.C: no files, no other apps, no access to your library");
        if (m.anyHost()) {
            l.add("May contact ANY website on the internet (this extension format cannot declare which). Allow only if you trust its author");
        } else if (m.hosts.isEmpty()) {
            l.add("Cannot reach the internet");
        } else {
            l.add("Contacts only: " + join(m.hosts) + ". Audio may stream only from these hosts");
        }
        l.add(m.storage ? "Keeps a small private storage on this phone (up to 200 values)" : "Keeps no data on this phone");
        if (m.file) l.add("May download audio files into AMP.C's private storage (up to 512 MB per file); cannot browse or read your other files");
        for (AddonJson.Setting s : m.config) {
            l.add("Asks you for: " + s.label + (s.secret ? " (stored encrypted)" : ""));
        }
        l.add(m.allowPrivate
                ? "May contact servers on your home or local network (it says it needs this, for example a self-hosted server). Allow only if you trust its author"
                : "Cannot read other extensions' data. Network access to your private network is blocked");
        if (m.allowPrivate) l.add("Cannot read other extensions' data");
        if (m.format.equals("musicfree")) {
            l.add("Plugin format: MusicFree. Partly supported (search, play, lyrics)");
        } else if (m.format.equals("spotiflac")) {
            l.add("Plugin format: SpotiFLAC .sflx. Metadata providers use search; download providers use the private file-download bridge and AMP.C playback.");
        }
        return l;
    }

    /** Extra permissions an update asks for compared with what the user approved, or an empty list. */
    static List<String> added(AddonJson.Manifest old, AddonJson.Manifest now) {
        List<String> l = new ArrayList<>();
        if (now.allowPrivate && !old.allowPrivate) l.add("local network access");
        for (String h : now.hosts) {
            if (!old.hosts.contains(h)) {
                l.add("new host: " + h);
            }
        }
        if (now.storage && !old.storage) l.add("storage");
        if (now.file && !old.file) l.add("private file download");
        return l;
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) {
            b.append(b.length() > 0 ? ", " : "").append(s);
        }
        return b.toString();
    }
}
