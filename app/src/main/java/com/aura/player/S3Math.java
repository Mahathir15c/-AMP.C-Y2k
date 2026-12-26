package com.aura.player;

/** OG67: FFT and log-frequency banding for Spectrum 3D. Pure Java (desktop-tested). */
final class S3Math {
    final int n;
    private final float[] win, re, im, cos, sin;
    private final int[] rev;
    private final float norm;

    S3Math(int n) {
        this.n = n;
        win = new float[n];
        re = new float[n];
        im = new float[n];
        cos = new float[n / 2];
        sin = new float[n / 2];
        rev = new int[n];
        double sum = 0;
        for (int i = 0; i < n; i++) {
            win[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / n));
            sum += win[i];
        }
        norm = (float) (2.0 / sum);
        for (int i = 0; i < n / 2; i++) {
            cos[i] = (float) Math.cos(2 * Math.PI * i / n);
            sin[i] = (float) -Math.sin(2 * Math.PI * i / n);
        }
        int bits = Integer.numberOfTrailingZeros(n);
        for (int i = 0; i < n; i++) {
            rev[i] = Integer.reverse(i) >>> (32 - bits);
        }
    }

    /**
     * Fills out[] (values 0..1, spanning floorDb..0 dBFS) with log-spaced bands from 20 Hz to Nyquist.
     * Wide bands take the loudest bin; narrow low bands interpolate between bins.
     */
    void row(float[] pcm, int rate, float[] out, float floorDb) {
        for (int i = 0; i < n; i++) {
            re[rev[i]] = pcm[i] * win[i];
            im[i] = 0;
        }
        for (int len = 2; len <= n; len <<= 1) {
            int half = len >> 1, step = n / len;
            for (int s = 0; s < n; s += len) {
                for (int k = 0; k < half; k++) {
                    float c = cos[k * step], d = sin[k * step];
                    int a = s + k, b = a + half;
                    float tr = re[b] * c - im[b] * d, ti = re[b] * d + im[b] * c;
                    re[b] = re[a] - tr;
                    im[b] = im[a] - ti;
                    re[a] += tr;
                    im[a] += ti;
                }
            }
        }
        double ny = rate / 2.0, lo = Math.log(20.0), span = Math.log(ny) - lo;
        for (int i = 0; i < out.length; i++) {
            double b0 = Math.exp(lo + span * i / out.length) * n / rate, b1 = Math.exp(lo + span * (i + 1) / out.length) * n / rate;
            float m;
            if (b1 - b0 < 1.0) {
                double mid = (b0 + b1) / 2;
                int k = Math.min(n / 2 - 1, (int) mid);
                float f = (float) (mid - k);
                m = mag(k) * (1 - f) + mag(k + 1) * f;
            } else {
                m = 0;
                for (int k = (int) b0, e = Math.min(n / 2, (int) Math.ceil(b1)); k <= e; k++) {
                    m = Math.max(m, mag(k));
                }
            }
            float db = 20f * (float) Math.log10(m * norm + 1e-9f);
            out[i] = Math.max(0f, Math.min(1f, (db - floorDb) / -floorDb));
        }
    }

    private float mag(int k) {
        return (float) Math.sqrt(re[k] * re[k] + im[k] * im[k]);
    }
}
