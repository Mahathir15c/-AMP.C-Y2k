package com.aura.player;

import java.io.File;
import java.nio.file.Files;

/** Regression tests for downloaded audio validation: reject successful HTTP responses containing error pages. */
public final class AudioFileProbeTest {
    private static int passed;
    private static void ok(boolean value, String name) { if (!value) throw new AssertionError(name); passed++; }
    private static File fixture(byte[] bytes) throws Exception {
        File f = File.createTempFile("ampc-audio-probe", ".bin");
        Files.write(f.toPath(), bytes);
        f.deleteOnExit();
        return f;
    }
    private static byte[] bytes(String prefix) {
        byte[] b = new byte[256]; byte[] p = prefix.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(p, 0, b, 0, p.length); return b;
    }
    public static void main(String[] args) throws Exception {
        ok("FLAC".equals(AudioFileProbe.detect(fixture(bytes("fLaC")))), "FLAC signature");
        byte[] wav = bytes("RIFF"); System.arraycopy("WAVE".getBytes("US-ASCII"), 0, wav, 8, 4);
        ok("WAV".equals(AudioFileProbe.detect(fixture(wav))), "WAV signature");
        byte[] mp3 = bytes("ID3"); mp3[10]=(byte)0xff; mp3[11]=(byte)0xfb; mp3[12]=(byte)0x90; mp3[13]=0x64;
        ok("MP3".equals(AudioFileProbe.detect(fixture(mp3))), "MP3 frame signature");
        byte[] ogg = bytes("OggS"); System.arraycopy("OpusHead".getBytes("US-ASCII"), 0, ogg, 28, 8);
        ok("OGG".equals(AudioFileProbe.detect(fixture(ogg))), "Ogg Opus signature");
        boolean html = false;
        try { AudioFileProbe.detect(fixture(bytes("<!DOCTYPE html>"))); } catch (java.io.IOException expected) { html = expected.getMessage().contains("not a recognized audio file"); }
        ok(html, "reject HTML 200 response");
        boolean json = false;
        try { AudioFileProbe.detect(fixture(bytes("{\"error\":\"csrf\"}"))); } catch (java.io.IOException expected) { json = true; }
        ok(json, "reject JSON error response");
        System.out.println("ALL AUDIO FILE PROBE TESTS PASSED (" + passed + ")");
    }
}
