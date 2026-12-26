package com.aura.player;

import java.util.ArrayList;
import java.util.Map;

/** Shared in-memory JsStore backends for desktop tests. */
final class JsTestStore {
    static JsStore.Prefs prefs(final Map<String, String> mem) {
        return new JsStore.Prefs() {
            public String get(String k) { return mem.get(k); }
            public void put(String k, String v) { mem.put(k, v); }
            public void remove(String k) { mem.remove(k); }
            public int countPrefix(String p) { int n = 0; for (String k : mem.keySet()) n += k.startsWith(p) ? 1 : 0; return n; }
            public void removePrefix(String p) { for (String k : new ArrayList<>(mem.keySet())) if (k.startsWith(p)) mem.remove(k); }
        };
    }
    static JsStore.Vault vault() {
        return new JsStore.Vault() {
            public String seal(String s) { return "sealed:" + new StringBuilder(s).reverse(); }
            public String open(String s) { return new StringBuilder(s.substring(7)).reverse().toString(); }
        };
    }
}
