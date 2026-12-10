package com.aura.player;

import java.util.Locale;

/**
 * 10.4: quality badge shown on the Now Playing cover ("CD 16/44.1", "24-BIT 24/48", "HI-RES 24/96", "MP3 LOSSY", "DSD64" ...).
 * Pure logic (no Android classes). Rules, first match wins:
 * DSD > DXD (352.8 kHz and up) > lossy codec > lossless with known bit depth > lossless with unknown depth.
 * A lossless file whose bit depth cannot be read is never called "CD": it gets the neutral "LOSSLESS" tag.
 */
final class Qual {
    private Qual() {
    }

    static final int NONE = 0, LOSSY = 1, LOSSLESS = 2, CD = 3, BIT24 = 4, HIRES = 5, DSD = 6;

    static final class Tag {
        final String text;
        final int kind;

        Tag(String text, int kind) {
            this.text = text;
            this.kind = kind;
        }
    }

    static final Tag EMPTY = new Tag("", NONE);

    /** "MPEG" -> "MP3", "MP4A-LATM" -> "AAC" ... Returns null when the codec is lossless / unknown. */
    static String lossyName(String src) {
        String s = src == null ? "" : src.toUpperCase(Locale.ROOT);
        if (s.equals("MPEG") || s.contains("MP3") || s.equals("MPEG-L2")) {
            return s.equals("MPEG-L2") ? "MP2" : "MP3";
        }
        if (s.contains("MP4A") || s.equals("AAC") || s.contains("AAC")) {
            return "AAC";
        }
        if (s.contains("VORBIS")) {
            return "OGG";
        }
        if (s.contains("OPUS")) {
            return "OPUS";
        }
        if (s.contains("AMR") || s.contains("3GPP")) {
            return "AMR";
        }
        if (s.contains("WMA") || s.contains("X-MS")) {
            return "WMA";
        }
        if (s.contains("AC3") || s.contains("EAC3") || s.contains("AC-3")) {
            return "AC3";
        }
        return null;
    }

    static String rate(int hz) {
        if (hz % 1000 == 0) {
            return String.valueOf(hz / 1000);
        }
        String t = String.format(Locale.US, "%.1f", hz / 1000.0);
        return t.endsWith(".0") ? t.substring(0, t.length() - 2) : t;
    }

    /**
     * @param src  codec name as Engine.Dec.src (upper-case MIME subtype, e.g. "FLAC", "MPEG", "RAW")
     * @param hz   sample rate of the file
     * @param bits declared bit depth of the file (0 = unknown)
     */
    static Tag of(String src, int hz, int bits) {
        String lossy = lossyName(src);
        if (lossy != null) {
            return new Tag(lossy + " LOSSY", LOSSY);
        }
        if (hz <= 0) {
            return EMPTY;
        }
        if (bits <= 0) {
            return new Tag("LOSSLESS " + rate(hz) + "k", LOSSLESS);
        }
        if (hz >= 352800) {
            return new Tag("DXD " + bits + "/" + rate(hz), HIRES);
        }
        if (bits >= 24 && hz > 48000) {
            return new Tag("HI-RES " + bits + "/" + rate(hz), HIRES);
        }
        if (bits >= 24) {
            return new Tag(bits + "-BIT " + bits + "/" + rate(hz), BIT24);
        }
        if (bits == 16 && hz >= 44100 && hz <= 48000) {
            return new Tag("CD " + bits + "/" + rate(hz), CD);
        }
        if (bits == 16 && hz > 48000) {
            return new Tag("HI-RES 16/" + rate(hz), HIRES);
        }
        return new Tag("LOSSLESS " + bits + "/" + rate(hz), LOSSLESS);
    }

    static Tag dsd(int dsdRate) {
        // dsdRate = bit rate of one channel (2 822 400 = DSD64)
        int mult = Math.max(1, Math.round(dsdRate / 2822400f));
        return new Tag("DSD" + (64 * mult), DSD);
    }
}
