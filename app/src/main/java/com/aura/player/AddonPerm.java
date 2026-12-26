package com.aura.player;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * 13.6: what an add-on is allowed to do. It may call its own address, and stream audio only from its own host or from hosts
 * it declared in "permissions.hosts" (shown to the user before saving). A public add-on can never point AMP.C at the
 * user's private network.
 */
final class AddonPerm {
    private AddonPerm() {
    }

    private static boolean match(String pattern, String host) {
        if (pattern.equals("*")) {
            return true;
        }
        if (pattern.startsWith("*.")) {
            String root = pattern.substring(2);
            return host.equals(root) || host.endsWith("." + root);
        }
        return host.equals(pattern);
    }

    static void checkStream(AddonStore.Addon a, String url) throws AddonError {
        String host, baseHost;
        try {
            host = new URI(url).getHost();
            baseHost = new URI(a.base).getHost();
        } catch (Exception e) {
            throw new AddonError(AddonError.Kind.PROTOCOL, "The add-on gave an invalid audio address");
        }
        if (baseHost == null && a.m.protocol.equals("ampc-js")) {
            baseHost = "";   // a bundled extension has no server of its own: only its declared hosts count
        }
        if (host == null || baseHost == null) {
            throw new AddonError(AddonError.Kind.PROTOCOL, "The add-on gave an invalid audio address");
        }
        host = host.toLowerCase();
        baseHost = baseHost.toLowerCase();
        if (AddonJson.privateHost(host) && !AddonJson.privateHost(baseHost)) {
            throw new AddonError(AddonError.Kind.PERMISSION, "Blocked: a public add-on tried to stream from a private-network address");
        }
        if (baseHost.length() > 0 && host.equals(baseHost)) {
            return;
        }
        for (String p : a.m.hosts) {
            if (match(p, host)) {
                return;
            }
        }
        throw new AddonError(AddonError.Kind.PERMISSION, "Blocked: " + a.m.name + " tried to stream from " + host + ", which it did not declare");
    }

    /** Plain-words list of what the add-on will be allowed to do, for the screen shown before saving. */
    static List<String> describe(AddonJson.Manifest m, String base) {
        List<String> l = new ArrayList<>();
        String host = "";
        try {
            host = new URI(base).getHost();
        } catch (Exception ignored) {
        }
        if (m.protocol.equals("ampc-js")) {
            return JsPerm.describe(m, base);
        }
        l.add("Talks to " + host);
        l.add(m.hosts.isEmpty() ? "Streams audio only from " + host : "Streams audio from " + host + " and " + join(m.hosts));
        l.add(m.auth.type.equals("none") ? "No sign-in" : "Stores a sign-in (" + m.auth.type + ") encrypted on this phone"
                + (m.auth.stream ? " and sends it with the audio request" : ""));
        l.add("Cannot read your library, files or other apps");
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
