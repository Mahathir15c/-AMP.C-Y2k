package com.aura.player;

import java.io.ByteArrayOutputStream;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public class LyrTest {
    static int bad;
    static void ck(boolean ok, String m) { System.out.println((ok ? "PASS " : "FAIL ") + m); if (!ok) bad++; }

    static final String BN = "আমার সোনার বাংলা\nআমি তোমায় ভালোবাসি";
    static final String HI = "तेरा मेरा रिश्ता\nहै पुराना कोई";
    static final String UR = "دل کی بات کہہ دو\nمحبت کا یہ سفر";
    static final String EN = "Hello world\nSecond line";

    static byte[] be32(int v) { return new byte[]{(byte)(v>>>24),(byte)(v>>>16),(byte)(v>>>8),(byte)v}; }
    static byte[] ss(int v) { return new byte[]{(byte)((v>>21)&127),(byte)((v>>14)&127),(byte)((v>>7)&127),(byte)(v&127)}; }
    static byte[] cat(byte[]... a) { ByteArrayOutputStream o = new ByteArrayOutputStream(); for (byte[] x : a) o.write(x, 0, x.length); return o.toByteArray(); }

    static byte[] frame23(String id, byte[] body) { return cat(id.getBytes(), be32(body.length), new byte[]{0,0}, body); }
    static byte[] frame24(String id, byte[] body) { return cat(id.getBytes(), ss(body.length), new byte[]{0,0}, body); }
    static byte[] tag(int ver, byte[] frames) { return cat("ID3".getBytes(), new byte[]{(byte)ver,0,0}, ss(frames.length), frames); }

    static byte[] ustlUtf16(String s) { // enc=1, lang, empty descriptor (BOM-less terminator 2 bytes), text UTF-16 BOM LE
        return cat(new byte[]{1,'e','n','g'}, new byte[]{(byte)0xFF,(byte)0xFE,0,0}, new byte[]{(byte)0xFF,(byte)0xFE}, s.getBytes(StandardCharsets.UTF_16LE));
    }
    static byte[] usltUtf8(String s, int enc) { return cat(new byte[]{(byte)enc,'e','n','g',0}, s.getBytes(StandardCharsets.UTF_8)); }

    static SeekableByteChannel ch(byte[] b) throws Exception {
        Path p = Files.createTempFile("ly", ".bin"); Files.write(p, b); return Files.newByteChannel(p);
    }
    static String joined(LyrParse.Result r) { StringBuilder s = new StringBuilder(); for (int i = 0; i < r.lines.size(); i++) { if (i > 0) s.append('\n'); s.append(r.lines.get(i).text); } return s.toString(); }

    static byte[] flac(String... kv) {
        byte[] vendor = "test".getBytes();
        ByteArrayOutputStream c = new ByteArrayOutputStream();
        byte[] vl = {4,0,0,0}; c.write(vl,0,4); c.write(vendor,0,4);
        byte[] cnt = {(byte)kv.length,0,0,0}; c.write(cnt,0,4);
        for (String s : kv) { byte[] b = s.getBytes(StandardCharsets.UTF_8); byte[] l = {(byte)(b.length&255),(byte)((b.length>>8)&255),(byte)((b.length>>16)&255),0}; c.write(l,0,4); c.write(b,0,b.length); }
        byte[] vc = c.toByteArray();
        byte[] streaminfo = new byte[34];
        return cat("fLaC".getBytes(), new byte[]{0,0,0,34}, streaminfo, new byte[]{(byte)(0x80|4),(byte)(vc.length>>16),(byte)(vc.length>>8),(byte)vc.length}, vc, new byte[100]);
    }
    static byte[] box(String type, byte[]... body) { byte[] b = cat(body); return cat(be32(8 + b.length), type.getBytes(), b); }
    static byte[] m4a(String s) {
        byte[] data = box("data", new byte[]{0,0,0,1,0,0,0,0}, s.getBytes(StandardCharsets.UTF_8));
        byte[] lyr = cat(be32(8 + data.length), new byte[]{(byte)0xA9,'l','y','r'}, data);
        byte[] ilst = box("ilst", lyr);
        byte[] meta = box("meta", new byte[]{0,0,0,0}, ilst);
        return cat(box("ftyp", "M4A ".getBytes(), new byte[]{0,0,0,0}), box("moov", box("udta", meta)), box("mdat", new byte[50]));
    }

    public static void main(String[] a) throws Exception {
        // MP3 ID3v2.3, UTF-16 (the usual Windows / Mp3tag way) - one per language
        for (String[] t : new String[][]{{"Bangla", BN}, {"Hindi", HI}, {"Urdu", UR}, {"English", EN}}) {
            LyrParse.Result r = LyrParse.read(ch(cat(tag(3, frame23("USLT", ustlUtf16(t[1]))), new byte[200])));
            ck(r != null && !r.synced && joined(r).equals(t[1]), "MP3 v2.3 UTF-16 " + t[0]);
        }
        // ID3v2.4 UTF-8 (enc 3) and mislabelled UTF-8 inside ISO-8859-1 (enc 0)
        LyrParse.Result r = LyrParse.read(ch(cat(tag(4, frame24("USLT", usltUtf8(BN, 3))), new byte[50])));
        ck(r != null && joined(r).equals(BN), "MP3 v2.4 UTF-8 Bangla");
        r = LyrParse.read(ch(cat(tag(3, frame23("USLT", usltUtf8(HI, 0))), new byte[50])));
        ck(r != null && joined(r).equals(HI), "MP3 UTF-8 bytes labelled ISO-8859-1 (Hindi) decoded as UTF-8");
        r = LyrParse.read(ch(cat(tag(3, frame23("USLT", usltUtf8(EN, 0))), new byte[50])));
        ck(r != null && joined(r).equals(EN), "MP3 plain ASCII English");
        byte[] ur16be = cat(new byte[]{2,'u','r','d',0,0}, UR.getBytes(StandardCharsets.UTF_16BE));
        r = LyrParse.read(ch(cat(tag(4, frame24("USLT", ur16be)), new byte[50])));
        ck(r != null && joined(r).equals(UR), "MP3 v2.4 UTF-16BE Urdu");
        // frames before USLT, e.g. title + picture-sized padding
        byte[] ttl = frame23("TIT2", cat(new byte[]{3}, "x".getBytes()));
        r = LyrParse.read(ch(cat(tag(3, cat(ttl, frame23("USLT", ustlUtf16(BN)))), new byte[10])));
        ck(r != null && joined(r).equals(BN), "USLT after other frames");
        // no lyrics
        ck(LyrParse.read(ch(cat(tag(3, ttl), new byte[100]))) == null, "tag without lyrics -> null");
        ck(LyrParse.read(ch(new byte[300])) == null, "random bytes -> null (no crash)");
        ck(LyrParse.read(ch(new byte[3])) == null, "tiny file -> null");

        // ID3 SYLT synced (ms)
        byte[] sy = cat(new byte[]{3,'u','r','d',2,1,0}, "দিন\n".getBytes(StandardCharsets.UTF_8), new byte[]{0}, be32(1500), "রাত".getBytes(StandardCharsets.UTF_8), new byte[]{0}, be32(4000));
        r = LyrParse.read(ch(cat(tag(4, frame24("SYLT", sy)), new byte[20])));
        ck(r != null && r.synced && r.lines.size() == 2 && r.lines.get(0).ms == 1500 && r.lines.get(1).text.equals("রাত"), "SYLT synced Bangla");

        // LRC inside USLT
        String lrc = "[ar:x]\n[00:01.50]नमस्ते\n[00:05.00]دل کی بات\n[01:02.5]Hello";
        r = LyrParse.read(ch(cat(tag(3, frame23("USLT", ustlUtf16(lrc))), new byte[20])));
        ck(r != null && r.synced && r.lines.size() == 3 && r.lines.get(0).ms == 1500 && r.lines.get(2).ms == 62500 && r.lines.get(1).text.equals("دل کی بات"), "LRC text inside USLT (3 scripts)");

        // FLAC
        r = LyrParse.read(ch(flac("TITLE=x", "LYRICS=" + BN)));
        ck(r != null && joined(r).equals(BN), "FLAC LYRICS Bangla");
        r = LyrParse.read(ch(flac("UNSYNCEDLYRICS=" + UR)));
        ck(r != null && joined(r).equals(UR), "FLAC UNSYNCEDLYRICS Urdu");
        r = LyrParse.read(ch(flac("lyrics=" + HI, "SYNCEDLYRICS=[00:02.00]" + HI.split("\n")[0])));
        ck(r != null && r.synced && r.lines.get(0).ms == 2000, "FLAC prefers SYNCEDLYRICS");
        ck(LyrParse.read(ch(flac("TITLE=x", "ARTIST=y"))) == null, "FLAC without lyrics -> null");
        // FLAC with ID3v2 in front
        r = LyrParse.read(ch(cat(tag(3, frame23("TIT2", cat(new byte[]{3}, "x".getBytes()))), flac("LYRICS=" + EN))));
        ck(r != null && joined(r).equals(EN), "ID3-prefixed FLAC");

        // M4A
        r = LyrParse.read(ch(m4a(HI)));
        ck(r != null && joined(r).equals(HI), "M4A (c)lyr Hindi");
        r = LyrParse.read(ch(m4a("[00:01.00]" + UR.split("\n")[0])));
        ck(r != null && r.synced, "M4A synced Urdu");

        // 11: [offset:] tag (positive = lyrics earlier), clamped at 0
        r = LyrParse.fromText("[offset:+500]\n[00:10.00]a\n[00:00.30]b");
        ck(r != null && r.synced && r.lines.get(0).ms == 0 && r.lines.get(1).ms == 9500, "LRC offset tag applied");
        r = LyrParse.fromText("[offset:-250]\n[00:01.00]a");
        ck(r != null && r.lines.get(0).ms == 1250, "LRC negative offset");

        // truncated / damaged
        byte[] f = flac("LYRICS=" + BN); byte[] cut = Arrays.copyOf(f, 60);
        ck(LyrParse.read(ch(cut)) == null, "truncated FLAC -> null, no exception");
        System.out.println(bad == 0 ? "LYRICS ALL OK" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }
}
