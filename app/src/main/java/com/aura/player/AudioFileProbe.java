package com.aura.player;

import java.io.File;
import java.io.RandomAccessFile;
import java.io.IOException;

/** Validates the container/signature of provider downloads before they are handed to Android's decoder. */
final class AudioFileProbe {
    private AudioFileProbe() {}

    static String detect(File file) throws IOException {
        if (file == null || !file.isFile()) throw new IOException("download file is missing");
        long length = file.length();
        if (length < 128) throw new IOException("download is too small to be a complete audio file");
        byte[] h = new byte[(int)Math.min(65536L, length)];
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) { in.readFully(h); }
        if (ascii(h, 0, "fLaC")) return "FLAC";
        if (ascii(h, 0, "RIFF") && ascii(h, 8, "WAVE")) return "WAV";
        if (ascii(h, 0, "FORM") && (ascii(h, 8, "AIFF") || ascii(h, 8, "AIFC"))) return "AIFF";
        if (ascii(h, 0, "OggS") && (contains(h, "OpusHead") || contains(h, "vorbis") || contains(h, "Speex   ") || contains(h, "\u007fFLAC"))) return "OGG";
        if (hasMpegFrame(h)) return "MP3";
        // any ISO base media brand: M4A, but also the dash/iso6/mp42 brands streaming services use for fragmented audio; video brands are not audio
        if (h.length > 12 && ascii(h, 4, "ftyp") && !(ascii(h, 8, "qt  ") || ascii(h, 8, "3gp") || ascii(h, 8, "heic") || ascii(h, 8, "avif"))) return "MP4/AAC";
        if (isTransportStream(h)) return "MPEG-TS";
        if (ascii(h, 0, "MAC ")) return "APE";
        if (ascii(h, 0, "wvpk")) return "WAVPACK";
        if (ascii(h, 0, "DSD ")) return "DSF";
        if (ascii(h, 0, "FRM8") && ascii(h, 12, "DSD ")) return "DSDIFF";
        if (hasAdtsFrame(h)) return "AAC";
        throw new IOException("server returned " + describe(h) + ", not a recognized audio file (HTTP 200 alone is not proof of audio)");
    }

    private static boolean isTransportStream(byte[] b) {
        if (b.length < 188 * 3) return false;
        for (int k = 0; k < 3; k++) if ((b[k * 188] & 255) != 0x47) return false;
        return true;
    }

    private static boolean ascii(byte[] b, int off, String s) {
        if (off < 0 || off + s.length() > b.length) return false;
        for (int i=0;i<s.length();i++) if ((b[off+i] & 255) != s.charAt(i)) return false;
        return true;
    }
    private static boolean hasMpegFrame(byte[] b) {
        for (int i=0;i+3<b.length && i<65536;i++) {
            int a=b[i]&255, c=b[i+1]&255, d=b[i+2]&255;
            if (a==0xff && (c&0xe0)==0xe0 && ((c>>1)&3)!=0 && ((c>>3)&3)!=1 && ((d>>4)&15)!=15 && ((d>>2)&3)!=3) return true;
        }
        return false;
    }
    private static boolean contains(byte[] b, String value) {
        byte[] q=value.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        outer: for (int i=0;i+q.length<=b.length;i++) {
            for (int j=0;j<q.length;j++) if (b[i+j]!=q[j]) continue outer;
            return true;
        }
        return false;
    }
    private static boolean hasAdtsFrame(byte[] b) {
        for (int i=0;i+1<b.length && i<4096;i++) if ((b[i]&255)==0xff && ((b[i+1]&0xf6)==0xf0)) return true;
        return false;
    }
    private static String describe(byte[] b) {
        if (ascii(b,0,"<!DOCTYPE") || ascii(b,0,"<html") || ascii(b,0,"<HTML") || ascii(b,0,"{\"")) return "an HTML/JSON error response";
        StringBuilder s=new StringBuilder("unknown binary data");
        if (b.length>=4) s.append(" (signature ").append(String.format(java.util.Locale.US,"%02X %02X %02X %02X",b[0]&255,b[1]&255,b[2]&255,b[3]&255)).append(')');
        return s.toString();
    }
}
