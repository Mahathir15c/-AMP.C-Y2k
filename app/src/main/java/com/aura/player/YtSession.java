package com.aura.player;

import java.security.MessageDigest;
import java.util.function.Supplier;

/**
 * 14.7: the pure-Java half of the YouTube account (no Android classes, so the desktop tests can compile it).
 * {@link YtAuth} stores the sign-in and hands it over through {@link #source}; {@link YtQuickAdapter} only reads it here.
 */
final class YtSession {
    static final String ORIGIN = "https://music.youtube.com";
    /** Set once by Main on start-up; returns the saved YouTube session cookie or "". Null in desktop tests. */
    static volatile Supplier<String> source;

    private YtSession() {
    }

    static String cookie() {
        try {
            Supplier<String> s = source;
            String c = s == null ? "" : s.get();
            return c == null ? "" : c;
        } catch (Throwable t) {
            return "";
        }
    }

    static boolean signedIn() {
        return sapisid(cookie()) != null;
    }

    static String value(String cookie, String name) {
        for (String part : cookie.split(";")) {
            String p = part.trim();
            if (p.startsWith(name + "=")) {
                return p.substring(name.length() + 1);
            }
        }
        return null;
    }

    static String sapisid(String cookie) {
        String v = value(cookie, "SAPISID");
        return v != null ? v : value(cookie, "__Secure-3PAPISID");
    }

    /** The "Authorization: SAPISIDHASH ..." value YouTube's own web player computes from the session cookie, or null when signed out. */
    static String authorization() {
        String id = sapisid(cookie());
        if (id == null) {
            return null;
        }
        try {
            long ts = System.currentTimeMillis() / 1000L;
            byte[] d = MessageDigest.getInstance("SHA-1").digest((ts + " " + id + " " + ORIGIN).getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (byte x : d) {
                b.append(String.format("%02x", x));
            }
            return "SAPISIDHASH " + ts + "_" + b;
        } catch (Exception e) {
            return null;
        }
    }
}
