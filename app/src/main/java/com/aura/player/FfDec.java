package com.aura.player;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.util.Locale;

/**
 * 18.6: AC-3 / E-AC-3 / TrueHD through the bundled FFmpeg (libampcff.so). Most phones ship no Dolby decoder, so without this
 * these files do not play. Only the channel bed is decoded; Atmos objects (JOC) are not.
 */
final class FfDec implements AutoCloseable {
    private static final boolean LOADED = load();

    private static boolean load() {
        try {
            System.loadLibrary("ampcff");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static native long nOpen(int fd, long[] info);
    private static native int nRead(long h, float[] out, int frames);
    private static native boolean nSeek(long h, long ms);
    private static native void nClose(long h);

    private static native long nOpenDemux(int fd, long[] info);
    private static native int nPacket(long h, byte[] out);
    private static native boolean nSeekDemux(long h, long ms);

    /** The compressed packets of an E-AC-3 / TrueHD track, for {@link ObjStream}. */
    static final class Demux implements ObjStream.Packets, AutoCloseable {
        private long h;
        private final ParcelFileDescriptor pfd;

        private Demux(long h, ParcelFileDescriptor pfd) {
            this.h = h;
            this.pfd = pfd;
        }

        /** Null when the file holds neither E-AC-3 nor TrueHD. */
        static Demux open(Context c, Uri u, long fromMs) throws Exception {
            if (!LOADED) return null;
            ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(u, "r");
            long h = pfd == null ? 0 : nOpenDemux(pfd.getFd(), new long[2]);
            if (h == 0) {
                if (pfd != null) pfd.close();
                return null;
            }
            if (fromMs > 0) nSeekDemux(h, fromMs);
            return new Demux(h, pfd);
        }

        @Override
        public synchronized int next(byte[] buf) {
            return h == 0 ? 0 : Math.max(0, nPacket(h, buf));
        }

        @Override
        public synchronized void close() {
            if (h != 0) nClose(h);
            h = 0;
            try {
                pfd.close();
            } catch (Throwable ignored) {
            }
        }
    }

    static boolean looks(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.US);
        return n.endsWith(".ec3") || n.endsWith(".eac3") || n.endsWith(".ac3") || n.endsWith(".thd") || n.endsWith(".mlp")
                || n.endsWith(".truehd") || n.endsWith(".mka") || n.endsWith(".ac4");
    }

    private static final java.util.Map<String, Boolean> CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    /** True when this track should be decoded here: a Dolby-family extension, or such a track inside MP4 / MKV. */
    static boolean wants(Context c, Engine.T t) {
        if (!LOADED || t.u == null || !("content".equals(t.u.getScheme()) || "file".equals(t.u.getScheme()))) return false;
        String key = t.u.toString();
        Boolean known = CACHE.get(key);
        if (known != null) return known;
        boolean yes = looks(t.title) || looks(t.u.getLastPathSegment());
        if (!yes) {
            MediaExtractor ex = new MediaExtractor();
            try {
                ex.setDataSource(c, t.u, null);
                for (int i = 0; i < ex.getTrackCount(); i++) {
                    String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                    if (mime != null && mime.startsWith("audio/")) {
                        yes = mime.contains("ac3") || mime.contains("true-hd") || mime.contains("ac4");
                        break;
                    }
                }
            } catch (Throwable e) {
                // the platform cannot even open the container (raw .ec3 and friends): let FFmpeg try
                yes = probe(c, t.u);
            } finally {
                ex.release();
            }
        }
        CACHE.put(key, yes);
        return yes;
    }

    private static boolean probe(Context c, Uri u) {
        try (FfDec d = open(c, u)) {
            return d != null;
        } catch (Throwable e) {
            return false;
        }
    }

    final int rate, channels, mask;
    final boolean atmos;
    final long durationMs;
    private long h;
    private final ParcelFileDescriptor pfd;

    private FfDec(long h, long[] info, ParcelFileDescriptor pfd) {
        this.h = h;
        this.pfd = pfd;
        rate = (int) info[0];
        channels = (int) info[1];
        mask = (int) info[2];
        atmos = info[3] != 0;
        durationMs = info[4];
    }

    /** Null when the file cannot be decoded. */
    static FfDec open(Context c, Uri u) throws Exception {
        ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(u, "r");
        long[] info = new long[5];
        long h = pfd == null ? 0 : nOpen(pfd.getFd(), info);
        if (h == 0) {
            if (pfd != null) pfd.close();
            return null;
        }
        return new FfDec(h, info, pfd);
    }

    int read(float[] out, int frames) {
        return h == 0 ? 0 : nRead(h, out, frames);
    }

    boolean seek(long ms) {
        return h != 0 && nSeek(h, ms);
    }

    @Override
    public void close() {
        if (h != 0) nClose(h);
        h = 0;
        try {
            pfd.close();
        } catch (Throwable ignored) {
        }
    }
}
