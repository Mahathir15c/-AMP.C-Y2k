package com.aura.player;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import java.util.ArrayList;
import java.util.List;

/**
 * 13.6: automatic discovery of add-ons that are installed on this phone as their own apps. A companion app declares a
 * service for the action {@code com.aura.player.ADDON} with meta-data {@code ampc.addon.url} (the address of the
 * add-on it serves, usually http://127.0.0.1:PORT). AMP.C only lists them; the user still confirms each one.
 */
final class AddonDiscovery {
    static final String ACTION = "com.aura.player.ADDON";

    static final class Found {
        String label = "", url = "", pkg = "";
    }

    private AddonDiscovery() {
    }

    static List<Found> scan() {
        List<Found> l = new ArrayList<>();
        try {
            PackageManager pm = Main.I.getPackageManager();
            for (ResolveInfo r : pm.queryIntentServices(new Intent(ACTION), PackageManager.GET_META_DATA)) {
                Bundle md = r.serviceInfo.metaData;
                String url = md == null ? "" : md.getString("ampc.addon.url", "");
                if (url.length() == 0) {
                    continue;
                }
                try {
                    url = AddonJson.base(url);
                } catch (Exception e) {
                    continue;
                }
                if (AddonStore.find(url) != null) {
                    continue;
                }
                Found f = new Found();
                f.url = url;
                f.pkg = r.serviceInfo.packageName;
                CharSequence n = r.loadLabel(pm);
                f.label = n == null ? f.pkg : n.toString();
                l.add(f);
            }
        } catch (Throwable ignored) {
        }
        return l;
    }
}
