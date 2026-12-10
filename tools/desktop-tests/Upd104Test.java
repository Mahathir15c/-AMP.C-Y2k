package com.aura.player;

public class Upd104Test {
    static int bad = 0;
    static void ck(boolean ok, String m) { System.out.println((ok ? "PASS " : "FAIL ") + m); if (!ok) bad++; }

    static UpdLogic.Asset a(String n) { UpdLogic.Asset x = new UpdLogic.Asset(); x.name = n; x.url = "https://github.com/x/" + n; x.size = 100; return x; }

    public static void main(String[] args) throws Exception {
        // ---- the exact file names / content the user uploaded to GitHub
        UpdLogic.Release r = new UpdLogic.Release();
        r.tag = "v10.3"; r.body = "versionCode: 47\n";
        UpdLogic.Asset apk = a("AMP_C-10_3.apk"), sum = a("AMP_C-10_3_apk.sha256");
        r.assets.add(apk); r.assets.add(sum);
        ck(UpdLogic.pickApk(r) == apk, "renamed apk is picked");
        ck(UpdLogic.pickChecksumAsset(r, apk) == sum, "renamed sidecar is found");
        String txt = "5e1c5ae0abfe6a3924def86caf535b9cf4e7d4da90dde5d50629b333e6f14708  AMP.C-10_3.apk\n";
        ck("5e1c5ae0abfe6a3924def86caf535b9cf4e7d4da90dde5d50629b333e6f14708".equals(UpdLogic.expectedSha256(r, apk, txt, true)), "hash read although the name inside differs");
        // original naming still works
        UpdLogic.Release r2 = new UpdLogic.Release(); r2.body = "";
        UpdLogic.Asset apk2 = a("AMP.C-10_3.apk"), sum2 = a("AMP.C-10_3.apk.sha256");
        r2.assets.add(apk2); r2.assets.add(sum2);
        ck(UpdLogic.pickChecksumAsset(r2, apk2) == sum2, "original sidecar still found");
        // a SHA256SUMS file with 2 lines and no matching name must still be refused
        String two = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa  other.zip\nbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb  readme.txt\n";
        ck(UpdLogic.expectedSha256(r, apk, two) == null, "unrelated multi-line sums are not trusted");
        ck(UpdLogic.isNewer(47, "10.3", r) == false && UpdLogic.isNewer(46, "10.2", r), "10.2 sees 10.3 as newer, 10.3 does not");

        // ---- quality badge
        ck(Qual.of("FLAC", 44100, 16).text.equals("CD 16/44.1") && Qual.of("FLAC", 44100, 16).kind == Qual.CD, "CD " + Qual.of("FLAC", 44100, 16).text);
        ck(Qual.of("FLAC", 96000, 24).text.equals("HI-RES 24/96") && Qual.of("FLAC", 96000, 24).kind == Qual.HIRES, "hi-res " + Qual.of("FLAC", 96000, 24).text);
        ck(Qual.of("FLAC", 48000, 24).text.equals("24-BIT 24/48"), "24-bit " + Qual.of("FLAC", 48000, 24).text);
        ck(Qual.of("FLAC", 192000, 16).text.equals("HI-RES 16/192"), "16/192 " + Qual.of("FLAC", 192000, 16).text);
        ck(Qual.of("MPEG", 44100, 0).text.equals("MP3 LOSSY") && Qual.of("MPEG", 44100, 0).kind == Qual.LOSSY, "mp3");
        ck(Qual.of("MP4A-LATM", 44100, 0).text.equals("AAC LOSSY"), "aac");
        ck(Qual.of("VORBIS", 48000, 0).text.equals("OGG LOSSY") && Qual.of("OPUS", 48000, 0).text.equals("OPUS LOSSY"), "ogg / opus");
        ck(Qual.of("FLAC", 44100, 0).text.equals("LOSSLESS 44.1k") && Qual.of("FLAC", 44100, 0).kind == Qual.LOSSLESS, "unknown depth is never called CD: " + Qual.of("FLAC", 44100, 0).text);
        ck(Qual.of("ALAC", 44100, 0).kind == Qual.LOSSLESS, "alac is lossless");
        ck(Qual.of("WAV", 352800, 24).text.equals("DXD 24/352.8"), "dxd " + Qual.of("WAV", 352800, 24).text);
        ck(Qual.dsd(2822400).text.equals("DSD64") && Qual.dsd(5644800).text.equals("DSD128"), "dsd");
        ck(Qual.of("FLAC", 0, 16).kind == Qual.NONE, "no rate -> no badge");
        System.out.println(bad == 0 ? "ALL OK" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }
}
