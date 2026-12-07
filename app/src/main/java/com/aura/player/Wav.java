package com.aura.player;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-Java reader and tag writer for large WAV masters: RIFF, RF64, BW64 and Wave64 (W64).
 * Supports 8/16/24/32-bit PCM and 32/64-bit float at any sample rate (DXD 352.8 kHz up to 1.536 MHz and beyond).
 * Uses only java.nio so it can be unit-tested on a desktop JVM. Little-endian files only (RIFX is not supported).
 */
public final class Wav {
    public static final int RIFF = 0, RF64 = 1, BW64 = 2, W64 = 3;
    public static final String[] NAMES = {"WAV (RIFF)", "RF64", "BW64", "Wave64"};

    public int container;
    /** 1 = integer PCM, 3 = IEEE float (extensible files are resolved to their sub-format). */
    public int tag;
    public int ch, rate, bits, validBits, blockAlign, chMask;
    public long dataOff, dataLen, frames, fileSize;
    /** True when the data chunk claims to run past the end of the file (cut-off download or unfinished recording). */
    public boolean truncated;
    /** True when the data chunk size was not stored (streamed file); the size is then taken from the file length. */
    public boolean sizeGuessed;
    public final Map<String, String> info = new LinkedHashMap<>();

    static final class Chunk {
        String id;
        long off;       // start of the chunk header
        long dataOff;
        long dataLen;
        boolean list;   // LIST/INFO
        long span;      // header + data + padding
    }

    final List<Chunk> chunks = new ArrayList<>();
    long ds64DataOff = -1;

    /** Duration in milliseconds. */
    public long durationMs() {
        return rate > 0 ? (frames * 1000L) / rate : 0L;
    }

    public boolean supported() {
        boolean fmtOk = (tag == 1 && (bits == 8 || bits == 16 || bits == 24 || bits == 32)) || (tag == 3 && (bits == 32 || bits == 64));
        return fmtOk && ch >= 1 && rate > 0 && blockAlign >= ch * (bits / 8) && dataOff > 0;
    }

    public String containerName() {
        return NAMES[container];
    }

    public String sampleFormat() {
        return tag == 3 ? bits + "-bit float" : (validBits > 0 && validBits < bits ? validBits + "-bit (in " + bits + ")" : bits + "-bit") + " PCM";
    }

    // ------------------------------------------------------------------------------------------ parsing

