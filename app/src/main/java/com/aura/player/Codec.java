package com.aura.player;

import android.media.MediaCodec;
import android.media.MediaCrypto;
import android.media.MediaFormat;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** 11.8: the subset of MediaCodec that playback and analysis use; ALAC is decoded by {@link Alac}, everything else by Android. */
final class Codec {
    private final MediaCodec mc;
    private Alac alac;
    private ByteBuffer in, pcm;
    private byte[] packet;
    private long pts;
    private boolean ready, eos, announced;

    private Codec(MediaCodec mc) {
        this.mc = mc;
    }

    static Codec createDecoderByType(String mime) throws Exception {
        return new Codec("audio/alac".equals(mime) ? null : MediaCodec.createDecoderByType(mime));
    }

    void configure(MediaFormat f, Surface s, MediaCrypto c, int flags) throws Exception {
        if (mc != null) {
            mc.configure(f, s, c, flags);
            return;
        }
        ByteBuffer csd = f.getByteBuffer("csd-0");
        if (csd == null) {
            throw new Exception("ALAC file has no decoder configuration");
        }
        byte[] b = new byte[csd.remaining()];
        csd.duplicate().get(b);
        alac = new Alac(b);
        int size = alac.frameLen * alac.channels * 4 + 4096;
        in = ByteBuffer.allocateDirect(size);
        packet = new byte[size];
        pcm = ByteBuffer.allocateDirect(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** Declared bit depth of an ALAC stream, 0 for platform codecs. */
    int bits() {
        return alac == null ? 0 : alac.bits;
    }

    private int encoding() {
        return alac.bits == 16 ? 2 : alac.bits == 32 ? 22 : 21;
    }

    void start() {
        if (mc != null) {
            mc.start();
        }
    }

    void stop() {
        if (mc != null) {
            mc.stop();
        }
    }

    void release() {
        if (mc != null) {
            mc.release();
        }
    }

    void flush() {
        if (mc != null) {
            mc.flush();
            return;
        }
        ready = false;
        eos = false;
    }

    String getName() {
        return mc != null ? mc.getName() : "Aura ALAC decoder";
    }

    int dequeueInputBuffer(long us) {
        return mc != null ? mc.dequeueInputBuffer(us) : ready || eos ? -1 : 0;
    }

    ByteBuffer getInputBuffer(int i) {
        if (mc != null) {
            return mc.getInputBuffer(i);
        }
        in.clear();
        return in;
    }

    void queueInputBuffer(int i, int off, int size, long time, int flags) {
        if (mc != null) {
            mc.queueInputBuffer(i, off, size, time, flags);
            return;
        }
        pcm.clear();
        pts = time;
        if ((flags & 4) != 0) {
            eos = true;
            ready = true;
            return;
        }
        in.clear();
        in.position(off);
        in.get(packet, 0, size);
        int n = alac.decode(packet, size), e = encoding(), up = alac.bits == 20 ? 4 : 0;
        for (int s = 0; s < n; s++) {
            for (int c = 0; c < alac.channels; c++) {
                int v = alac.out(c)[s] << up;
                if (e == 2) {
                    pcm.putShort((short) v);
                } else if (e == 22) {
                    pcm.putInt(v);
                } else {
                    pcm.put((byte) v).put((byte) (v >> 8)).put((byte) (v >> 16));
                }
            }
        }
        ready = true;
    }

    int dequeueOutputBuffer(MediaCodec.BufferInfo info, long us) {
        if (mc != null) {
            return mc.dequeueOutputBuffer(info, us);
        }
        if (!announced) {
            announced = true;
            return -2;
        }
        if (!ready) {
            return -1;
        }
        info.set(0, eos ? 0 : pcm.position(), pts, eos ? 4 : 0);
        return 0;
    }

    MediaFormat getOutputFormat() {
        if (mc != null) {
            return mc.getOutputFormat();
        }
        MediaFormat f = new MediaFormat();
        f.setInteger("sample-rate", alac.rate);
        f.setInteger("channel-count", alac.channels);
        f.setInteger("pcm-encoding", encoding());
        return f;
    }

    ByteBuffer getOutputBuffer(int i) {
        return mc != null ? mc.getOutputBuffer(i) : pcm;
    }

    void releaseOutputBuffer(int i, boolean render) {
        if (mc != null) {
            mc.releaseOutputBuffer(i, render);
        } else {
            ready = false;
        }
    }
}
