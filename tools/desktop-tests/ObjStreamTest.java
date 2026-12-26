package com.aura.player;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

/** compile with ObjStream, Adm, Wav. usage: ObjStreamTest <oadec binary> <fixtures/atmos folder> */
public class ObjStreamTest {
    static int fails;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) fails++;
    }

    static long[] run(File bin, String path, StringBuilder msg) throws Exception {
        try (InputStream in = new FileInputStream(path); ObjStream s = new ObjStream(bin, b -> Math.max(0, in.read(b, 0, 777)))) {
            float[] buf = new float[2048 * ObjStream.CHANNELS];
            long frames = 0;
            double energy = 0;
            boolean finite = true;
            int n;
            while ((n = s.read(buf)) > 0) {
                frames += n;
                for (int i = 0; i < n * ObjStream.CHANNELS; i++) {
                    finite &= Float.isFinite(buf[i]);
                    energy += buf[i] * buf[i];
                }
            }
            msg.append(s.message());
            return new long[]{frames, energy > 0 ? 1 : 0, finite ? 1 : 0};
        }
    }

    static void fixture(File bin, String atmos, String plain, int objects) throws Exception {
        System.out.println("== " + new File(atmos).getName());
        StringBuilder m = new StringBuilder();
        long[] r = run(bin, atmos, m);
        check(r[0] > 48000 && r[1] == 1 && r[2] == 1, "object stream renders to 7.1.4: " + r[0] + " frames");
        m.setLength(0);
        r = run(bin, plain, m);
        check(r[0] == 0 && m.length() > 0, "stream without objects is refused (" + m + ")");
        try (InputStream in = new FileInputStream(atmos)) {   // closing early must not hang
            ObjStream s = new ObjStream(bin, b -> Math.max(0, in.read(b)));
            s.read(new float[12 * 100]);
            long t = System.currentTimeMillis();
            s.close();
            check(System.currentTimeMillis() - t < 3000, "early close returns");
        }
        File base = File.createTempFile("objadm", "");
        try (InputStream in = new FileInputStream(atmos)) {
            String err = ObjStream.exportAdm(bin, b -> Math.max(0, in.read(b)), base, () -> false);
            check(err == null, "full-object ADM export " + (err == null ? "" : err));
        }
        File wav = new File(base.getPath() + ".wav");
        try (FileInputStream in = new FileInputStream(wav)) {
            Wav w = Wav.parse(in.getChannel());
            Adm adm = Adm.load(in.getChannel(), w);
            check(adm != null && adm.beds == 10 && adm.objects == objects, "ADM parses: " + (adm == null ? "no" : adm.beds + " bed + " + adm.objects + " objects, " + w.ch + " tracks"));
            if (adm != null) {
                float[] first = new float[w.ch * Adm.STRIDE], now = new float[w.ch * Adm.STRIDE];
                adm.at(0.05, first);
                boolean moved = false;
                for (double t = 0.1; t < w.durationMs() / 1000.0; t += 0.05) {
                    adm.at(t, now);
                    for (int i = 0; i < now.length; i++) moved |= Math.abs(now[i] - first[i]) > 0.05f;
                }
                check(moved, "object positions change over time");
            }
        }
        wav.delete();
        base.delete();
    }

    public static void main(String[] a) throws Exception {
        if (a.length != 2 || !new File(a[0]).canExecute() || !new File(a[1], "authored-scene.ec3").isFile()) {
            System.out.println("FAIL usage: ObjStreamTest <oadec binary> <tools/desktop-tests/fixtures/atmos>");
            System.exit(2);
        }
        File bin = new File(a[0]);
        String plain = new File(a[1], "mlp-51-96k.mlp").getPath();
        fixture(bin, new File(a[1], "authored-scene.mlp").getPath(), plain, 11);
        fixture(bin, new File(a[1], "authored-scene.ec3").getPath(), plain, 15);
        System.out.println(fails == 0 ? "ALL OBJECT STREAM TESTS PASSED" : "OBJECT STREAM TESTS FAILED");
        System.exit(fails);
    }
}
