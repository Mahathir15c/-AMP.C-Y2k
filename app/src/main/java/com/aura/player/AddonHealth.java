package com.aura.player;

import java.util.HashMap;
import java.util.Map;

/** 13.6: an add-on that fails three times in a row is left out of searches for five minutes, so one broken server cannot slow every search. */
final class AddonHealth {
    private static final Map<String, int[]> FAILS = new HashMap<>();
    private static final Map<String, Long> PAUSED = new HashMap<>();

    private AddonHealth() {
    }

    static synchronized boolean usable(String base) {
        Long until = PAUSED.get(base);
        if (until != null && until > System.currentTimeMillis()) {
            return false;
        }
        PAUSED.remove(base);
        return true;
    }

    static synchronized void ok(String base) {
        FAILS.remove(base);
        PAUSED.remove(base);
    }

    static synchronized void fail(String base, AddonError.Kind kind) {
        if (kind == AddonError.Kind.AUTH || kind == AddonError.Kind.INCOMPATIBLE || kind == AddonError.Kind.PERMISSION) {
            return;   // these need the user, waiting does not help
        }
        int[] n = FAILS.get(base);
        if (n == null) {
            n = new int[1];
            FAILS.put(base, n);
        }
        if (++n[0] >= 3) {
            PAUSED.put(base, System.currentTimeMillis() + 5 * 60 * 1000L);
            n[0] = 0;
        }
    }
}
