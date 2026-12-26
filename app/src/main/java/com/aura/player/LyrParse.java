package com.aura.player;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 10.5: reads lyrics that are stored INSIDE an audio file (no network, nothing bundled).
 * MP3 / ID3v2.2-2.4 (USLT, ULT, SYLT), FLAC (Vorbis comment LYRICS / UNSYNCEDLYRICS / SYNCEDLYRICS), M4A / MP4 (the (c)lyr atom).
 * Text is decoded as real Unicode (UTF-8 / UTF-16 / ISO-8859-1 with a UTF-8 check), so Bangla, Hindi (Devanagari), Urdu (Arabic script)
 * and English come out unchanged. LRC style time tags ([mm:ss.xx]) inside the text, and ID3 SYLT frames, give time-synced lyrics.
 * Pure Java (java.nio only) so it is tested on the desktop.
 */
final class LyrParse {
    private LyrParse() {
    }

    static final class Line {
        final long ms;       // -1 for unsynced lyrics
        final String text;

        Line(long ms, String text) {
            this.ms = ms;
            this.text = text;
        }
    }

    static final class Result {
        final List<Line> lines;
        final boolean synced;

        Result(List<Line> lines, boolean synced) {
            this.lines = lines;
            this.synced = synced;
        }
    }

    static final int CAP = 4 << 20;
    private static final Charset ISO = StandardCharsets.ISO_8859_1;

    // ------------------------------------------------------------------ entry
    /** @return lyrics, or null when the file has none / is a format without a reader here. Never throws for damaged files. */
    static Result read(SeekableByteChannel ch) {
        try {
            long size = ch.size();
            byte[] h = readAt(ch, 0, 10);
            if (h == null) {
                return null;
            }
            long pos = 0;
            if (h[0] == 'I' && h[1] == 'D' && h[2] == '3') {
                Result r = id3(ch, h);
                if (r != null) {
                    return r;
                }
                pos = 10 + synchsafe(h, 6) + ((h[5] & 0x10) != 0 ? 10 : 0);
            }
            byte[] m = readAt(ch, pos, 12);
            if (m == null) {
                return null;
            }
            if (m[0] == 'f' && m[1] == 'L' && m[2] == 'a' && m[3] == 'C') {
                return flac(ch, pos + 4);
            }
            if (pos == 0 && m[4] == 'f' && m[5] == 't' && m[6] == 'y' && m[7] == 'p') {
                return mp4(ch, size);
            }
        } catch (Throwable t) {
            // damaged file: no lyrics
        }
        return null;
    }

    static byte[] readAt(SeekableByteChannel ch, long pos, int n) throws IOException {
        if (n < 0 || pos < 0) {
            return null;
        }
        ch.position(pos);
        ByteBuffer b = ByteBuffer.allocate(n);
        while (b.hasRemaining()) {
            if (ch.read(b) < 0) {
                break;
            }
        }
        if (b.position() == 0 && n > 0) {
            return null;
        }
        return b.position() == n ? b.array() : Arrays.copyOf(b.array(), b.position());
    }

    static int synchsafe(byte[] b, int o) {
        return ((b[o] & 0x7F) << 21) | ((b[o + 1] & 0x7F) << 14) | ((b[o + 2] & 0x7F) << 7) | (b[o + 3] & 0x7F);
    }

    static int be32(byte[] b, int o) {
        return ((b[o] & 255) << 24) | ((b[o + 1] & 255) << 16) | ((b[o + 2] & 255) << 8) | (b[o + 3] & 255);
    }

    static int le32(byte[] b, int o) {
        return ((b[o + 3] & 255) << 24) | ((b[o + 2] & 255) << 16) | ((b[o + 1] & 255) << 8) | (b[o] & 255);
    }

    // ------------------------------------------------------------------ text decoding
    static String decode(byte[] b, int off, int len, int enc) {
        if (len <= 0) {
            return "";
        }
        String s;
        if (enc == 1) {
            if (len >= 2 && (b[off] & 255) == 0xFF && (b[off + 1] & 255) == 0xFE) {
                s = new String(b, off + 2, len - 2, StandardCharsets.UTF_16LE);
            } else if (len >= 2 && (b[off] & 255) == 0xFE && (b[off + 1] & 255) == 0xFF) {
                s = new String(b, off + 2, len - 2, StandardCharsets.UTF_16BE);
            } else {
                s = new String(b, off, len, StandardCharsets.UTF_16LE);
            }
        } else if (enc == 2) {
            s = new String(b, off, len, StandardCharsets.UTF_16BE);
        } else if (enc == 3) {
            s = new String(b, off, len, StandardCharsets.UTF_8);
        } else {
            s = utf8OrLatin1(b, off, len);
        }
        return clean(s);
    }

