package com.aura.player;

import android.content.res.AssetFileDescriptor;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 11.8: file format and average bitrate of library tracks, read once in the background and cached. */
final class Fmt {
    static final String[] NAMES = {"All", "FLAC", "ALAC", "WAV", "MP3", "AAC", "DSD", "OGG", "900k+"};
    private static final Map<String, String> mem = new ConcurrentHashMap<>();
    private static volatile boolean busy;

    private static String key(Engine.T t) {
        return t.u + "|" + t.added;
    }

    private static String get(Engine.T t) {
        String k = key(t), v = mem.get(k);
        if (v == null && Main.I != null) {
            v = Main.I.getSharedPreferences("fmt", 0).getString(k, null);
            if (v != null) {
                mem.put(k, v);
            }
        }
        return v;
    }

    static int kbps(Engine.T t) {
        String v = get(t);
        return v == null ? 0 : Integer.parseInt(v.substring(v.indexOf(':') + 1));
    }

    static String label(Engine.T t) {
        String v = get(t);
        return v == null ? "" : v.substring(0, v.indexOf(':')) + " " + kbps(t) + "k";
    }

    static boolean match(Engine.T t, int filter) {
        if (filter == 0) {
            return true;
        }
        if (filter == 8) {
            return kbps(t) >= 900;
        }
        String v = get(t);
        return v != null && v.startsWith(NAMES[filter] + ":");
    }

    /** Probes the tracks not seen before; runs done on the UI thread when something new was found. */
    static void probe(final Main m, List<Engine.T> all, final Runnable done) {
        if (busy) {
            return;
        }
        final ArrayList<Engine.T> todo = new ArrayList<>();
        for (Engine.T t : all) {
            if (get(t) == null) {
                todo.add(t);
            }
        }
        if (todo.isEmpty()) {
            return;
        }
        busy = true;
        new Thread(new Runnable() { @Override public void run() {
            android.content.SharedPreferences.Editor ed = m.getSharedPreferences("fmt", 0).edit();
            for (Engine.T t : todo) {
                String v = read(m, t);
                mem.put(key(t), v);
                ed.putString(key(t), v);
            }
            ed.apply();
            busy = false;
            m.h.post(done);
        } }, "aura-format").start();
    }

    private static String read(Main m, Engine.T t) {
        String kind = "OTHER";
        long size = 0;
        try (AssetFileDescriptor fd = m.getContentResolver().openAssetFileDescriptor(t.u, "r")) {
            size = fd.getLength();
            FileInputStream in = fd.createInputStream();
            byte[] h = new byte[12];
            int n = in.read(h);
            if (n >= 10 && h[0] == 'I' && h[1] == 'D' && h[2] == '3') {   // ID3 tag in front of MP3 or FLAC
                long skip = ((h[6] & 127) << 21 | (h[7] & 127) << 14 | (h[8] & 127) << 7 | (h[9] & 127)) + 10 - n;
                while (skip > 0) {
                    long s = in.skip(skip);
                    if (s <= 0) {
                        break;
                    }
                    skip -= s;
                }
                n = in.read(h);
                kind = "MP3";
            }
            String magic = new String(h, 0, Math.max(0, Math.min(4, n)), "ISO-8859-1");
            if (magic.equals("fLaC")) {
                kind = "FLAC";
            } else if (magic.equals("RIFF") || magic.equals("RF64") || magic.equals("BW64") || magic.equals("riff")) {
                kind = "WAV";
            } else if (magic.equals("DSD ") || magic.equals("FRM8")) {
                kind = "DSD";
            } else if (magic.equals("OggS")) {
                kind = "OGG";
            } else if (!kind.equals("MP3")) {
                MediaExtractor ex = new MediaExtractor();
                try {
                    ex.setDataSource(m, t.u, (Map<String, String>) null);
                    for (int i = 0; i < ex.getTrackCount(); i++) {
                        String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                        if (mime.startsWith("audio/")) {
                            kind = mime.equals("audio/alac") ? "ALAC" : mime.equals("audio/mpeg") ? "MP3"
                                    : mime.equals("audio/mp4a-latm") ? "AAC" : "OTHER";
                            break;
                        }
                    }
                } finally {
                    ex.release();
                }
            }
        } catch (Exception e) {
            // unreadable file: listed under "All" only
        }
        return kind + ":" + (t.dur > 0 && size > 0 ? size * 8 / t.dur : 0);
    }
}
