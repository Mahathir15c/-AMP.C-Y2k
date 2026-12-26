package com.aura.player;

/** Desktop test stub: the real registry reads the app version from Android. */
public class AdapterRegistry {
    static AddonAdapter byId(String id) { return id.equals("ampc-js") || id.equals("ampc-http") ? new JsAdapter() : null; }
    static int appCode() { return 1000; }
}