    static ByteBuffer rd(FileChannel fc, long pos, int len) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN);
        while (b.hasRemaining()) {
            int n = fc.read(b, pos + b.position());
            if (n < 0) {
                break;
            }
        }
        b.flip();
        return b;
    }

    static String id4(ByteBuffer b, int at) {
        return new String(new byte[]{b.get(at), b.get(at + 1), b.get(at + 2), b.get(at + 3)}, StandardCharsets.ISO_8859_1);
    }

    static final int[] G_RIFF = {0x72, 0x69, 0x66, 0x66, 0x2E, 0x91, 0xCF, 0x11, 0xA5, 0xD6, 0x28, 0xDB, 0x04, 0xC1, 0x00, 0x00};
    static final int[] G_STD = {0xF3, 0xAC, 0xD3, 0x11, 0x8C, 0xD1, 0x00, 0xC0, 0x4F, 0x8E, 0xDB, 0x8A};
    static final int[] G_LIST_SUFFIX = {0x2F, 0x91, 0xCF, 0x11, 0xA5, 0xD6, 0x28, 0xDB, 0x04, 0xC1, 0x00, 0x00};

    static boolean w64Riff(ByteBuffer b) {
        for (int i = 0; i < 16; i++) {
            if ((b.get(i) & 255) != G_RIFF[i]) {
                return false;
            }
        }
        return b.get(24) == 'w' && b.get(25) == 'a' && b.get(26) == 'v' && b.get(27) == 'e';
    }

    /** Parses the header of a WAV-family file. Returns null if the file is not RIFF/RF64/BW64/Wave64. */
    public static Wav parse(FileChannel fc) throws IOException {
        long size = fc.size();
        if (size < 40) {
            return null;
        }
        ByteBuffer h = rd(fc, 0, 40);
        String magic = id4(h, 0);
        Wav w = new Wav();
        w.fileSize = size;
        boolean riffLike = (magic.equals("RIFF") || magic.equals("RF64") || magic.equals("BW64")) && id4(h, 8).equals("WAVE");
        if (riffLike) {
            w.container = magic.equals("RIFF") ? RIFF : magic.equals("RF64") ? RF64 : BW64;
            w.parseRiff(fc);
        } else if (w64Riff(h)) {
            w.container = W64;
            w.parseW64(fc);
        } else {
            return null;
        }
        if (w.dataOff > 0 && w.blockAlign > 0) {
            w.frames = w.dataLen / w.blockAlign;
        }
        return w;
    }

    private long ds64Data, ds64Samples;
    private final Map<String, Long> ds64Table = new LinkedHashMap<>();

    private void parseRiff(FileChannel fc) throws IOException {
        long pos = 12;
        while (pos + 8 <= fileSize) {
            ByteBuffer hb = rd(fc, pos, 8);
            if (hb.remaining() < 8) {
                break;
            }
            String id = id4(hb, 0);
            long len = hb.getInt(4) & 0xFFFFFFFFL;
            long dOff = pos + 8;
            if (id.equals("ds64")) {
                ByteBuffer d = rd(fc, dOff, 28);
                if (d.remaining() >= 28) {
                    ds64DataOff = dOff;
                    ds64Data = d.getLong(8);
                    ds64Samples = d.getLong(16);
                    int n = d.getInt(24);
                    ByteBuffer t = rd(fc, dOff + 28, Math.max(0, Math.min(n, 64)) * 12);
                    for (int i = 0; i + 12 <= t.limit(); i += 12) {
                        ds64Table.put(id4(t, i), t.getLong(i + 4));
                    }
                }
            } else if (len == 0xFFFFFFFFL && container != RIFF) {
                if (id.equals("data")) {
                    len = ds64Data;
                } else if (ds64Table.containsKey(id)) {
                    len = ds64Table.get(id);
                }
            }
            boolean guess = false;
            if (id.equals("data") && container == RIFF && (len == 0xFFFFFFFFL || len == 0 && dOff < fileSize)) {
                len = fileSize - dOff;
                guess = true;
            }
            boolean cut = false;
            if (dOff + len > fileSize) {
                len = Math.max(0, fileSize - dOff);
                cut = true;
            }
            Chunk c = new Chunk();
            c.id = id;
            c.off = pos;
            c.dataOff = dOff;
            c.dataLen = len;
            c.span = 8 + len + (len & 1);
            chunks.add(c);
            if (id.equals("fmt ")) {
                parseFmt(rd(fc, dOff, (int) Math.min(len, 64)));
            } else if (id.equals("data")) {
                dataOff = dOff;
                dataLen = len;
                truncated = cut;
                sizeGuessed = guess;
            } else if (id.equals("LIST")) {
                ByteBuffer lb = rd(fc, dOff, (int) Math.min(len, 1 << 20));
                if (lb.remaining() >= 4 && id4(lb, 0).equals("INFO")) {
                    c.list = true;
                    parseInfo(lb, 4);
                }
            }
            if (cut) {
                break;
            }
            pos = dOff + len + (len & 1);
        }
    }

    private void parseW64(FileChannel fc) throws IOException {
        long pos = 40;
        while (pos + 24 <= fileSize) {
            ByteBuffer hb = rd(fc, pos, 24);
            if (hb.remaining() < 24) {
                break;
            }
            String id = id4(hb, 0);
            long total = hb.getLong(16);
            if (total < 24) {
                break;
            }
            long len = total - 24;
            long dOff = pos + 24;
            boolean cut = false;
            if (dOff + len > fileSize) {
                len = Math.max(0, fileSize - dOff);
                cut = true;
            }
            Chunk c = new Chunk();
            c.id = id;
            c.off = pos;
            c.dataOff = dOff;
            c.dataLen = len;
            c.span = ((24 + len) + 7) & ~7L;
            chunks.add(c);
            if (id.equals("fmt ")) {
                parseFmt(rd(fc, dOff, (int) Math.min(len, 64)));
            } else if (id.equals("data")) {
                dataOff = dOff;
                dataLen = len;
                truncated = cut;
            } else if (id.equals("list")) {
                ByteBuffer lb = rd(fc, dOff, (int) Math.min(len, 1 << 20));
                if (lb.remaining() >= 4 && id4(lb, 0).equals("INFO")) {
                    c.list = true;
                    parseInfo(lb, 4);
                }
            }
            if (cut) {
                break;
            }
            pos += c.span;
        }
    }

    private void parseFmt(ByteBuffer f) {
        if (f.remaining() < 16) {
            return;
        }
        int t = f.getShort(0) & 0xFFFF;
        ch = f.getShort(2) & 0xFFFF;
        rate = f.getInt(4);
        blockAlign = f.getShort(12) & 0xFFFF;
        bits = f.getShort(14) & 0xFFFF;
        validBits = bits;
        if (t == 0xFFFE && f.remaining() >= 40) {
            validBits = f.getShort(18) & 0xFFFF;
            chMask = f.getInt(20);
            t = f.getShort(24) & 0xFFFF; // first two bytes of the sub-format GUID
        }
        tag = t;
    }

    private static final Charset CP1252 = Charset.forName("windows-1252");

    static String decode(byte[] b) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return new String(b, CP1252);
        }
    }

    private void parseInfo(ByteBuffer b, int p) {
        while (p + 8 <= b.limit()) {
            String id = id4(b, p);
            long len = b.getInt(p + 4) & 0xFFFFFFFFL;
            p += 8;
            if (len > b.limit() - p) {
                len = b.limit() - p;
            }
            int n = (int) len;
            while (n > 0 && b.get(p + n - 1) == 0) {
                n--;
            }
            byte[] s = new byte[n];
            for (int i = 0; i < n; i++) {
                s[i] = b.get(p + i);
            }
            if (n > 0) {
                info.put(id, decode(s));
            }
            p += (int) len + (int) (len & 1);
        }
    }

    // ------------------------------------------------------------------------------------------ reading audio

    /** Sequential/seekable frame reader that converts any supported sample format to float [-1, 1]. */
    public static final class Reader {
        private final FileChannel fc;
        private final Wav w;
        private final ByteBuffer bb;
        private final int bps;
        private final int cap;
        private long pos; // frame index

        public Reader(FileChannel fc, Wav w) {
            this.fc = fc;
            this.w = w;
            this.bps = w.bits / 8;
            this.cap = Math.max(1, (1 << 20) / Math.max(1, w.blockAlign));
            this.bb = ByteBuffer.allocate(cap * w.blockAlign).order(ByteOrder.LITTLE_ENDIAN);
        }

        public long position() {
            return pos;
        }

        public void seek(long frame) {
            pos = Math.max(0, Math.min(frame, w.frames));
        }

        /**
         * Reads up to maxFrames frames into dst as interleaved floats with outCh channels (mono is duplicated, extra channels are dropped).
         * Returns the number of frames read, 0 at the end.
         */
        public int read(float[] dst, int maxFrames, int outCh) throws IOException {
            int want = (int) Math.min(Math.min((long) maxFrames, (long) cap), w.frames - pos);
            if (want <= 0) {
                return 0;
            }
            bb.clear();
            bb.limit(want * w.blockAlign);
            long at = w.dataOff + pos * w.blockAlign;
            while (bb.hasRemaining()) {
                int n = fc.read(bb, at + bb.position());
                if (n < 0) {
                    break;
                }
            }
            int got = bb.position() / w.blockAlign;
            for (int f = 0; f < got; f++) {
                int base = f * w.blockAlign;
                for (int c = 0; c < outCh; c++) {
                    int src = Math.min(c, w.ch - 1);
                    dst[f * outCh + c] = conv(base + src * bps);
                }
            }
            pos += got;
            return got;
        }

        private float conv(int o) {
            switch (w.tag == 3 ? 100 + bps : bps) {
                case 1:
                    return ((bb.get(o) & 255) - 128) / 128.0f;
                case 2:
                    return bb.getShort(o) / 32768.0f;
                case 3:
                    return ((bb.get(o + 2) << 16) | ((bb.get(o + 1) & 255) << 8) | (bb.get(o) & 255)) / 8388608.0f;
                case 4:
                    return bb.getInt(o) / 2147483648.0f;
                case 104:
                    return bb.getFloat(o);
                case 108:
                    return (float) bb.getDouble(o);
                default:
                    return 0.0f;
            }
        }
    }

    // ------------------------------------------------------------------------------------------ tag writing

    /** INFO keys used by the editor. */
    public static final String[][] TAGS = {{"INAM", "Title"}, {"IART", "Artist"}, {"IPRD", "Album"}, {"ICRD", "Year"}, {"IGNR", "Genre"}, {"ITRK", "Track"}, {"ICMT", "Comment"}};

    private static byte[] infoBody(Map<String, String> m) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        o.write('I');
        o.write('N');
        o.write('F');
        o.write('O');
        for (Map.Entry<String, String> e : m.entrySet()) {
            byte[] s = e.getValue().getBytes(StandardCharsets.UTF_8);
            int len = s.length + 1;
            byte[] id = e.getKey().getBytes(StandardCharsets.ISO_8859_1);
            o.write(id, 0, 4);
            o.write(len & 255);
            o.write((len >> 8) & 255);
            o.write((len >> 16) & 255);
            o.write((len >> 24) & 255);
            o.write(s, 0, s.length);
            o.write(0);
            if ((len & 1) != 0) {
                o.write(0);
            }
        }
        return o.toByteArray();
    }

    /**
     * Replaces the INFO tags of a WAV-family file in place without moving any audio. The new LIST/INFO chunk is appended at the end of
     * the file, any older INFO chunk in the middle becomes a JUNK chunk, and the RIFF / ds64 / Wave64 size fields are updated.
     * Keys not listed in edits are preserved; an empty value removes a key.
     *
     * @param rw a channel that is open for reading and writing at the file level (two channels over one descriptor also work)
     */
    public static void writeTags(FileChannel rd, FileChannel wr, Map<String, String> edits) throws IOException {
        Wav w = parse(rd);
        if (w == null) {
            throw new IOException("Not a RIFF/RF64/BW64/Wave64 file");
        }
        if (w.dataOff <= 0) {
            throw new IOException("No audio data chunk found");
        }
        if (w.truncated || w.sizeGuessed) {
            throw new IOException("The data chunk size in this file is not reliable, so tags are not written (repair the file first)");
        }
        boolean w64 = w.container == W64;
        Map<String, String> merged = new LinkedHashMap<>(w.info);
        for (Map.Entry<String, String> e : edits.entrySet()) {
            String v = e.getValue() == null ? "" : e.getValue().trim();
            if (v.length() == 0) {
                merged.remove(e.getKey());
            } else {
                merged.put(e.getKey(), v);
            }
        }
        // end of the last real chunk; trailing INFO chunks are rewritten in place
        List<Chunk> cl = new ArrayList<>(w.chunks);
        while (!cl.isEmpty() && cl.get(cl.size() - 1).list) {
            cl.remove(cl.size() - 1);
        }
        long end = 0;
        for (Chunk c : cl) {
            end = Math.max(end, c.off + c.span);
        }
        byte[] body = merged.isEmpty() ? new byte[0] : infoBody(merged);
        ByteBuffer nc;
        if (body.length == 0) {
            nc = ByteBuffer.allocate(0);
        } else if (w64) {
            long total = 24 + body.length;
            long padded = (total + 7) & ~7L;
            nc = ByteBuffer.allocate((int) padded).order(ByteOrder.LITTLE_ENDIAN);
            nc.put(new byte[]{'l', 'i', 's', 't'});
            for (int v : G_LIST_SUFFIX) {
                nc.put((byte) v);
            }
            nc.putLong(total);
            nc.put(body);
        } else {
            long padded = 8 + body.length + (body.length & 1);
            nc = ByteBuffer.allocate((int) padded).order(ByteOrder.LITTLE_ENDIAN);
            nc.put(new byte[]{'L', 'I', 'S', 'T'});
            nc.putInt(body.length);
            nc.put(body);
        }
        long newEnd = end + nc.capacity();
        if (w.container == RIFF && newEnd - 8 > 0xFFFFFFFEL) {
            throw new IOException("The file would exceed the 4 GB RIFF limit");
        }
        // 1) write the new chunk (or nothing) at the end
        nc.limit(nc.capacity());
        nc.position(0); // includes the alignment padding
        long p = end;
        while (nc.hasRemaining()) {
            p += wr.write(nc, p);
        }
        if (wr.size() > newEnd) {
            wr.truncate(newEnd);
        }
        // 2) retire INFO chunks that are not at the end
        for (Chunk c : cl) {
            if (c.list) {
                ByteBuffer j;
                if (w64) {
                    j = ByteBuffer.wrap(new byte[]{'j', 'u', 'n', 'k'});
                } else {
                    j = ByteBuffer.wrap(new byte[]{'J', 'U', 'N', 'K'});
                }
                wr.write(j, c.off);
                if (w64) {
                    ByteBuffer suf = ByteBuffer.allocate(12);
                    for (int v : G_STD) {
                        suf.put((byte) v);
                    }
                    suf.flip();
                    wr.write(suf, c.off + 4);
                }
            }
        }
        // 3) size fields
        ByteBuffer sz;
        if (w64) {
            sz = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            sz.putLong(newEnd);
            sz.flip();
            wr.write(sz, 16);
        } else if (w.container == RIFF) {
            sz = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
            sz.putInt((int) (newEnd - 8));
            sz.flip();
            wr.write(sz, 4);
        } else if (w.ds64DataOff >= 0) {
            sz = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            sz.putLong(newEnd - 8);
            sz.flip();
            wr.write(sz, w.ds64DataOff);
        } else {
            throw new IOException("RF64 file without ds64 chunk");
        }
        wr.force(false);
    }
}
