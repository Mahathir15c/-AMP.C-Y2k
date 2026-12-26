package com.aura.player;

import android.content.pm.PackageInfo;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/**
 * 13.6: the list of protocol adapters and the compatibility check. To add a protocol: write an {@link AddonAdapter} and
 * add one line to ADAPTERS. Everything else (search, playback, permissions, repositories) works for it unchanged.
 */
final class AdapterRegistry {
    static final AddonAdapter[] ADAPTERS = {new AmpcHttpAdapter(), new JsAdapter(), new SubsonicAdapter(), new YtQuickAdapter()};

    private AdapterRegistry() {
    }

    static AddonAdapter byId(String id) {
        for (AddonAdapter a : ADAPTERS) {
            if (a.id().equals(id)) {
                return a;
            }
        }
        return null;
    }

    static String protocols() {
        StringBuilder b = new StringBuilder();
        for (AddonAdapter a : ADAPTERS) {
            b.append(b.length() > 0 ? ", " : "").append(a.id());
        }
        return b.toString();
    }

    static long appCode() {
        try {
            PackageInfo i = Main.I.getPackageManager().getPackageInfo(Main.I.getPackageName(), 0);
            return i.getLongVersionCode();
        } catch (Throwable e) {
            return Long.MAX_VALUE;
        }
    }

    /** Null when this AMP.C can run the add-on, otherwise the reason it cannot. */
    static String compat(AddonJson.Manifest m) {
        if (m.unsupported != null && m.unsupported.length() > 0) {
            return m.unsupported;
        }
        if (byId(m.protocol) == null) {
            return "Needs the \"" + m.protocol + "\" adapter, which this AMP.C does not include (it has: " + protocols() + ")";
        }
        if (m.minApp > appCode()) {
            return "Needs a newer AMP.C (version code " + m.minApp + " or higher)";
        }
        return null;
    }

    static final class Found {
        AddonAdapter adapter;
        JSONObject json;
        AddonJson.Manifest m;
    }

    /** Asks every adapter whether it speaks to this address. */
    static Found detect(String base) throws Exception {
        AddonError network = null;
        for (AddonAdapter a : ADAPTERS) {
            if (JsPackage.accepts(base) != (a instanceof JsAdapter)) {
                continue;   // bundled and single-file extensions have no HTTP manifest to probe
            }
            try {
                JSONObject j = a.detect(base);
                if (j != null) {
                    Found f = new Found();
                    f.adapter = a;
                    f.json = j;
                    f.m = AddonJson.manifest(j);
                    if (!f.m.protocol.equals(a.id())) {
                        f.m.protocol = a.id();
                    }
                    return f;
                }
            } catch (AddonError e) {
                if (network == null) {
                    network = e;
                }
            }
        }
        if (network != null) {
            throw network;
        }
        throw new AddonError(AddonError.Kind.INCOMPATIBLE, "No installed adapter recognises this address. AMP.C understands: " + protocols());
    }

    static List<String> list() {
        List<String> l = new ArrayList<>();
        for (AddonAdapter a : ADAPTERS) {
            l.add(a.label() + " (" + a.id() + ")");
        }
        return l;
    }
}
