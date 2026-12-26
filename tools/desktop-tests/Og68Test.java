package com.aura.player;

import java.nio.FloatBuffer;
import java.util.Random;

public class Og68Test {
    static void ok(boolean c, String what) {
        if (!c) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        ok(StemDsp.SHORT_SEGMENT % 256 == StemDsp.SEGMENT % 256, "short segment must match the graph's traced padding");
        Random r = new Random(3);
        for (int seg : new int[]{StemDsp.SHORT_SEGMENT, StemDsp.SEGMENT}) {
            StemFft f = new StemFft(seg);
            float[] x = new float[seg * 2];
            for (int i = 0; i < seg; i++) {       // band-limited, so dropping the Nyquist bin loses nothing
                x[i] = (float) (0.4 * Math.sin(2 * Math.PI * 440 * i / 44100.0));
                x[seg + i] = (float) (0.3 * Math.sin(2 * Math.PI * 1234 * i / 44100.0));
            }
            int plane = StemFft.BINS * f.frames;
            FloatBuffer spec = FloatBuffer.allocate(4 * plane);
            f.forward(x, spec);
            // one frame against a direct DFT of the padded signal (frame 10 lies inside the track)
            int t = 10, at = (t + 2) * StemFft.HOP - StemFft.N / 2 - StemFft.PAD;
            for (int k : new int[]{0, 41, 115, 700, 2047}) {
                double re = 0, im = 0;
                for (int i = 0; i < StemFft.N; i++) {
                    double v = x[at + i] * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / StemFft.N));
                    re += v * Math.cos(2 * Math.PI * k * i / StemFft.N);
                    im -= v * Math.sin(2 * Math.PI * k * i / StemFft.N);
                }
                ok(Math.abs(spec.get(k * f.frames + t) - re / 64) < 1e-4, "re " + k);
                ok(Math.abs(spec.get(plane + k * f.frames + t) - im / 64) < 1e-4, "im " + k);
            }
            // round trip: stem s gets the mix spectrum plus a constant time branch of s / 10
            FloatBuffer out = FloatBuffer.allocate(16 * plane), wave = FloatBuffer.allocate(8 * seg);
            for (int s = 0; s < 4; s++) {
                for (int i = 0; i < 4 * plane; i++) {
                    out.put(s * 4 * plane + i, spec.get(i));
                }
                for (int i = 0; i < 2 * seg; i++) {
                    wave.put(s * 2 * seg + i, s / 10f);
                }
            }
            float[][] stems = new float[4][2 * seg];
            f.inverse(out, wave, stems);
            for (int s = 0; s < 4; s++) {
                for (int i = 8192; i < seg - 8192; i += 7) {
                    ok(Math.abs(stems[s][i] - s / 10f - x[i]) < 2e-3, "round trip L " + i);
                    ok(Math.abs(stems[s][seg + i] - s / 10f - x[seg + i]) < 2e-3, "round trip R " + i);
                }
            }
        }
        System.out.println("ALL OG68 TESTS PASSED");
    }
}
