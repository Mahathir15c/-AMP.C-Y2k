package com.aura.player;

import java.io.UnsupportedEncodingException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Locale;

/**
 * 8.0: DSD support. Header parsing for DSF and DSDIFF (DFF, uncompressed DSD), a block reader that hands out MSB-first DSD bytes per channel,
 * the DoP (DSD over PCM) packer, and a DSD to PCM decimator (byte look-up FIR, 16:1). No Android classes are used here so it can be tested on a desktop JVM.
 */
public final class Dsd {
    public static final int DSF = 1, DFF = 2;
    /** DSD silence pattern (balanced, no DC). */
    static final int IDLE = 0x69;

    public int container;
    /** Channels in the file. */
    public int ch;
    /** DSD bit rate in Hz (2822400 = DSD64). */
    public int rate;
    /** True when the bits of each byte are stored LSB first (DSF with bits-per-sample 1). */
    boolean lsbFirst;
    /** Valid DSD bytes per channel. */
    public long bytes;
    int blockSize;
    long dataStart;
    public boolean dst;
    public String title, artist, album;

    private Dsd() {
    }

    public boolean supported() {
        return !dst && ch >= 1 && rate >= 1000000 && bytes > 0 && (container != DSF || blockSize > 0);
    }

    public long durationMs() {
        return bytes * 8000L / Math.max(1, rate);
    }

    public String containerName() {
        return container == DSF ? "DSF" : "DSDIFF";
    }

    /** "DSD64", "DSD128" ... (based on multiples of 44.1 kHz; 48 kHz families are shown as e.g. DSD64 (48k)). */
    public String level() {
        int m = rate / 44100;
        if (rate % 44100 == 0 && m % 64 == 0) {
            return "DSD" + m;
        }
        int m2 = rate / 48000;
        if (rate % 48000 == 0 && m2 % 64 == 0) {
            return "DSD" + m2 + " (48k)";
        }
        return "DSD";
    }

    public String describe() {
        return containerName() + " · " + level() + " · " + rateText(rate) + " · " + (ch == 1 ? "mono" : ch == 2 ? "stereo" : ch + " ch");
    }

    static String rateText(int r) {
        return String.format(Locale.US, "%.4f", r / 1000000.0).replaceAll("0+$", "") + " MHz";
    }

