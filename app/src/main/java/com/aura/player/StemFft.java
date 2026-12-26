package com.aura.player;

import java.nio.FloatBuffer;

/**
 * OG68: HTDemucs STFT / iSTFT by FFT (the model used to carry these as 4096 x 4098 dense matrices). Matches torch.stft with n_fft 4096,
 * hop 1024, periodic Hann, normalized, plus demucs' padding and frame trimming. Pure Java; every buffer is allocated once.
 */
final class StemFft {
    static final int N = 4096, HOP = 1024, BINS = N / 2, PAD = HOP / 2 * 3;

    final int seg, frames;
    private final double[] win = new double[N], cos = new double[N / 2], sin = new double[N / 2], re = new double[N], im = new double[N];
    private final int[] rev = new int[N];
    private final float[] windowSum, padL, padR, outL, outR;
    private final float[][] bins;                    // one stem's spectrum on the heap: faster than per-item buffer reads

    StemFft(int seg) {
        this.seg = seg;
        frames = (seg + HOP - 1) / HOP;
        for (int i = 0; i < N; i++) {
            win[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / N);
            rev[i] = Integer.reverse(i) >>> (32 - Integer.numberOfTrailingZeros(N));
        }
        for (int i = 0; i < N / 2; i++) {
            cos[i] = Math.cos(2 * Math.PI * i / N);
            sin[i] = Math.sin(2 * Math.PI * i / N);
        }
        int total = (frames + 3) * HOP + N;
        windowSum = new float[total];
        for (int f = 0; f < frames + 4; f++) {
            for (int i = 0; i < N; i++) {
                windowSum[f * HOP + i] += (float) (win[i] * win[i]);
            }
        }
        padL = new float[frames * HOP + 2 * PAD + N];
        padR = new float[padL.length];
        outL = new float[total];
        outR = new float[total];
        bins = new float[4][BINS * frames];
    }

    /** Reflect padding without repeating the edge sample (numpy / torch "reflect"). */
    private static int reflect(int i, int n) {
        if (i < 0) {
            i = -i;
        }
        return i < n ? i : 2 * (n - 1) - i;
    }

    private void fft(boolean inverse) {
        for (int i = 0; i < N; i++) {
            int j = rev[i];
            if (j > i) {
                double t = re[i];
                re[i] = re[j];
                re[j] = t;
                t = im[i];
                im[i] = im[j];
                im[j] = t;
            }
        }
        for (int len = 2; len <= N; len <<= 1) {
            int half = len >> 1, step = N / len;
            for (int i = 0; i < N; i += len) {
                for (int k = 0; k < half; k++) {
                    double wr = cos[k * step], wi = inverse ? sin[k * step] : -sin[k * step];
                    int a = i + k, b = a + half;
                    double vr = re[b] * wr - im[b] * wi, vi = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - vr;
                    im[b] = im[a] - vi;
                    re[a] += vr;
                    im[a] += vi;
                }
            }
        }
    }

    /** planar [L x seg, R x seg] -> spec [L.re, L.im, R.re, R.im][BINS][frames]. Both channels share one complex FFT. */
    void forward(float[] planar, FloatBuffer spec) {
        int inner = frames * HOP + 2 * PAD;           // signal length after demucs' padding
        for (int i = 0; i < inner + N; i++) {
            int j = reflect(reflect(i - N / 2, inner) - PAD, seg);
            padL[i] = planar[j];
            padR[i] = planar[seg + j];
        }
        int plane = BINS * frames;
        for (int t = 0; t < frames; t++) {
            int at = (t + 2) * HOP;                    // demucs drops the first two frames
            for (int i = 0; i < N; i++) {
                re[i] = padL[at + i] * win[i];
                im[i] = padR[at + i] * win[i];
            }
            fft(false);
            for (int k = 0; k < BINS; k++) {
                int m = (N - k) & (N - 1), o = k * frames + t;
                double s = 0.5 / 64;                   // 64 = sqrt(N): torch "normalized"
                spec.put(o, (float) ((re[k] + re[m]) * s));
                spec.put(plane + o, (float) ((im[k] - im[m]) * s));
                spec.put(2 * plane + o, (float) ((im[k] + im[m]) * s));
                spec.put(3 * plane + o, (float) ((re[m] - re[k]) * s));
            }
        }
    }

    /**
     * stems[s] (planar) = model time branch wave[s] + iSTFT(spec[s]).
     * spec is [4 stems][4][BINS][frames], wave is [4 stems][2][seg].
     */
    void inverse(FloatBuffer spec, FloatBuffer wave, float[][] stems) {
        int plane = BINS * frames, start = N / 2 + PAD;
        for (int s = 0; s < stems.length; s++) {
            FloatBuffer v = spec.duplicate();
            v.position(s * 4 * plane);
            for (int c = 0; c < 4; c++) {
                v.get(bins[c]);
            }
            java.util.Arrays.fill(outL, 0f);
            java.util.Arrays.fill(outR, 0f);
            for (int t = 0; t < frames; t++) {
                for (int k = 0; k < BINS; k++) {
                    int o = k * frames + t;
                    double lr = bins[0][o], li = k == 0 ? 0 : bins[1][o], rr = bins[2][o], ri = k == 0 ? 0 : bins[3][o];
                    re[k] = lr - ri;
                    im[k] = li + rr;
                    if (k > 0) {
                        re[N - k] = lr + ri;
                        im[N - k] = rr - li;
                    }
                }
                re[BINS] = 0;
                im[BINS] = 0;
                fft(true);
                int at = (t + 2) * HOP;
                double scale = 64.0 / N;
                for (int i = 0; i < N; i++) {
                    outL[at + i] += (float) (re[i] * scale * win[i]);
                    outR[at + i] += (float) (im[i] * scale * win[i]);
                }
            }
            FloatBuffer w = wave.duplicate();
            w.position(s * 2 * seg);
            w.get(stems[s], 0, 2 * seg);
            for (int i = 0; i < seg; i++) {
                stems[s][i] += outL[start + i] / windowSum[start + i];
                stems[s][seg + i] += outR[start + i] / windowSum[start + i];
            }
        }
    }
}
