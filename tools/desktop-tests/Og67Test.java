package com.aura.player;

import java.util.Random;

public class Og67Test {
    static int checks;

    static void ok(boolean c, String what) {
        checks++;
        if (!c) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        // contrast: any foreground on any background ends up readable; already readable colours are untouched
        Random r = new Random(7);
        for (int i = 0; i < 200000; i++) {
            int fg = 0xFF000000 | r.nextInt(1 << 24), bg = 0xFF000000 | r.nextInt(1 << 24);
            for (float min : new float[]{Contrast.GRID, Contrast.LINE, 4.5f}) {
                int c = Contrast.readable(fg, bg, min);
                ok(Contrast.ratio(c, bg) >= min - 1e-6, "contrast");
                if (Contrast.ratio(fg, bg) >= min) {
                    ok(c == fg, "unchanged");
                }
            }
        }

        // 3D FFT: a 1 kHz full-scale sine peaks in the band that holds 1 kHz, near 0 dBFS
        for (int n : new int[]{2048, 4096, 8192, 16384}) {
            float[] pcm = new float[n], row = new float[160];
            for (int i = 0; i < n; i++) {
                pcm[i] = (float) Math.sin(2 * Math.PI * 1000 * i / 48000.0);
            }
            new S3Math(n).row(pcm, 48000, row, -90);
            int best = 0;
            for (int i = 1; i < row.length; i++) {
                if (row[i] > row[best]) {
                    best = i;
                }
            }
            double f = 20 * Math.pow(1200, (best + 0.5) / row.length);
            ok(f > 930 && f < 1075, "peak at " + f);
            ok(row[best] > 0.97f, "level " + row[best]);
        }

        // overlap-add: with a model that returns in/4 per stem the stems must add back to the input, sample for sample
        for (long total : new long[]{1, 500, 1000, 1001, 1750, 5000, 5003}) {
            for (int overlap : new int[]{250, 500}) {
                final float[] src = new float[(int) total * 2];
                for (int i = 0; i < src.length; i++) {
                    src[i] = r.nextFloat() - 0.5f;
                }
                final float[] sum = new float[src.length];
                final int[] at = new int[4];
                StemDsp.separate((frame, dst, k) -> {
                    int m = (int) Math.min(k, Math.min(97, total - frame));   // short reads on purpose
                    System.arraycopy(src, (int) frame * 2, dst, 0, m * 2);
                    return m;
                }, total, 1000, overlap, 0f, 0.3f, (in, o) -> {
                    for (float[] stem : o) {
                        for (int i = 0; i < in.length; i++) {
                            stem[i] = in[i] / 4;
                        }
                    }
                }, (stem, block, m) -> {
                    for (int i = 0; i < m * 2; i++) {
                        sum[at[stem] * 2 + i] += block[i];
                    }
                    at[stem] += m;
                }, null);
                for (int k = 0; k < 4; k++) {
                    ok(at[k] == total, "length " + at[k] + " of " + total);
                }
                for (int i = 0; i < src.length; i++) {
                    ok(Math.abs(sum[i] - src[i]) < 1e-4f, "reconstruct " + total + "/" + overlap + " at " + i);
                }
            }
        }

        // resampler: length, pitch and level of a 1 kHz sine, fed in uneven blocks
        for (int rate : new int[]{22050, 44100, 48000, 96000, 192000, 384000}) {
            StemDsp.Resampler rs = new StemDsp.Resampler(rate, StemDsp.RATE);
            java.util.List<float[]> parts = new java.util.ArrayList<>();
            int done = 0;
            while (done < rate) {
                int k = Math.min(rate - done, 1 + r.nextInt(9000));
                float[] in = new float[k * 2];
                for (int i = 0; i < k; i++) {
                    in[i * 2] = in[i * 2 + 1] = (float) (0.5 * Math.sin(2 * Math.PI * 1000 * (done + i) / (double) rate));
                }
                parts.add(rs.push(in, k));
                done += k;
            }
            parts.add(rs.flush());
            int len = 0;
            for (float[] p : parts) {
                len += p.length / 2;
            }
            ok(Math.abs(len - StemDsp.RATE) <= 1, "resampled length " + len + " from " + rate);
            int i = 0;
            double worst = 0;
            for (float[] p : parts) {
                for (int j = 0; j < p.length; j += 2, i++) {
                    if (i > 200 && i < len - 200) {
                        worst = Math.max(worst, Math.abs(p[j] - 0.5 * Math.sin(2 * Math.PI * 1000 * i / 44100.0)));
                    }
                }
            }
            ok(worst < 0.01, "resample error " + worst + " from " + rate);
        }

        // mute / solo
        float[] g = StemDsp.gains(new float[]{0, 0, -30, 6}, new boolean[4], new boolean[4]);
        ok(g[0] == 1 && g[2] == 0 && Math.abs(g[3] - 1.995f) < 0.01f, "gains");
        g = StemDsp.gains(new float[4], new boolean[]{true, false, false, false}, new boolean[]{true, true, false, false});
        ok(g[0] == 0 && g[1] == 1 && g[2] == 0 && g[3] == 0, "solo + mute");
        ok(StemDsp.wavHeader(10).length == 44, "header");
        System.out.println("ALL OG67 TESTS PASSED (" + checks + " checks)");
    }
}