    public static boolean looksDsd(String name) {
        if (name == null) {
            return false;
        }
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".dsf") || n.endsWith(".dff");
    }

    // ------------------------------------------------------------------------------------------ parsing

    static long le(byte[] b, int o, int n) {
        long v = 0;
        for (int i = n - 1; i >= 0; i--) {
            v = (v << 8) | (b[o + i] & 0xff);
        }
        return v;
    }

    static long be(byte[] b, int o, int n) {
        long v = 0;
        for (int i = 0; i < n; i++) {
            v = (v << 8) | (b[o + i] & 0xff);
        }
        return v;
    }

    static byte[] rd(FileChannel fc, long pos, int n) throws java.io.IOException {
        ByteBuffer bb = ByteBuffer.allocate(n);
        long p = pos;
        while (bb.hasRemaining()) {
            int r = fc.read(bb, p);
            if (r <= 0) {
                break;
            }
            p += r;
        }
        byte[] out = new byte[bb.position()];
        System.arraycopy(bb.array(), 0, out, 0, out.length);
        return out;
    }

    /** Returns null when the file is neither DSF nor DSDIFF. */
    public static Dsd parse(FileChannel fc) {
        try {
            byte[] h = rd(fc, 0, 16);
            if (h.length < 12) {
                return null;
            }
            String id = new String(h, 0, 4, "ISO-8859-1");
            if (id.equals("DSD ")) {
                return parseDsf(fc);
            }
            if (id.equals("FRM8") && h.length == 16 && new String(h, 12, 4, "ISO-8859-1").equals("DSD ")) {
                return parseDff(fc);
            }
        } catch (Throwable t) {
            return null;
        }
        return null;
    }

    static Dsd parseDsf(FileChannel fc) throws Exception {
        byte[] h = rd(fc, 0, 28);
        if (h.length < 28) {
            return null;
        }
        long meta = le(h, 20, 8);
        Dsd d = new Dsd();
        d.container = DSF;
        long size = fc.size();
        long pos = 28;
        long sampleCount = 0;
        long dataSize = 0;
        boolean gotFmt = false;
        while (pos + 12 <= size) {
            byte[] c = rd(fc, pos, 12);
            if (c.length < 12) {
                break;
            }
            String cid = new String(c, 0, 4, "ISO-8859-1");
            long csz = le(c, 4, 8);
            if (cid.equals("fmt ")) {
                byte[] f = rd(fc, pos + 12, 40);
                if (f.length < 40) {
                    return null;
                }
                long formatId = le(f, 4, 4);
                d.ch = (int) le(f, 12, 4);
                d.rate = (int) le(f, 16, 4);
                int bps = (int) le(f, 20, 4);
                sampleCount = le(f, 24, 8);
                d.blockSize = (int) le(f, 32, 4);
                d.lsbFirst = bps == 1;
                if (formatId != 0) {
                    d.dst = true;
                }
                gotFmt = true;
            } else if (cid.equals("data")) {
                d.dataStart = pos + 12;
                dataSize = Math.max(0, Math.min(csz - 12, size - d.dataStart));
                break;
            }
            if (csz < 12) {
                break;
            }
            pos += csz;
        }
        if (!gotFmt || d.dataStart == 0 || d.ch < 1 || d.blockSize <= 0) {
            return null;
        }
        long stripe = (long) d.blockSize * d.ch;
        // the last stripe is padded per channel; a cut-off file is limited to what is really there
        long stripes = dataSize / stripe;
        long maxBytes = stripes * d.blockSize;
        long rem = dataSize - stripes * stripe;
        if (rem > 0) {
            maxBytes += d.blockSize; // partial last stripe: padding is zero-filled when read
        }
        d.bytes = Math.min((sampleCount + 7) / 8, maxBytes);
        if (meta > 0 && meta < size) {
            d.readId3(fc, meta, (int) Math.min(size - meta, 1 << 20));
        }
        return d;
    }

    static Dsd parseDff(FileChannel fc) throws Exception {
        Dsd d = new Dsd();
        d.container = DFF;
        long size = fc.size();
        long pos = 16;
        long dataSize = 0;
        while (pos + 12 <= size) {
            byte[] c = rd(fc, pos, 12);
            if (c.length < 12) {
                break;
            }
            String cid = new String(c, 0, 4, "ISO-8859-1");
            long csz = be(c, 4, 8);
            long body = pos + 12;
            if (csz < 0) {
                break;
            }
            if (cid.equals("PROP")) {
                d.parseProp(fc, body, Math.min(csz, size - body));
            } else if (cid.equals("DSD ")) {
                d.dataStart = body;
                dataSize = Math.max(0, Math.min(csz, size - body));
            } else if (cid.equals("DST ")) {
                d.dst = true;
            } else if (cid.equals("DIIN")) {
                d.parseDiin(fc, body, Math.min(csz, size - body));
            } else if (cid.equals("ID3 ")) {
                d.readId3(fc, body, (int) Math.min(Math.min(csz, size - body), 1 << 20));
            }
            long next = body + csz + (csz & 1);
            if (next <= pos) {
                break;
            }
            pos = next;
        }
        if (d.ch < 1 || d.rate <= 0) {
            return null;
        }
        if (d.dst) {
            return d;
        }
        if (d.dataStart == 0) {
            return null;
        }
        d.bytes = dataSize / d.ch;
        return d;
    }

    void parseProp(FileChannel fc, long start, long len) throws Exception {
        byte[] t = rd(fc, start, 4);
        if (t.length < 4 || !new String(t, "ISO-8859-1").equals("SND ")) {
            return;
        }
        long pos = start + 4;
        long end = start + len;
        while (pos + 12 <= end) {
            byte[] c = rd(fc, pos, 12);
            if (c.length < 12) {
                break;
            }
            String cid = new String(c, 0, 4, "ISO-8859-1");
            long csz = be(c, 4, 8);
            long body = pos + 12;
            if (csz < 0) {
                break;
            }
            if (cid.equals("FS  ")) {
                byte[] f = rd(fc, body, 4);
                if (f.length == 4) {
                    rate = (int) be(f, 0, 4);
                }
            } else if (cid.equals("CHNL")) {
                byte[] f = rd(fc, body, 2);
                if (f.length == 2) {
                    ch = (int) be(f, 0, 2);
                }
            } else if (cid.equals("CMPR")) {
                byte[] f = rd(fc, body, 4);
                if (f.length == 4 && !new String(f, "ISO-8859-1").equals("DSD ")) {
                    dst = true;
                }
            }
            long next = body + csz + (csz & 1);
            if (next <= pos) {
                break;
            }
            pos = next;
        }
    }

    void parseDiin(FileChannel fc, long start, long len) throws Exception {
        long pos = start;
        long end = start + len;
        while (pos + 12 <= end) {
            byte[] c = rd(fc, pos, 12);
            if (c.length < 12) {
                break;
            }
            String cid = new String(c, 0, 4, "ISO-8859-1");
            long csz = be(c, 4, 8);
            long body = pos + 12;
            if (csz < 4 || csz > 65536) {
                break;
            }
            if (cid.equals("DITI") || cid.equals("DIAR")) {
                byte[] f = rd(fc, body, (int) csz);
                if (f.length >= 4) {
                    int n = (int) Math.min(be(f, 0, 4), f.length - 4);
                    String s = new String(f, 4, n, "ISO-8859-1").trim();
                    if (s.length() > 0) {
                        if (cid.equals("DITI")) {
                            title = s;
                        } else {
                            artist = s;
                        }
                    }
                }
            }
            long next = body + csz + (csz & 1);
            if (next <= pos) {
                break;
            }
            pos = next;
        }
    }

    /** Minimal ID3v2.3/2.4 reader (TIT2, TPE1, TALB). */
    void readId3(FileChannel fc, long pos, int max) {
        try {
            byte[] h = rd(fc, pos, 10);
            if (h.length < 10 || h[0] != 'I' || h[1] != 'D' || h[2] != '3') {
                return;
            }
            int ver = h[3] & 0xff;
            int tagSize = ((h[6] & 0x7f) << 21) | ((h[7] & 0x7f) << 14) | ((h[8] & 0x7f) << 7) | (h[9] & 0x7f);
            tagSize = Math.min(tagSize, max - 10);
            byte[] b = rd(fc, pos + 10, tagSize);
            int p = 0;
            while (p + 10 <= b.length) {
                if (b[p] == 0) {
                    break;
                }
                String fid = new String(b, p, 4, "ISO-8859-1");
                int fs;
                if (ver >= 4) {
                    fs = ((b[p + 4] & 0x7f) << 21) | ((b[p + 5] & 0x7f) << 14) | ((b[p + 6] & 0x7f) << 7) | (b[p + 7] & 0x7f);
                } else {
                    fs = (int) be(b, p + 4, 4);
                }
                p += 10;
                if (fs <= 0 || p + fs > b.length) {
                    break;
                }
                if (fid.equals("TIT2") || fid.equals("TPE1") || fid.equals("TALB")) {
                    String s = text(b, p, fs);
                    if (s != null && s.length() > 0) {
                        if (fid.equals("TIT2")) {
                            title = s;
                        } else if (fid.equals("TPE1")) {
                            artist = s;
                        } else {
                            album = s;
                        }
                    }
                }
                p += fs;
            }
        } catch (Throwable ignored) {
        }
    }

    static String text(byte[] b, int off, int len) throws UnsupportedEncodingException {
        if (len < 2) {
            return null;
        }
        int enc = b[off] & 0xff;
        String cs = enc == 0 ? "ISO-8859-1" : enc == 1 ? "UTF-16" : enc == 2 ? "UTF-16BE" : "UTF-8";
        String s = new String(b, off + 1, len - 1, cs);
        int z = s.indexOf('\0');
        if (z >= 0) {
            s = s.substring(0, z);
        }
        return s.trim();
    }

    // ------------------------------------------------------------------------------------------ reading

    /** Hands out MSB-first DSD bytes, one array per output channel (at most two; a mono file gives one). */
    public static final class Reader {
        final FileChannel fc;
        final Dsd d;
        public final int oc;
        long pos; // bytes per channel
        byte[] stripe;
        long stripeIdx = -1;
        static final byte[] REV = new byte[256];

        static {
            for (int i = 0; i < 256; i++) {
                int r = 0;
                for (int j = 0; j < 8; j++) {
                    if ((i & (1 << j)) != 0) {
                        r |= 0x80 >> j;
                    }
                }
                REV[i] = (byte) r;
            }
        }

        public Reader(FileChannel fc, Dsd d) {
            this.fc = fc;
            this.d = d;
            this.oc = Math.min(2, d.ch);
            if (d.container == DSF) {
                stripe = new byte[d.blockSize * d.ch];
            }
        }

        public long position() {
            return pos;
        }

        public void seek(long bytePos) {
            pos = Math.max(0, Math.min(d.bytes, bytePos));
        }

        /** Reads up to n bytes per channel into dst[c][0..]; returns the count (0 at the end). */
        public int read(byte[][] dst, int n) throws java.io.IOException {
            long left = d.bytes - pos;
            int want = (int) Math.min((long) n, left);
            if (want <= 0) {
                return 0;
            }
            if (d.container == DSF) {
                int got = 0;
                while (got < want) {
                    long si = pos / d.blockSize;
                    int off = (int) (pos % d.blockSize);
                    if (si != stripeIdx) {
                        loadStripe(si);
                    }
                    int take = Math.min(want - got, d.blockSize - off);
                    for (int c = 0; c < oc; c++) {
                        int base = c * d.blockSize + off;
                        if (d.lsbFirst) {
                            for (int i = 0; i < take; i++) {
                                dst[c][got + i] = REV[stripe[base + i] & 0xff];
                            }
                        } else {
                            System.arraycopy(stripe, base, dst[c], got, take);
                        }
                    }
                    got += take;
                    pos += take;
                }
                return got;
            }
            byte[] raw = rd(fc, d.dataStart + pos * d.ch, want * d.ch);
            int frames = raw.length / d.ch;
            for (int i = 0; i < frames; i++) {
                for (int c = 0; c < oc; c++) {
                    dst[c][i] = raw[i * d.ch + c];
                }
            }
            pos += frames;
            return frames;
        }

        void loadStripe(long si) throws java.io.IOException {
            java.util.Arrays.fill(stripe, (byte) IDLE);
            ByteBuffer bb = ByteBuffer.wrap(stripe);
            long p = d.dataStart + si * stripe.length;
            while (bb.hasRemaining()) {
                int r = fc.read(bb, p);
                if (r <= 0) {
                    break;
                }
                p += r;
            }
            stripeIdx = si;
        }
    }

    // ------------------------------------------------------------------------------------------ DoP

    /**
     * Packs DSD bytes into DoP words (24-bit signed values in an int, interleaved stereo). Every frame carries 16 DSD bits per channel
     * and alternates the marker 0x05 / 0xFA. Returns the new marker phase (pass it back in on the next call).
     */
    public static int dop(byte[][] in, int nBytes, int oc, int[] out, int phase) {
        int frames = nBytes / 2;
        int o = 0;
        for (int f = 0; f < frames; f++) {
            int marker = (phase & 1) == 0 ? 0x05 : 0xFA;
            phase++;
            for (int c = 0; c < 2; c++) {
                byte[] src = in[c < oc ? c : 0];
                int w = (marker << 16) | ((src[2 * f] & 0xff) << 8) | (src[2 * f + 1] & 0xff);
                if ((w & 0x800000) != 0) {
                    w |= 0xFF000000;
                }
                out[o++] = w;
            }
        }
        return phase;
    }

    /** DoP words for n frames of DSD silence. */
    public static int dopSilence(int frames, int[] out, int phase) {
        int o = 0;
        for (int f = 0; f < frames; f++) {
            int marker = (phase & 1) == 0 ? 0x05 : 0xFA;
            phase++;
            int w = (marker << 16) | (IDLE << 8) | IDLE;
            if ((w & 0x800000) != 0) {
                w |= 0xFF000000;
            }
            out[o++] = w;
            out[o++] = w;
        }
        return phase;
    }

    // ------------------------------------------------------------------------------------------ DSD to PCM

    /**
     * 16:1 decimating converter, DSD bits to float PCM at rate/16. Linear-phase Kaiser FIR (about 100 dB stop-band, flat to 40 kHz,
     * stop-band from rate/16 - 40 kHz), evaluated eight taps at a time through byte look-up tables. Output has 1 dB of headroom.
     */
    public static final class Dec {
        final int oc;
        final int g;
        final float[][] lut;
        byte[][] buf;
        public static final float GAIN = 0.8912509f;

        public Dec(int dsdRate, int oc) {
            this.oc = oc;
            double fo = dsdRate / 16.0;
            double fp = 40000.0;
            double fs = fo - 40000.0;
            double delta = (fs - fp) / dsdRate;
            int n = (int) Math.ceil((100.0 - 7.95) / (2.285 * 2.0 * Math.PI * delta));
            this.g = Math.max(4, (n + 7) / 8);
            int taps = g * 8;
            double fc = (fp + fs) / 2.0 / dsdRate;
            double beta = 0.1102 * (100.0 - 8.7);
            double[] h = new double[taps];
            double sum = 0;
            double mid = (taps - 1) / 2.0;
            double i0b = i0(beta);
            for (int i = 0; i < taps; i++) {
                double x = i - mid;
                double s = x == 0 ? 2 * fc : Math.sin(2 * Math.PI * fc * x) / (Math.PI * x);
                double r = x / mid;
                double w = i0(beta * Math.sqrt(Math.max(0, 1 - r * r))) / i0b;
                h[i] = s * w;
                sum += h[i];
            }
            lut = new float[g][256];
            for (int k = 0; k < g; k++) {
                for (int v = 0; v < 256; v++) {
                    double acc = 0;
                    for (int p = 0; p < 8; p++) {
                        double hv = h[8 * k + p] / sum * GAIN;
                        acc += ((v >> p) & 1) != 0 ? hv : -hv;
                    }
                    lut[k][v] = (float) acc;
                }
            }
            reset();
        }

        static double i0(double x) {
            double sum = 1, term = 1;
            double q = x * x / 4;
            for (int k = 1; k < 60; k++) {
                term *= q / ((double) k * k);
                sum += term;
                if (term < 1e-14 * sum) {
                    break;
                }
            }
            return sum;
        }

        /** Number of history bytes kept per channel. */
        public int history() {
            return g;
        }

        public void reset() {
            buf = null;
            hist = new byte[oc][g];
            for (int c = 0; c < oc; c++) {
                java.util.Arrays.fill(hist[c], (byte) IDLE);
            }
        }

        byte[][] hist;

        /** Converts nBytes (even) per channel into nBytes/2 interleaved float frames. */
        public int process(byte[][] in, int nBytes, float[] out) {
            int frames = nBytes / 2;
            if (buf == null || buf[0].length < g + nBytes) {
                buf = new byte[oc][g + nBytes];
            }
            for (int c = 0; c < oc; c++) {
                byte[] b = buf[c];
                System.arraycopy(hist[c], 0, b, 0, g);
                System.arraycopy(in[c], 0, b, g, nBytes);
                System.arraycopy(b, nBytes, hist[c], 0, g);
                for (int k = 0; k < frames; k++) {
                    int e = g + 2 * k + 1;
                    float y = 0;
                    for (int j = 0; j < g; j++) {
                        y += lut[j][b[e - j] & 0xff];
                    }
                    out[k * oc + c] = y;
                }
            }
            return frames;
        }
    }
}
