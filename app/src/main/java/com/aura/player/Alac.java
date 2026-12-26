package com.aura.player;

/** 11.8: Apple Lossless (ALAC) packet decoder, pure Java (many phones ship no ALAC codec). Desktop-tested against ffmpeg. */
final class Alac {
    final int frameLen, bits, channels, rate;
    private final int pb, mb, kb;
    private final int[][] res, out;
    private final int[] shifted;
    private byte[] d;
    private int pos, end;

    Alac(byte[] csd) throws Exception {
        int o = 0;
        // the config may be bare (24 bytes), prefixed by version/flags, or wrapped in 'frma' + 'alac' atoms
        for (int i = 0; i + 32 <= csd.length; i++) {
            if (csd[i] == 'a' && csd[i + 1] == 'l' && csd[i + 2] == 'a' && csd[i + 3] == 'c' && csd[i + 4] == 0) {
                o = i + 8;
            }
        }
        if (o == 0 && csd.length == 28) {
            o = 4;
        }
        if (csd.length - o < 24) {
            throw new Exception("ALAC configuration is missing or truncated");
        }
        frameLen = int32(csd, o);
        bits = csd[o + 5] & 255;
        pb = csd[o + 6] & 255;
        mb = csd[o + 7] & 255;
        kb = csd[o + 8] & 255;
        channels = csd[o + 9] & 255;
        rate = int32(csd, o + 20);
        if (frameLen <= 0 || frameLen > 65536 || channels < 1 || channels > 8 || (bits != 16 && bits != 20 && bits != 24 && bits != 32)) {
            throw new Exception("Unsupported ALAC layout");
        }
        res = new int[2][frameLen];
        out = new int[channels][frameLen];
        shifted = new int[frameLen * 2];
    }

    private static int int32(byte[] b, int o) {
        return (b[o] & 255) << 24 | (b[o + 1] & 255) << 16 | (b[o + 2] & 255) << 8 | (b[o + 3] & 255);
    }

    /** Next 32 bits without consuming them (zero padded past the end). */
    private int peek32() {
        int i = pos >>> 3;
        long v = 0;
        for (int k = 0; k < 5; k++) {
            v = v << 8 | (i + k < d.length ? d[i + k] & 255 : 0);
        }
        return (int) (v >>> (8 - (pos & 7)));
    }

    private int read(int n) {
        if (n == 0) {
            return 0;
        }
        int v = peek32() >>> (32 - n);
        pos += n;
        if (pos > end) {
            throw new IllegalStateException("Truncated ALAC packet");
        }
        return v;
    }

    private void entropy(int[] o, int n, int pbl, int maxBits) {
        int m0 = mb, zmode = 0, c = 0, wb = (1 << kb) - 1;
        while (c < n) {
            int k = Math.min(31 - Integer.numberOfLeadingZeros((m0 >>> 9) + 3), kb);
            int pre = Integer.numberOfLeadingZeros(~peek32()), v;
            if (pre >= 9) {
                pos += 9;
                v = read(maxBits);
            } else {
                pos += pre + 1;
                v = pre;
                if (k != 1) {
                    int x = k == 0 ? 0 : peek32() >>> (32 - k);
                    v = pre * ((1 << k) - 1);
                    if (x >= 2) {
                        v += x - 1;
                        pos += k;
                    } else {
                        pos += k - 1;
                    }
                }
            }
            int nd = v + zmode;
            o[c++] = (nd >>> 1) ^ -(nd & 1);
            m0 = pbl * nd + m0 - ((pbl * m0) >> 9);
            if (v > 0xFFFF) {
                m0 = 0xFFFF;
            }
            zmode = 0;
            if ((m0 << 2) < 512 && c < n) {
                zmode = 1;
                k = Integer.numberOfLeadingZeros(m0) - 24 + ((m0 + 16) >> 6);
                int mz = ((1 << k) - 1) & wb;
                pre = Integer.numberOfLeadingZeros(~peek32());
                int run;
                if (pre >= 9) {
                    pos += 9;
                    run = read(16);
                } else {
                    pos += pre + 1;
                    int x = k == 0 ? 0 : peek32() >>> (32 - k);
                    if (x < 2) {
                        run = pre * mz;
                        pos += k - 1;
                    } else {
                        run = pre * mz + x - 1;
                        pos += k;
                    }
                }
                if (run > n - c) {
                    throw new IllegalStateException("Bad ALAC zero run");
                }
                for (int j = 0; j < run; j++) {
                    o[c++] = 0;
                }
                if (run >= 65535) {
                    zmode = 0;
                }
                m0 = 0;
            }
            if (pos > end) {
                throw new IllegalStateException("Truncated ALAC packet");
            }
        }
    }

