package com.aura.player;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Paths;

/** 10.9: FLAC MD5 check of Integ.FileCheck against real FLAC files. Args: dir (holding tN.flac and tN.pcm = decoded int32 LE, made by python soundfile). Needs android.jar on the class path (Integ imports Context). */
public class IntegTest {
    static int fail = 0, ok = 0;

    static void check(boolean c, String m) {
        if (c) {
            ok++;
        } else {
            fail++;
            System.out.println("FAIL: " + m);
        }
    }

    static Integ.FileCheck run(String dir, int bits, int tamper) throws Exception {
        byte[] h = Files.readAllBytes(Paths.get(dir, "t" + bits + ".flac"));
        Integ.parseHeader(h, 42);
        byte[] pcm = Files.readAllBytes(Paths.get(dir, "t" + bits + ".pcm"));
        ByteBuffer bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int n = pcm.length / 4;
        float[] f = new float[n];
        double scale = bits == 16 ? 32768.0 : 8388608.0;
        for (int i = 0; i < n; i++) {
            int v = bb.getInt(i * 4);
            if (i == tamper) {
                v += 1;
            }
            f[i] = (float) (v / scale);
        }
        Integ.FileCheck c = new Integ.FileCheck(44100, 2);
        for (int off = 0; off < n; off += 8192) {
            int len = Math.min(8192, n - off);
            float[] blk = java.util.Arrays.copyOfRange(f, off, off + len);
            c.add(blk, len / 2);
        }
        c.finish();
        return c;
    }

    public static void main(String[] a) throws Exception {
        for (int bits : new int[]{16, 24}) {
            Integ.FileCheck c = run(a[0], bits, -1);
            check(Integ.pBits == bits && Integ.pCh == 2 && Integ.pTotal == 132300, bits + "-bit header " + Integ.pBits + " " + Integ.pCh + " " + Integ.pTotal);
            check(c.md5Possible, bits + " md5 possible: " + c.md5Why);
            check(c.md5State() == 1, bits + "-bit MD5 matches the stored one (" + c.md5Got() + " vs " + (Integ.pMd5 == null ? "none" : c.md5Want()) + ")");
            check(c.frames == 132300, "frames " + c.frames);
            Integ.FileCheck t = run(a[0], bits, 5000);
            check(t.md5State() == -1, bits + "-bit tampered sample is detected");
        }
        // non-FLAC header leaves nothing to compare
        Integ.parseHeader(new byte[64], 64);
        Integ.FileCheck n = new Integ.FileCheck(44100, 2);
        check(!n.md5Possible && n.md5State() == 0, "no checksum for non-FLAC");
        // synthetic faults: a jump, a dropout inside the music, clipping
        Integ.parseHeader(new byte[64], 64);
        Integ.FileCheck s = new Integ.FileCheck(48000, 2);
        float[] x = new float[48000 * 2];
        for (int i = 0; i < 48000; i++) {
            float v = (float) (0.3 * Math.sin(2 * Math.PI * 440 * i / 48000.0));
            x[2 * i] = v;
            x[2 * i + 1] = v * 0.5f;
        }
        for (int i = 10000; i < 10600; i++) {
            x[2 * i] = 0;
            x[2 * i + 1] = 0;          // 12.5 ms dropout
        }
        x[2 * 20000] = 1.0f;
        x[2 * 20001] = -1.0f;          // hard jump 2.0
        for (int i = 30000; i < 30005; i++) {
            x[2 * i] = 1.0f;           // clipping run
        }
        s.add(x, 48000);
        s.finish();
        check(s.dropouts == 1, "dropouts " + s.dropouts);
        check(s.jumps >= 1, "jumps " + s.jumps);
        check(s.clipRuns == 1, "clip runs " + s.clipRuns);
        check(s.level() == 2, "level " + s.level());
        System.out.println(fail == 0 ? "ALL INTEGRITY TESTS PASSED (" + ok + " checks)" : fail + " FAILED, " + ok + " passed");
        if (fail != 0) {
            System.exit(1);
        }
    }
}
