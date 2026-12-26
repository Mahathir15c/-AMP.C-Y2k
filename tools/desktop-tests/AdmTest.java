package com.aura.player;

import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** javac -d out app/.../{Adm,Downmix,Wav}.java tools/desktop-tests/AdmTest.java && java -cp out com.aura.player.AdmTest [adm-out.wav] */
public class AdmTest {
    static int fails;

    static void check(boolean c, String m) {
        if (!c) { fails++; System.out.println("FAIL " + m); }
    }

    static boolean near(float a, float b) {
        return Math.abs(a - b) < 0.02f;
    }

    public static void main(String[] args) throws Exception {
        String xml = "<?xml version=\"1.0\"?><ebuCoreMain><coreMetadata><format><audioFormatExtended>"
                + "<audioObject audioObjectID=\"AO_1001\" start=\"00:00:00.00000\"><audioTrackUIDRef>ATU_00000002</audioTrackUIDRef></audioObject>"
                + "<audioChannelFormat audioChannelFormatID=\"AC_00011001\"><audioBlockFormat audioBlockFormatID=\"a\"><speakerLabel>RC_LFE</speakerLabel>"
                + "<cartesian>1</cartesian><position coordinate=\"X\">-1</position><position coordinate=\"Y\">1</position><position coordinate=\"Z\">-1</position></audioBlockFormat></audioChannelFormat>"
                + "<audioChannelFormat audioChannelFormatID=\"AC_00031001\">"
                + "<audioBlockFormat rtime=\"00:00:00.00000\" duration=\"00:00:01.00000\"><cartesian>1</cartesian><position coordinate=\"X\">-1</position><position coordinate=\"Y\">0</position><position coordinate=\"Z\">0</position></audioBlockFormat>"
                + "<audioBlockFormat rtime=\"00:00:01.00000\" duration=\"00:00:01.00000\"><cartesian>1</cartesian><position coordinate=\"X\">1</position><position coordinate=\"Y\">0</position><position coordinate=\"Z\">1</position><gain>0.5</gain></audioBlockFormat>"
                + "</audioChannelFormat></audioFormatExtended></format></coreMetadata></ebuCoreMain>";
        ByteBuffer chna = ByteBuffer.allocate(4 + 80).order(ByteOrder.LITTLE_ENDIAN);
        chna.putShort((short) 2).putShort((short) 2);
        String[][] e = {{"ATU_00000001", "AT_00011001_01"}, {"ATU_00000002", "AT_00031001_01"}};
        for (int i = 0; i < 2; i++) {
            chna.position(4 + i * 40);
            chna.putShort((short) (i + 1)).put(e[i][0].getBytes()).put(e[i][1].getBytes()).put("AP_00031001".getBytes());
        }
        Adm a = Adm.parse(chna.array(), xml.getBytes("UTF-8"), 2);
        check(a != null && a.beds == 1 && a.objects == 1, "counts");
        float[] p = new float[12];
        a.at(0.5, p);
        check(p[5] == 1, "lfe flag");
        check(near(p[6], -1) && near(p[8], 0), "object starts left " + p[6]);
        a.at(1.5, p);
        check(near(p[6], 0) && near(p[8], 0.5f) && near(p[9], 0.75f), "object halfway " + p[6] + " " + p[8] + " " + p[9]);
        a.at(5, p);
        check(near(p[6], 1) && near(p[8], 1), "object end");
        a.at(0.2, p);
        check(near(p[6], -1), "seek back");
        check(near(Adm.polar(30, 0)[0], -1) && near(Adm.polar(30, 0)[1], 1) && near(Adm.polar(-90, 0)[0], 1) && near(Adm.polar(180, 0)[1], -1), "polar");
        check(Math.abs(Adm.time("00:01:02.24000S48000") - 62.5) < 1e-9, "fraction time " + Adm.time("00:01:02.24000S48000"));
        boolean refused = false;
        try {
            Adm.parse(chna.array(), "<!DOCTYPE x [<!ENTITY a \"b\">]><x/>".getBytes(), 2);
        } catch (Exception ex) {
            refused = true;
        }
        check(refused, "DOCTYPE refused");

        float[] six = {0, 0, 1, 0, 0, 0};
        float[] d = Downmix.stereo(six, 6, 0x3F);
        check(d[0] > 0.3f && Math.abs(d[0] - d[1]) < 1e-6, "centre reaches both ears");

        // a 10 s two-track test master for trying on the phone: a tone orbiting overhead + a centre bed hum
        if (args.length > 0) {
            writeDemo(args[0]);
            RandomAccessFile f = new RandomAccessFile(args[0], "r");
            Wav w = Wav.parse(f.getChannel());
            Adm m = Adm.load(f.getChannel(), w);
            check(w.supported() && w.ch == 3 && m != null && m.objects == 1 && m.beds == 2, "demo file parses");
            f.close();
        }
        System.out.println(fails == 0 ? "ALL ADM TESTS PASSED" : fails + " ADM TESTS FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }

    static void writeDemo(String path) throws Exception {
        int rate = 48000, sec = 16, n = rate * sec;
        StringBuilder x = new StringBuilder("<ebuCoreMain><audioFormatExtended>");
        String[][] bed = {{"AC_00011001", "-1"}, {"AC_00011002", "1"}};
        for (String[] b : bed) {
            x.append("<audioChannelFormat audioChannelFormatID=\"").append(b[0]).append("\"><audioBlockFormat><position coordinate=\"X\">").append(b[1])
                    .append("</position><position coordinate=\"Y\">1</position><position coordinate=\"Z\">0</position></audioBlockFormat></audioChannelFormat>");
        }
        x.append("<audioChannelFormat audioChannelFormatID=\"AC_00031001\">");
        for (int i = 0; i < sec * 10; i++) {
            double ang = 2 * Math.PI * i / 80.0; // one turn every 8 s; second turn goes overhead
            boolean high = i >= 80;
            x.append(String.format(java.util.Locale.US, "<audioBlockFormat rtime=\"00:00:%08.5f\" duration=\"00:00:00.10000\"><position coordinate=\"X\">%.3f</position><position coordinate=\"Y\">%.3f</position><position coordinate=\"Z\">%d</position></audioBlockFormat>",
                    i / 10.0, high ? 0.3 * Math.sin(ang) : Math.sin(ang), Math.cos(ang), high ? 1 : 0));
        }
        x.append("</audioChannelFormat></audioFormatExtended></ebuCoreMain>");
        byte[] xml = x.toString().getBytes("UTF-8");
        ByteBuffer chna = ByteBuffer.allocate(4 + 120).order(ByteOrder.LITTLE_ENDIAN);
        chna.putShort((short) 3).putShort((short) 3);
        String[] refs = {"AT_00011001_01", "AT_00011002_01", "AT_00031001_01"};
        for (int i = 0; i < 3; i++) {
            chna.position(4 + i * 40);
            chna.putShort((short) (i + 1)).put(("ATU_0000000" + (i + 1)).getBytes()).put(refs[i].getBytes());
        }
        int data = n * 3 * 2, axml = xml.length + (xml.length & 1);
        ByteBuffer o = ByteBuffer.allocate(12 + 24 + 8 + 124 + 8 + data + 8 + axml).order(ByteOrder.LITTLE_ENDIAN);
        o.put("RIFF".getBytes()).putInt(o.capacity() - 8).put("WAVE".getBytes());
        o.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 3).putInt(rate).putInt(rate * 6).putShort((short) 6).putShort((short) 16);
        o.put("chna".getBytes()).putInt(124).put(chna.array());
        o.put("data".getBytes()).putInt(data);
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < n; i++) {
            double t = (double) i / rate, pulse = (t * 6) % 1 < 0.5 ? 1 : 0.15;
            double bed1 = 0.05 * Math.sin(2 * Math.PI * 110 * t), bed2 = 0.05 * Math.sin(2 * Math.PI * 165 * t);
            double obj = 0.25 * pulse * r.nextGaussian() * 0.6;
            for (double v : new double[]{bed1, bed2, obj}) o.putShort((short) (Math.max(-1, Math.min(1, v)) * 32767));
        }
        o.put("axml".getBytes()).putInt(xml.length).put(xml);
        try (java.io.FileOutputStream f = new java.io.FileOutputStream(path)) {
            f.write(o.array());
        }
    }
}