    private static void predict(int[] in, int[] o, int n, int[] co, int na, int chanBits, int shift) {
        int cs = 32 - chanBits;
        if (na == 0) {
            System.arraycopy(in, 0, o, 0, n);
            return;
        }
        o[0] = in[0];
        if (na == 31) {
            for (int j = 1; j < n; j++) {
                o[j] = (in[j] + o[j - 1]) << cs >> cs;
            }
            return;
        }
        for (int j = 1; j <= na && j < n; j++) {
            o[j] = (in[j] + o[j - 1]) << cs >> cs;
        }
        int half = shift > 0 ? 1 << (shift - 1) : 0;
        for (int j = na + 1; j < n; j++) {
            int top = o[j - na - 1], sum = 0;
            for (int k = 0; k < na; k++) {
                sum += co[k] * (o[j - 1 - k] - top);
            }
            int del = in[j], sg = Integer.signum(del);
            o[j] = (del + top + ((sum + half) >> shift)) << cs >> cs;
            if (sg != 0) {
                for (int k = na - 1; k >= 0; k--) {
                    int dd = top - o[j - 1 - k];
                    int s = Integer.signum(dd) * sg;
                    co[k] = (short) (co[k] - s);
                    del -= (na - k) * ((s * dd) >> shift);
                    if (sg > 0 ? del <= 0 : del >= 0) {
                        break;
                    }
                }
            }
        }
    }

    /** Decodes one packet into out(); returns the number of sample frames. */
    int decode(byte[] packet, int len) {
        d = packet;
        pos = 0;
        end = len * 8;
        int ch = 0, frames = 0;
        while (ch < channels && pos + 3 <= end) {
            int tag = read(3);
            if (tag == 7) {
                break;
            }
            if (tag == 4) {                       // data stream element: skip
                read(4);
                boolean align = read(1) == 1;
                int c = read(8);
                if (c == 255) {
                    c += read(8);
                }
                if (align) {
                    pos = (pos + 7) & ~7;
                }
                pos += c * 8;
                continue;
            }
            if (tag == 6) {                       // fill element: skip
                int c = read(4);
                if (c == 15) {
                    c += read(8) - 1;
                }
                pos += c * 8;
                continue;
            }
            if (tag != 0 && tag != 1 && tag != 3) {
                throw new IllegalStateException("Unsupported ALAC element " + tag);
            }
            int n = tag == 1 ? 2 : 1;
            if (ch + n > channels) {
                throw new IllegalStateException("ALAC channel count mismatch");
            }
            read(4);
            read(12);
            boolean partial = read(1) == 1;
            int bytesShifted = read(2);
            boolean escape = read(1) == 1;
            int num = frameLen;
            if (partial) {
                num = read(16) << 16;
                num |= read(16);
            }
            if (num < 0 || num > frameLen) {
                throw new IllegalStateException("Bad ALAC frame size");
            }
            frames = num;
            if (escape) {
                for (int i = 0; i < num; i++) {
                    for (int c = 0; c < n; c++) {
                        out[ch + c][i] = read(bits) << (32 - bits) >> (32 - bits);
                    }
                }
            } else {
                int shift = bytesShifted * 8;
                int chanBits = bits - shift + (n - 1);
                int mixBits = read(8), mixRes = (byte) read(8);
                int[] mode = new int[n], den = new int[n], pbf = new int[n];
                int[][] co = new int[n][];
                for (int c = 0; c < n; c++) {
                    mode[c] = read(4);
                    den[c] = read(4);
                    pbf[c] = read(3);
                    co[c] = new int[read(5)];
                    for (int k = 0; k < co[c].length; k++) {
                        co[c][k] = (short) read(16);
                    }
                }
                int shiftAt = pos;
                pos += shift * n * num;
                for (int c = 0; c < n; c++) {
                    entropy(res[c], num, pb * pbf[c] / 4, chanBits);
                    if (mode[c] != 0) {
                        predict(res[c], res[c], num, null, 31, chanBits, 0);
                    }
                    predict(res[c], out[ch + c], num, co[c], co[c].length, chanBits, den[c]);
                }
                if (n == 2 && mixRes != 0) {
                    int[] u = out[ch], v = out[ch + 1];
                    for (int i = 0; i < num; i++) {
                        int l = u[i] + v[i] - ((mixRes * v[i]) >> mixBits);
                        u[i] = l;
                        v[i] = l - v[i];
                    }
                }
                if (shift > 0) {
                    int resume = pos;
                    pos = shiftAt;
                    for (int i = 0; i < num * n; i++) {
                        shifted[i] = read(shift);
                    }
                    pos = resume;
                    for (int i = 0; i < num; i++) {
                        for (int c = 0; c < n; c++) {
                            out[ch + c][i] = out[ch + c][i] << shift | shifted[i * n + c];
                        }
                    }
                }
            }
            ch += n;
        }
        if (ch != channels) {
            throw new IllegalStateException("Incomplete ALAC packet");
        }
        return frames;
    }

    /** Decoded samples of one channel, right-justified at the file's bit depth. ALAC stores C first for 3+ channels: L,R come first here. */
    int[] out(int c) {
        return out[channels > 2 && c < 3 ? (c + 1) % 3 : c];
    }
}
