package com.aura.player;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.SAXParserFactory;

import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * 18.6 AMP360: Audio Definition Model (ITU-R BS.2076) metadata of a Dolby Atmos ADM BWF master: the "chna" chunk (which file
 * track is which) and the "axml" chunk (bed speakers and object positions over time). Pure Java, host-tested (AdmTest).
 * Positions are room-box coordinates: x right+, y front+, z up.
 */
final class Adm {
    static final int STRIDE = 6; // x, y, z, gain, size, lfe

    static final class Block {
        double start, dur, interp;
        float x, y = 1, z, gain = 1, size;
        boolean jump;
    }

    static final class Ch {
        final List<Block> blocks = new ArrayList<>();
        String label = "", name = "";
        boolean lfe;
    }

    final int channels;
    final Ch[] track; // per file channel, null = unused
    final int objects, beds;
    private final int[] cursor;

    private Adm(int channels, Ch[] track, int objects, int beds) {
        this.channels = channels;
        this.track = track;
        this.objects = objects;
        this.beds = beds;
        this.cursor = new int[channels];
    }

    /** Null when the file has no usable ADM metadata. */
    static Adm load(FileChannel fc, Wav w) {
        try {
            byte[] chna = null, axml = null;
            for (Wav.Chunk c : w.chunks) {
                if (c.id.equals("chna") && c.dataLen < (1 << 20)) {
                    chna = read(fc, c.dataOff, (int) c.dataLen);
                } else if (c.id.equals("axml") && c.dataLen < (96L << 20)) {
                    axml = read(fc, c.dataOff, (int) c.dataLen);
                }
            }
            return chna == null || axml == null ? null : parse(chna, axml, w.ch);
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] read(FileChannel fc, long at, int len) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(len);
        while (b.hasRemaining()) {
            if (fc.read(b, at + b.position()) < 0) {
                throw new IOException("short chunk");
            }
        }
        return b.array();
    }

    static double time(String s) {
        if (s == null || s.length() == 0) {
            return 0;
        }
        String[] p = s.split(":");
        if (p.length != 3) {
            return 0;
        }
        String sec = p[2];
        int k = sec.indexOf('S');
        double seconds;
        if (k >= 0) { // "ss.nnnnnSrate": the fraction is a sample number
            String head = sec.substring(0, k);
            int dot = head.indexOf('.');
            seconds = Integer.parseInt(head.substring(0, Math.max(0, dot)))
                    + Double.parseDouble(head.substring(dot + 1)) / Double.parseDouble(sec.substring(k + 1));
        } else {
            seconds = Double.parseDouble(sec);
        }
        return Integer.parseInt(p[0]) * 3600 + Integer.parseInt(p[1]) * 60 + seconds;
    }

    /** ADM polar (azimuth positive = left) to the box: 0 = front centre, 30 = front-left corner, 90 = left wall, 180 = rear. */
    static float[] polar(float az, float el) {
        while (az > 180) az -= 360;
        while (az < -180) az += 360;
        float a = Math.abs(az);
        float[] ang = {0, 30, 90, 135, 180};
        float[] px = {0, 1, 1, 1, 0}, py = {1, 1, 0, -1, -1};
        int i = 0;
        while (i < 3 && a > ang[i + 1]) i++;
        float t = (a - ang[i]) / (ang[i + 1] - ang[i]);
        float x = px[i] + (px[i + 1] - px[i]) * t, y = py[i] + (py[i + 1] - py[i]) * t;
        float z = Math.max(0, Math.min(1, el / 45f));
        return new float[]{az > 0 ? -x : x, y, z};
    }

    private static final class Handler extends DefaultHandler {
        final Map<String, Ch> channels = new HashMap<>();
        final Map<String, Double> uidStart = new HashMap<>();
        private final StringBuilder text = new StringBuilder();
        private Ch ch;
        private Block blk;
        private String coord;
        private boolean cartesian;
        private float az, el;
        private double objStart = -1;

        @Override
        public void startElement(String uri, String local, String q, Attributes a) {
            text.setLength(0);
            String n = q.substring(q.indexOf(':') + 1);
            if (n.equals("audioChannelFormat")) {
                ch = new Ch();
                String id = a.getValue("audioChannelFormatID");
                ch.name = a.getValue("audioChannelFormatName") == null ? "" : a.getValue("audioChannelFormatName");
                if (id != null) channels.put(id.toUpperCase(java.util.Locale.US), ch);
            } else if (n.equals("audioBlockFormat") && ch != null) {
                blk = new Block();
                blk.start = time(a.getValue("rtime"));
                blk.dur = time(a.getValue("duration"));
                cartesian = false;
                az = el = 0;
            } else if (n.equals("position")) {
                coord = a.getValue("coordinate");
            } else if (n.equals("jumpPosition") && blk != null) {
                String len = a.getValue("interpolationLength");
                blk.interp = len == null ? 0 : Double.parseDouble(len);
            } else if (n.equals("audioObject")) {
                objStart = time(a.getValue("start"));
            }
        }

        @Override
        public void characters(char[] c, int s, int l) {
            text.append(c, s, l);
        }

