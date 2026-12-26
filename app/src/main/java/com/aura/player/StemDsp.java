package com.aura.player;

import java.io.IOException;

/** OG68 STEM Lab signal pipeline: resampling, chunking, normalisation and overlap-add. Pure Java (desktop-tested). */
final class StemDsp {
    static final int RATE = 44100;
    static final int SEGMENT = 343980;   // 7.8 s, the length htdemucs was trained on
    static final int SHORT_SEGMENT = 171948;   // 3.9 s for Low memory; must equal SEGMENT modulo 256 (traced padding in the graph)
    static final int STEMS = 4;          // model order: drums, bass, other, vocals

    private StemDsp() {
    }

    interface Source {
        /** Reads interleaved stereo frames starting at 'frame'; returns the number read. */
        int read(long frame, float[] dst, int frames) throws IOException;
    }

    interface Model {
        /** in: planar [L x seg, R x seg]. Fills stems[stem] as planar L, R. Both arrays are reused between chunks. */
        void run(float[] in, float[][] stems) throws Exception;
    }

    interface Out {
        void write(int stem, float[] interleaved, int frames) throws IOException;
    }

    interface Progress {
        boolean cancelled();

        void step(int done, int total);
    }

    static int chunks(long total, int seg, int overlap) {
        if (total <= seg) {
            return 1;
        }
        int stride = seg - overlap;
        return (int) ((total - seg + stride - 1) / stride) + 1;
    }

    /**
     * Separates a track chunk by chunk with bounded memory: each chunk is cross-faded into its neighbours with a linear window, weights are
     * normalised, and frames no later chunk can touch are written out at once.
     */
    static void separate(Source src, long total, int seg, int overlap, float mean, float std, Model model, Out out, Progress p) throws Exception {
        int stride = seg - overlap, n = chunks(total, seg, overlap);
        float[] win = new float[seg];
        for (int i = 0; i < seg; i++) {
            win[i] = Math.min(1f, Math.min(i + 1, seg - i) / (float) (overlap + 1));
        }
        float[][] acc = new float[STEMS][seg * 2];
        float[] weight = new float[seg], in = new float[seg * 2], planar = new float[seg * 2], part = new float[seg * 2], block = new float[seg * 2];
        float[][] res = new float[STEMS][seg * 2];
        float inv = 1f / Math.max(1e-5f, std), s = Math.max(1e-5f, std);
        for (int c = 0; c < n; c++) {
            if (p != null && p.cancelled()) {
                throw new InterruptedException("Cancelled");
            }
            long start = (long) c * stride;
            int len = (int) Math.min(seg, total - start);
            int got = 0;
            while (got < len) {
                int r = src.read(start + got, got == 0 ? in : part, len - got);
                if (r <= 0) {
                    break;
                }
                if (got > 0) {
                    System.arraycopy(part, 0, in, got * 2, r * 2);
                }
                got += r;
            }
            for (int i = 0; i < seg; i++) {
                planar[i] = i < got ? (in[i * 2] - mean) * inv : 0f;
                planar[seg + i] = i < got ? (in[i * 2 + 1] - mean) * inv : 0f;
            }
            model.run(planar, res);
            for (int i = 0; i < len; i++) {
                float w = win[i];
                weight[i] += w;
                for (int k = 0; k < STEMS; k++) {
                    acc[k][i * 2] += (res[k][i] * s + mean) * w;
                    acc[k][i * 2 + 1] += (res[k][seg + i] * s + mean) * w;
                }
            }
            int emit = c == n - 1 ? len : stride;
            for (int k = 0; k < STEMS; k++) {
                for (int i = 0; i < emit; i++) {
                    block[i * 2] = acc[k][i * 2] / weight[i];
                    block[i * 2 + 1] = acc[k][i * 2 + 1] / weight[i];
                }
                out.write(k, block, emit);
                System.arraycopy(acc[k], emit * 2, acc[k], 0, (seg - emit) * 2);
                java.util.Arrays.fill(acc[k], (seg - emit) * 2, seg * 2, 0f);
            }
            System.arraycopy(weight, emit, weight, 0, seg - emit);
            java.util.Arrays.fill(weight, seg - emit, seg, 0f);
            if (p != null) {
                p.step(c + 1, n);
            }
        }
    }