    /** Many Indic / Urdu taggers write UTF-8 bytes into a field that says "ISO-8859-1": use UTF-8 when the bytes are valid UTF-8. */
    static String utf8OrLatin1(byte[] b, int off, int len) {
        boolean high = false;
        for (int i = off; i < off + len; i++) {
            if ((b[i] & 0x80) != 0) {
                high = true;
                break;
            }
        }
        if (high) {
            try {
                return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b, off, len)).toString();
            } catch (CharacterCodingException e) {
                // not UTF-8
            }
        }
        return new String(b, off, len, ISO);
    }

    static String clean(String s) {
        if (s.length() > 0 && s.charAt(0) == '\uFEFF') {
            s = s.substring(1);
        }
        s = s.replace("\r\n", "\n").replace('\r', '\n');
        int e = s.length();
        while (e > 0 && (s.charAt(e - 1) == 0 || s.charAt(e - 1) == '\n' || s.charAt(e - 1) == ' ')) {
            e--;
        }
        return s.substring(0, e).replace("\u0000", "");
    }

    /** Index of the end of a string that starts at {@code from} and is terminated per encoding; returns the terminator position (or length). */
    static int termAt(byte[] f, int from, int enc) {
        if (enc == 1 || enc == 2) {
            for (int i = from; i + 1 < f.length; i += 2) {
                if (f[i] == 0 && f[i + 1] == 0) {
                    return i;
                }
            }
            return f.length;
        }
        for (int i = from; i < f.length; i++) {
            if (f[i] == 0) {
                return i;
            }
        }
        return f.length;
    }

    static int termLen(int enc) {
        return enc == 1 || enc == 2 ? 2 : 1;
    }

    static byte[] unsync(byte[] d) {
        byte[] o = new byte[d.length];
        int n = 0;
        for (int i = 0; i < d.length; i++) {
            o[n++] = d[i];
            if ((d[i] & 255) == 0xFF && i + 1 < d.length && d[i + 1] == 0) {
                i++;
            }
        }
        return Arrays.copyOf(o, n);
    }

    // ------------------------------------------------------------------ ID3v2
    static Result id3(SeekableByteChannel ch, byte[] h) throws IOException {
        int ver = h[3] & 255;
        int flags = h[5] & 255;
        int size = synchsafe(h, 6);
        if (size <= 0 || ver < 2 || ver > 4) {
            return null;
        }
        byte[] d = readAt(ch, 10, Math.min(size, CAP));
        if (d == null) {
            return null;
        }
        if ((flags & 0x80) != 0 && ver < 4) {
            d = unsync(d);
        }
        int p = 0;
        if ((flags & 0x40) != 0 && ver >= 3 && d.length >= 4) {
            p = ver == 4 ? synchsafe(d, 0) : be32(d, 0) + 4;
        }
        int idLen = ver == 2 ? 3 : 4;
        int hdr = ver == 2 ? 6 : 10;
        String plain = null;
        Result synced = null;
        while (p >= 0 && p + hdr <= d.length) {
            if (d[p] == 0) {
                break;
            }
            String id = new String(d, p, idLen, ISO);
            int fs;
            int ff = 0;
            if (ver == 2) {
                fs = ((d[p + 3] & 255) << 16) | ((d[p + 4] & 255) << 8) | (d[p + 5] & 255);
            } else if (ver == 3) {
                fs = be32(d, p + 4);
                ff = ((d[p + 8] & 255) << 8) | (d[p + 9] & 255);
            } else {
                fs = synchsafe(d, p + 4);
                ff = ((d[p + 8] & 255) << 8) | (d[p + 9] & 255);
            }
            p += hdr;
            if (fs <= 0 || p + fs > d.length) {
                break;
            }
            byte[] f = Arrays.copyOfRange(d, p, p + fs);
            p += fs;
            boolean skip = false;
            if (ver == 3 && (ff & 0x00C0) != 0) {
                skip = true;                       // compressed / encrypted
            }
            if (ver == 4) {
                if ((ff & 0x000C) != 0) {
                    skip = true;
                }
                if ((ff & 0x0001) != 0 && f.length > 4) {
                    f = Arrays.copyOfRange(f, 4, f.length);   // data length indicator
                }
                if ((ff & 0x0002) != 0) {
                    f = unsync(f);
                }
            }
            if (skip || f.length < 5) {
                continue;
            }
            if (id.equals("USLT") || id.equals("ULT")) {
                String t = uslt(f);
                if (t.length() > 0 && plain == null) {
                    plain = t;
                }
            } else if (id.equals("SYLT") || id.equals("SLT")) {
                Result s = sylt(f);
                if (s != null && synced == null) {
                    synced = s;
                }
            }
        }
        if (synced != null) {
            return synced;
        }
        return plain == null ? null : fromText(plain);
    }

    static String uslt(byte[] f) {
        int enc = f[0] & 255;
        int p = 4;                              // encoding + 3 language bytes
        int e = termAt(f, p, enc);
        p = Math.min(f.length, e + termLen(enc));
        return decode(f, p, f.length - p, enc);
    }

    static Result sylt(byte[] f) {
        int enc = f[0] & 255;
        int fmt = f[4] & 255;
        if (fmt != 2) {
            return null;                        // MPEG-frame stamps are not supported
        }
        int p = 6;
        int e = termAt(f, p, enc);
        p = Math.min(f.length, e + termLen(enc));
        List<Line> out = new ArrayList<>();
        while (p < f.length) {
            int t = termAt(f, p, enc);
            String s = decode(f, p, t - p, enc);
            p = t + termLen(enc);
            if (p + 4 > f.length) {
                break;
            }
            long ms = be32(f, p) & 0xFFFFFFFFL;
            p += 4;
            while (s.startsWith("\n")) {
                s = s.substring(1);
            }
            if (s.length() > 0) {
                out.add(new Line(ms, s));
            }
        }
        if (out.isEmpty()) {
            return null;
        }
        Collections.sort(out, BY_TIME);
        return new Result(out, true);
    }

    // ------------------------------------------------------------------ FLAC
    static Result flac(SeekableByteChannel ch, long pos) throws IOException {
        while (true) {
            byte[] bh = readAt(ch, pos, 4);
            if (bh == null || bh.length < 4) {
                return null;
            }
            boolean last = (bh[0] & 0x80) != 0;
            int type = bh[0] & 0x7F;
            int len = ((bh[1] & 255) << 16) | ((bh[2] & 255) << 8) | (bh[3] & 255);
            if (type == 4) {
                byte[] b = readAt(ch, pos + 4, Math.min(len, CAP));
                return b == null ? null : vorbisComment(b);
            }
            if (last) {
                return null;
            }
            pos += 4 + (long) len;
        }
    }

    static Result vorbisComment(byte[] b) {
        if (b.length < 8) {
            return null;
        }
        int p = 4 + le32(b, 0);
        if (p < 0 || p + 4 > b.length) {
            return null;
        }
        int n = le32(b, p);
        p += 4;
        String plain = null;
        Result synced = null;
        for (int i = 0; i < n && p + 4 <= b.length; i++) {
            int l = le32(b, p);
            p += 4;
            if (l < 0 || p + l > b.length) {
                break;
            }
            String kv = new String(b, p, l, StandardCharsets.UTF_8);
            p += l;
            int eq = kv.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String k = kv.substring(0, eq).toUpperCase(Locale.ROOT).replace(" ", "");
            if (k.equals("LYRICS") || k.equals("UNSYNCEDLYRICS") || k.equals("SYNCEDLYRICS") || k.equals("USLT") || k.startsWith("LYRICS-") || k.equals("LYRICS_SYNCED")) {
                String v = clean(kv.substring(eq + 1));
                if (v.length() == 0) {
                    continue;
                }
                Result r = fromText(v);
                if (r.synced && synced == null) {
                    synced = r;
                } else if (!r.synced && plain == null) {
                    plain = v;
                }
            }
        }
        if (synced != null) {
            return synced;
        }
        return plain == null ? null : fromText(plain);
    }

    // ------------------------------------------------------------------ MP4 / M4A
    static long[] atom(SeekableByteChannel ch, long start, long end, byte[] name) throws IOException {
        long pos = start;
        for (int guard = 0; guard < 4096 && pos + 8 <= end; guard++) {
            byte[] h = readAt(ch, pos, 16);
            if (h == null || h.length < 8) {
                return null;
            }
            long sz = be32(h, 0) & 0xFFFFFFFFL;
            int hl = 8;
            if (sz == 1) {
                if (h.length < 16) {
                    return null;
                }
                sz = ((long) be32(h, 8) << 32) | (be32(h, 12) & 0xFFFFFFFFL);
                hl = 16;
            } else if (sz == 0) {
                sz = end - pos;
            }
            if (sz < hl || pos + sz > end) {
                return null;
            }
            if (h[4] == name[0] && h[5] == name[1] && h[6] == name[2] && h[7] == name[3]) {
                return new long[]{pos + hl, pos + sz};
            }
            pos += sz;
        }
        return null;
    }

    static Result mp4(SeekableByteChannel ch, long size) throws IOException {
        long[] a = atom(ch, 0, size, new byte[]{'m', 'o', 'o', 'v'});
        if (a == null) {
            return null;
        }
        a = atom(ch, a[0], a[1], new byte[]{'u', 'd', 't', 'a'});
        if (a == null) {
            return null;
        }
        a = atom(ch, a[0], a[1], new byte[]{'m', 'e', 't', 'a'});
        if (a == null) {
            return null;
        }
        a = atom(ch, a[0] + 4, a[1], new byte[]{'i', 'l', 's', 't'});    // meta is a full box: 4 version/flag bytes
        if (a == null) {
            return null;
        }
        a = atom(ch, a[0], a[1], new byte[]{(byte) 0xA9, 'l', 'y', 'r'});
        if (a == null) {
            return null;
        }
        a = atom(ch, a[0], a[1], new byte[]{'d', 'a', 't', 'a'});
        if (a == null || a[1] - a[0] <= 8) {
            return null;
        }
        byte[] b = readAt(ch, a[0] + 8, (int) Math.min(a[1] - a[0] - 8, CAP));
        if (b == null) {
            return null;
        }
        String t = clean(new String(b, StandardCharsets.UTF_8));
        return t.length() == 0 ? null : fromText(t);
    }

    // ------------------------------------------------------------------ LRC / plain text
    private static final Pattern LRC = Pattern.compile("^\\s*((?:\\[\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?\\])+)(.*)$");
    private static final Pattern TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern WORD = Pattern.compile("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>");
    private static final Comparator<Line> BY_TIME = new Comparator<Line>() {
        @Override
        public int compare(Line a, Line b) {
            return Long.compare(a.ms, b.ms);
        }
    };

    private static final Pattern OFFSET = Pattern.compile("(?im)^\\s*\\[offset:\\s*([+-]?\\d{1,6})\\s*\\]");

    static Result fromText(String text) {
        String[] raw = text.split("\n", -1);
        List<Line> sy = new ArrayList<>();
        long shift = 0;                         // 11: the standard LRC [offset:+500] tag (positive = lyrics come earlier)
        Matcher om = OFFSET.matcher(text);
        if (om.find()) {
            try {
                shift = Long.parseLong(om.group(1).replace("+", ""));
            } catch (NumberFormatException ignored) {
            }
        }
        for (String s : raw) {
            Matcher m = LRC.matcher(s);
            if (!m.matches()) {
                continue;
            }
            String body = WORD.matcher(m.group(2)).replaceAll("").trim();
            Matcher t = TAG.matcher(m.group(1));
            while (t.find()) {
                long ms = Long.parseLong(t.group(1)) * 60000L + Long.parseLong(t.group(2)) * 1000L;
                String fr = t.group(3);
                if (fr != null) {
                    ms += fr.length() == 1 ? Long.parseLong(fr) * 100 : fr.length() == 2 ? Long.parseLong(fr) * 10 : Long.parseLong(fr);
                }
                sy.add(new Line(Math.max(0L, ms - shift), body));
            }
        }
        if (!sy.isEmpty()) {
            Collections.sort(sy, BY_TIME);
            return new Result(sy, true);
        }
        List<Line> pl = new ArrayList<>();
        for (String s : raw) {
            pl.add(new Line(-1, s.replaceAll("\\s+$", "")));
        }
        return new Result(pl, false);
    }
}