        @Override
        public void endElement(String uri, String local, String q) throws SAXException {
            String n = q.substring(q.indexOf(':') + 1), v = text.toString().trim();
            text.setLength(0);
            try {
                if (n.equals("audioChannelFormat")) {
                    ch = null;
                } else if (n.equals("audioObject")) {
                    objStart = -1;
                } else if (n.equals("audioTrackUIDRef") && objStart >= 0) {
                    uidStart.put(v.toUpperCase(java.util.Locale.US), objStart);
                } else if (blk != null) {
                    if (n.equals("audioBlockFormat")) {
                        if (!cartesian) {
                            float[] p = polar(az, el);
                            blk.x = p[0];
                            blk.y = p[1];
                            blk.z = p[2];
                        }
                        ch.blocks.add(blk);
                        blk = null;
                    } else if (n.equals("position") && coord != null) {
                        float f = Float.parseFloat(v);
                        if (coord.equals("X")) { blk.x = f; cartesian = true; }
                        else if (coord.equals("Y")) { blk.y = f; cartesian = true; }
                        else if (coord.equals("Z")) { blk.z = f; cartesian = true; }
                        else if (coord.equals("azimuth")) az = f;
                        else if (coord.equals("elevation")) el = f;
                    } else if (n.equals("gain")) {
                        blk.gain = Float.parseFloat(v);
                    } else if (n.equals("width") || n.equals("size")) {
                        blk.size = Math.max(blk.size, Math.min(1, Float.parseFloat(v)));
                    } else if (n.equals("jumpPosition")) {
                        blk.jump = v.equals("1");
                    } else if (n.equals("speakerLabel")) {
                        ch.label = v;
                        ch.lfe |= v.toUpperCase(java.util.Locale.US).contains("LFE");
                    }
                }
            } catch (NumberFormatException e) {
                throw new SAXException(e);
            }
        }
    }

    static Adm parse(byte[] chna, byte[] axml, int fileChannels) throws Exception {
        if (chna.length < 4 || fileChannels < 1 || fileChannels > 128) {
            return null;
        }
        Handler h = new Handler();
        SAXParserFactory f = SAXParserFactory.newInstance();
        try {
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        } catch (Exception ignored) {
        }
        int len = axml.length;
        while (len > 0 && axml[len - 1] == 0) len--;
        f.newSAXParser().parse(new ByteArrayInputStream(axml, 0, len), h);

        Charset ascii = Charset.forName("US-ASCII");
        int num = (chna[2] & 255) | (chna[3] & 255) << 8;
        Ch[] track = new Ch[fileChannels];
        int objects = 0, beds = 0;
        for (int i = 0; i < num && 4 + (i + 1) * 40 <= chna.length; i++) {
            int at = 4 + i * 40;
            int idx = ((chna[at] & 255) | (chna[at + 1] & 255) << 8) - 1;
            String uid = new String(chna, at + 2, 12, ascii).trim().toUpperCase(java.util.Locale.US);
            String ref = new String(chna, at + 14, 14, ascii).trim().toUpperCase(java.util.Locale.US);
            if (idx < 0 || idx >= fileChannels || ref.length() < 11) continue;
            String id = "AC_" + ref.substring(3, 11);
            boolean object = id.startsWith("AC_0003");
            Ch c = h.channels.get(id);
            if (c == null || c.blocks.isEmpty()) {
                c = common(id);
                if (c == null) continue;
            }
            Double start = h.uidStart.get(uid);
            if (start != null && start > 0) {
                Ch shifted = new Ch();
                shifted.label = c.label;
                shifted.lfe = c.lfe;
                for (Block b : c.blocks) {
                    Block s = new Block();
                    s.start = b.start + start; s.dur = b.dur; s.interp = b.interp; s.jump = b.jump;
                    s.x = b.x; s.y = b.y; s.z = b.z; s.gain = b.gain; s.size = b.size;
                    shifted.blocks.add(s);
                }
                c = shifted;
            }
            if (track[idx] == null) {
                track[idx] = c;
                if (object) objects++; else beds++;
            }
        }
        return objects + beds == 0 ? null : new Adm(fileChannels, track, objects, beds);
    }

    /** BS.2094 common DirectSpeakers definitions that files may reference without repeating them. */
    private static Ch common(String id) {
        if (!id.startsWith("AC_000100")) return null;
        int n;
        try {
            n = Integer.parseInt(id.substring(9), 16);
        } catch (NumberFormatException e) {
            return null;
        }
        float[][] p = {{30, 0}, {-30, 0}, {0, 0}, {0, -20}, {110, 0}, {-110, 0}};
        if (n < 1 || n > 6) return null;
        Ch c = new Ch();
        c.lfe = n == 4;
        Block b = new Block();
        float[] xyz = polar(p[n - 1][0], p[n - 1][1]);
        b.x = xyz[0]; b.y = xyz[1]; b.z = xyz[2];
        c.blocks.add(b);
        return c;
    }

    /** Fills out[channels * STRIDE] with every track's state at time t (seconds). */
    void at(double t, float[] out) {
        for (int i = 0; i < channels; i++) {
            int o = i * STRIDE;
            Ch c = track[i];
            if (c == null) {
                out[o] = 0; out[o + 1] = 1; out[o + 2] = 0; out[o + 3] = 0; out[o + 4] = 0; out[o + 5] = 0;
                continue;
            }
            int k = Math.min(cursor[i], c.blocks.size() - 1);
            while (k > 0 && c.blocks.get(k).start > t) k--;
            while (k + 1 < c.blocks.size() && c.blocks.get(k + 1).start <= t) k++;
            cursor[i] = k;
            Block b = c.blocks.get(k), a = k > 0 ? c.blocks.get(k - 1) : b;
            double ramp = b.jump ? b.interp : b.dur;
            float u = ramp <= 0 ? 1f : (float) Math.max(0, Math.min(1, (t - b.start) / ramp));
            out[o] = a.x + (b.x - a.x) * u;
            out[o + 1] = a.y + (b.y - a.y) * u;
            out[o + 2] = a.z + (b.z - a.z) * u;
            out[o + 3] = a.gain + (b.gain - a.gain) * u;
            out[o + 4] = a.size + (b.size - a.size) * u;
            out[o + 5] = c.lfe ? 1 : 0;
        }
    }
}