    /** Streaming windowed-sinc resampler for interleaved stereo. */
    static final class Resampler {
        private static final int HALF = 24;
        private final double step, cut;
        private float[] buf = new float[1 << 16];
        private int have = HALF;           // leading zeros stand in for the samples before the track
        private double pos = HALF;
        private long inFrames, outFrames;

        private final int phases;          // distinct fractional positions of this rate pair (0 = too many to tabulate)
        private final double[][] taps;

        Resampler(int from, int to) {
            step = from / (double) to;
            cut = Math.min(1.0, to / (double) from) * 0.97;
            int a = from, b = to;
            while (b != 0) {
                int t = a % b;
                a = b;
                b = t;
            }
            phases = to / a <= 4096 && from != to ? to / a : 0;
            taps = phases == 0 ? null : new double[phases + 1][];
        }

        private static double[] kernel(double frac, double cut) {
            double[] h = new double[2 * HALF];
            for (int k = -HALF + 1; k <= HALF; k++) {
                double x = k - frac;
                double sinc = x == 0 ? cut : Math.sin(Math.PI * cut * x) / (Math.PI * x);
                h[k + HALF - 1] = sinc * (0.5 + 0.5 * Math.cos(Math.PI * x / HALF));
            }
            return h;
        }

        /** Returns the output frames (interleaved) produced by these input frames. */
        float[] push(float[] in, int frames) {
            if (step == 1.0) {
                inFrames += frames;
                outFrames += frames;
                return java.util.Arrays.copyOf(in, frames * 2);
            }
            inFrames += frames;
            return run(in, frames, Long.MAX_VALUE);
        }

        float[] flush() {
            if (step == 1.0) {
                return new float[0];
            }
            long want = Math.round(inFrames / step);
            return run(new float[(HALF + (int) Math.ceil(step) + 2) * 2], HALF + (int) Math.ceil(step) + 2, want);
        }

        private float[] run(float[] in, int frames, long limit) {
            if ((have + frames) * 2 > buf.length) {
                buf = java.util.Arrays.copyOf(buf, (have + frames) * 4);
            }
            System.arraycopy(in, 0, buf, have * 2, frames * 2);
            have += frames;
            int max = (int) Math.max(0, (have - HALF - pos) / step) + 2;
            float[] out = new float[max * 2];
            int n = 0;
            while (pos + HALF < have && n < max && outFrames < limit) {
                int c = (int) pos;
                double frac = pos - c, l = 0, r = 0, sum = 0;
                double[] taper;
                if (phases == 0) {
                    taper = kernel(frac, cut);
                } else {
                    int ph = (int) Math.round(frac * phases);
                    if (taps[ph] == null) {
                        taps[ph] = kernel(ph / (double) phases, cut);
                    }
                    taper = taps[ph];
                }
                for (int k = -HALF + 1; k <= HALF; k++) {
                    double h = taper[k + HALF - 1];
                    l += buf[(c + k) * 2] * h;
                    r += buf[(c + k) * 2 + 1] * h;
                    sum += h;
                }
                out[n * 2] = (float) (l / sum);
                out[n * 2 + 1] = (float) (r / sum);
                n++;
                outFrames++;
                pos += step;
            }
            int drop = Math.max(0, (int) pos - HALF);
            drop = Math.min(drop, have);
            System.arraycopy(buf, drop * 2, buf, 0, (have - drop) * 2);
            have -= drop;
            pos -= drop;
            return java.util.Arrays.copyOf(out, n * 2);
        }
    }

    /** 44-byte header of a 32-bit float stereo WAV. */
    static byte[] wavHeader(long frames) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        long data = frames * 8;
        b.put(new byte[]{'R', 'I', 'F', 'F'}).putInt((int) (36 + data)).put(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
        b.putInt(16).putShort((short) 3).putShort((short) 2).putInt(RATE).putInt(RATE * 8).putShort((short) 8).putShort((short) 32);
        b.put(new byte[]{'d', 'a', 't', 'a'}).putInt((int) data);
        return b.array();
    }

    /** Effective linear gain per stem: any solo silences the non-solo stems, mute always wins. */
    static float[] gains(float[] db, boolean[] mute, boolean[] solo) {
        boolean any = false;
        for (boolean s : solo) {
            any |= s;
        }
        float[] g = new float[db.length];
        for (int i = 0; i < db.length; i++) {
            g[i] = mute[i] || (any && !solo[i]) || db[i] <= -30f ? 0f : (float) Math.pow(10, db[i] / 20.0);
        }
        return g;
    }
}
