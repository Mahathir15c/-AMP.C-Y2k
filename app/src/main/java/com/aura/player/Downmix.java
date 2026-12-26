package com.aura.player;

/** 18.6: standard (ITU-R BS.775 style) stereo fold-down used for multichannel files while AMP360 is off. Pure Java. */
final class Downmix {
    private Downmix() {
    }

    static int defaultMask(int ch) {
        int[] m = {0, 0x4, 0x3, 0x7, 0x33, 0x37, 0x3F, 0x70F, 0x63F};
        return ch < m.length ? m[ch] : ch == 10 ? 0x563F : ch == 12 ? 0x2D63F : (int) ((1L << Math.min(ch, 32)) - 1);
    }

    static float[] stereo(float[] in, int ch, int mask) {
        if (mask == 0) mask = defaultMask(ch);
        float[] gl = new float[ch], gr = new float[ch];
        int m = mask;
        final float h = 0.7071f;
        for (int c = 0; c < ch; c++) {
            int bit = m & -m;
            m &= m - 1;
            if (bit == 0x1) gl[c] = 1;
            else if (bit == 0x2) gr[c] = 1;
            else if (bit == 0x4 || bit == 0x100 || bit == 0x800) gl[c] = gr[c] = h;
            else if (bit == 0x8) gl[c] = gr[c] = 0;
            else if (bit == 0x10 || bit == 0x40 || bit == 0x200 || bit == 0x1000 || bit == 0x8000) gl[c] = h;
            else if (bit == 0x20 || bit == 0x80 || bit == 0x400 || bit == 0x4000 || bit == 0x20000) gr[c] = h;
        }
        float sl = 0, sr = 0;
        for (int c = 0; c < ch; c++) { sl += gl[c]; sr += gr[c]; }
        float norm = 1f / Math.max(1f, Math.max(sl, sr) * 0.6f);
        int frames = in.length / ch;
        float[] out = new float[frames * 2];
        for (int f = 0; f < frames; f++) {
            float l = 0, r = 0;
            for (int c = 0; c < ch; c++) {
                float v = in[f * ch + c];
                l += gl[c] * v;
                r += gr[c] * v;
            }
            out[2 * f] = Math.max(-1f, Math.min(1f, l * norm));
            out[2 * f + 1] = Math.max(-1f, Math.min(1f, r * norm));
        }
        return out;
    }
}
