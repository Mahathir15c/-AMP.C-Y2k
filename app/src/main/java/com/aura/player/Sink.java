package com.aura.player;

import android.media.AudioTrack;
import java.nio.ByteBuffer;
import java.util.concurrent.locks.LockSupport;

/**
 * 9.0: audio output used by {@link Engine}. Two implementations with the same behaviour:
 * {@link Track} (the classic android.media.AudioTrack, used before 9.0 and still the fallback) and
 * {@link Oboe} (Oboe stream + native ring, EQ and limiter, see Nat).
 */
abstract class Sink {
    /** Blocking write of n floats (interleaved). */
    abstract void write(float[] a, int off, int n);

    /** Blocking write of raw PCM bytes (16/24/32-bit words for bit-perfect and DoP streams). */
    abstract void writeBytes(byte[] a, int off, int n);

    abstract void play();

    /** Pause (the native sink fades out for ~8 ms on float streams first). */
    abstract void pause();

    /** Pause immediately (used right before a flush, for seeks and track changes). */
    void pauseNow() {
        pause();
    }

    abstract void flush();

    /** No more data will follow: let what is queued play out. */
    abstract void stop();

    abstract void release();

    /** Frames played so far (monotonic, same scale as Engine.Out.wr). */
    abstract long head();

    abstract int underruns();

    abstract int bufferFrames();

    abstract int rate();

    abstract void setVolume(float v);

    /** True when everything queued has been played (native sink only; the track path waits a fixed time instead). */
    boolean drained() {
        return false;
    }

    /** How long to wait for the queue to play out after stop(). */
    abstract long drainBudgetMs();

    boolean isNative() {
        return false;
    }

    // ------------------------------------------------------------------------------------------------------

    /** The pre-9.0 output: android.media.AudioTrack. */
    static final class Track extends Sink {
        final AudioTrack at;

        Track(AudioTrack at) {
            this.at = at;
        }

        @Override
        void write(float[] a, int off, int n) {
            at.write(a, off, n, AudioTrack.WRITE_BLOCKING);
        }

        @Override
        void writeBytes(byte[] a, int off, int n) {
            at.write(ByteBuffer.wrap(a, off, n), n, AudioTrack.WRITE_BLOCKING);
        }

        @Override
        void play() {
            at.play();
        }

        @Override
        void pause() {
            at.pause();
        }

        @Override
        void flush() {
            at.flush();
        }

        @Override
        void stop() {
            at.stop();
        }

        @Override
        void release() {
            at.release();
        }

        @Override
        long head() {
            return at.getPlaybackHeadPosition() & 4294967295L;
        }

        @Override
        int underruns() {
            return at.getUnderrunCount();
        }

        @Override
        int bufferFrames() {
            return at.getBufferSizeInFrames();
        }

        @Override
        int rate() {
            return at.getSampleRate();
        }

        @Override
        void setVolume(float v) {
            at.setVolume(v);
        }

        @Override
        long drainBudgetMs() {
            return 250 + ((long) at.getBufferSizeInFrames() * 1000) / Math.max(1, at.getSampleRate());
        }
    }

    // ------------------------------------------------------------------------------------------------------

    /** Oboe output with native ring buffer, parametric EQ and soft limiter. */
    static final class Oboe extends Sink {
        static final int RING_MS = 500;

        final Object lk = new Object();
        long h;
        final int rate;
        final int ch;
        final int fmt;
        final boolean isFloat;
        final boolean mayRecover;
        volatile int epoch;
        volatile String info = "";
        volatile String routeNote = "";
        int devBufFrames;
        int ringFrames;
        long emptyAt;
        // last PEQ state handed to the native side
        int[] lty;
        float[] lfr, lgn, lqq, lz;
        int ln;
        float lpre;
        boolean lon, llim;
        boolean peqSent;
        // 10.0 effect blocks: last Fx.ver / Fx.irVer handed to the native side
        int fxSent = -1;
        int irSent = -1;

        private Oboe(int rate, int ch, int fmt, boolean mayRecover) {
            this.rate = rate;
            this.ch = ch;
            this.fmt = fmt;
            this.isFloat = fmt == Nat.F32;
            this.mayRecover = mayRecover;
        }

        /**
         * Opens an Oboe stream. perf: 0 low latency, 1 standard, 2 power saving. strict = no fallback attempts and the stream must
         * come back with exactly the requested format, rate, channel count and device (used for bit-perfect).
         * Throws if the native library is missing or the stream cannot be opened as requested.
         */
        static Oboe open(int rate, int ch, int fmt, int deviceId, int perf, boolean exclusive, boolean strict, boolean mayRecover) throws Exception {
            if (!Nat.ok) {
                throw new Exception("native library not loaded: " + Nat.loadError);
            }
            Oboe s = new Oboe(rate, ch, fmt, mayRecover);
            s.h = Nat.nCreate();
            int rc = Nat.nOpen(s.h, rate, ch, fmt, deviceId, perf, exclusive ? 1 : 0, RING_MS, strict);
            s.info = Nat.nInfo(s.h);
            if (rc != 0) {
                String tried = Nat.field(s.info, "tried");
                s.release();
                throw new Exception("Oboe could not open the stream (" + Nat.nErrText(rc) + ") " + tried);
            }
            s.devBufFrames = Nat.intField(s.info, "buf", 0);
            s.ringFrames = Nat.intField(s.info, "ring", 0);
            s.syncPeq(true);
            s.syncFx(true);
            Nat.nBitPerfect(s.h, strict);  // 9.5: a strict (bit-perfect) stream disables every sample-altering stage in the native core
            Nat.nGuardConfig(s.h, Rec.auto());   // 10.9: automatic DSP recovery on / off
            return s;
        }

        /** OG70: the native DSP chain with no audio stream; the USB sink pulls processed floats from it. */
        static Oboe processor(int rate, int ch) {
            Oboe s = new Oboe(rate, ch, Nat.F32, false);
            s.h = Nat.nCreate();
            Nat.nConfigure(s.h, rate, ch);
            s.syncPeq(true);
            s.syncFx(true);
            Nat.nBitPerfect(s.h, false);
            Nat.nGuardConfig(s.h, Rec.auto());
            return s;
        }

        void process(float[] a, int n) {
            syncPeq(false);
            syncFx(false);
            synchronized (lk) {
                if (h != 0) {
                    Nat.nProcess(h, a, n);
                }
            }
        }

        @Override
        boolean isNative() {
            return true;
        }

        String info() {
            synchronized (lk) {
                if (h != 0) {
                    info = Nat.nInfo(h);
                }
            }
            return info;
        }

        /**
         * 10.0: hands the DSP Studio blocks (graphic EQ, compressor, dynamic EQ, saturation, limiter, convolution) to the native core when
         * they changed (or when force is set). Returns the impulse-response info string when an IR was (re)loaded, otherwise "".
         */
        String syncFx(boolean force) {
            if (!isFloat) {
                return "";
            }
            int v = Fx.ver, iv = Fx.irVer;
            if (!force && fxSent == v && irSent == iv) {
                return "";
            }
            String res = "";
            synchronized (lk) {
                if (h == 0) {
                    return "";
                }
                Fx.send(h);
                if (irSent != iv || force) {
                    if (Fx.convOn || irSent != -1) {
                        res = Fx.loadIr(h);
                        Fx.describeIr(res);
                    }
                    irSent = iv;
                }
                fxSent = v;
            }
            return res;
        }

        /** 10.0: {compressor max reduction dB, dynamic-EQ min gain dB, dynamic-EQ max gain dB} since the last call, or null. */
        float[] fxStats() {
            synchronized (lk) {
                return h == 0 ? null : Nat.nFxStats(h);
            }
        }

        /** Pushes the Parametric EQ settings (Px) to the native engine when they changed. */
        void syncPeq(boolean force) {
            if (!isFloat) {
                return;
            }
            int[] ty = Px.ty;
            float[] fr = Px.fr, gn = Px.gn, qq = Px.qq, z = Px.z;
            int n = Px.n;
            float pre = Px.pre;
            boolean on = Px.on && Fx.master, lim = Px.lim && Fx.master;
            if (!force && peqSent && ty == lty && fr == lfr && gn == lgn && qq == lqq && z == lz && n == ln && pre == lpre && on == lon && lim == llim) {
                return;
            }
            boolean reset = force || z != lz;
            synchronized (lk) {
                if (h == 0) {
                    return;
                }
                Nat.nPeq(h, n, ty, fr, gn, qq, pre, on, lim, reset);
            }
            lty = ty;
            lfr = fr;
            lgn = gn;
            lqq = qq;
            lz = z;
            ln = n;
            lpre = pre;
            lon = on;
            llim = lim;
            peqSent = true;
        }

        private void checkRoute() {
            long hh;
            synchronized (lk) {
                hh = h;
                if (hh == 0 || !Nat.nDisconnected(hh)) {
                    return;
                }
                if (!mayRecover || !isFloat) {
                    throw new IllegalStateException("The audio output was disconnected (USB DAC removed or re-routed)");
                }
                int rc = Nat.nRecover(hh);
                if (rc != 0) {
                    throw new IllegalStateException("The audio output was disconnected and could not be re-opened: " + Nat.nErrText(rc));
                }
                routeNote = "Output device changed during playback; continued on the system default route (not bit-perfect).";
            }
            syncPeq(true);
            syncFx(true);
        }

        private void pause1() {
            LockSupport.parkNanos(2000000L);
        }

        @Override
        void write(float[] a, int off, int n) {
            int e = epoch;
            int pos = off, left = n;
            while (left > 0) {
                syncPeq(false);
                syncFx(false);
                int took;
                synchronized (lk) {
                    if (h == 0) {
                        return;
                    }
                    took = Nat.nWriteFloats(h, a, pos, left) / 4;
                }
                if (took < 0) {
                    return;
                }
                pos += took;
                left -= took;
                if (left > 0) {
                    if (epoch != e) {
                        return;
                    }
                    checkRoute();
                    pause1();
                }
            }
        }

        @Override
        void writeBytes(byte[] a, int off, int n) {
            int e = epoch;
            int pos = off, left = n;
            while (left > 0) {
                int took;
                synchronized (lk) {
                    if (h == 0) {
                        return;
                    }
                    took = Nat.nWriteBytes(h, a, pos, left);
                }
                if (took < 0) {
                    return;
                }
                pos += took;
                left -= took;
                if (left > 0) {
                    if (epoch != e) {
                        return;
                    }
                    checkRoute();
                    pause1();
                }
            }
        }

        @Override
        void play() {
            synchronized (lk) {
                if (h != 0) {
                    Nat.nStart(h);
                }
            }
        }

        @Override
        void pause() {
            synchronized (lk) {
                if (h != 0) {
                    Nat.nPause(h, true);
                }
            }
        }

        @Override
        void pauseNow() {
            synchronized (lk) {
                if (h != 0) {
                    Nat.nPause(h, false);
                }
            }
        }

        @Override
        void flush() {
            epoch++;
            synchronized (lk) {
                if (h != 0) {
                    Nat.nFlush(h);
                }
            }
            emptyAt = 0;
        }

        @Override
        void stop() {
            synchronized (lk) {
                if (h != 0) {
                    Nat.nEof(h, true);
                }
            }
            emptyAt = 0;
        }

        @Override
        void release() {
            epoch++;
            long hh = 0;
            synchronized (lk) {
                hh = h;
                h = 0;      // every other accessor now returns at once, so a slow native close can no longer freeze the UI thread
            }
            if (hh != 0) {
                try {
                    Nat.nClose(hh);
                } finally {
                    Nat.nDestroy(hh);
                }
            }
        }

        @Override
        long head() {
            synchronized (lk) {
                return h == 0 ? 0 : Nat.nPlayed(h);
            }
        }

        @Override
        int underruns() {
            synchronized (lk) {
                if (h == 0) {
                    return 0;
                }
                return Nat.nUnderflows(h) + Math.max(0, Nat.nXruns(h));
            }
        }

        @Override
        int bufferFrames() {
            return ringFrames + devBufFrames;
        }

        @Override
        int rate() {
            return rate;
        }

        @Override
        void setVolume(float v) {
            synchronized (lk) {
                if (h != 0) {
                    Nat.nVolume(h, v);
                }
            }
        }

        @Override
        boolean drained() {
            int buffered;
            synchronized (lk) {
                if (h == 0) {
                    return true;
                }
                buffered = Nat.nBuffered(h);
            }
            if (buffered > 0) {
                emptyAt = 0;
                return false;
            }
            long now = System.nanoTime();
            if (emptyAt == 0) {
                emptyAt = now;
            }
            // the device still holds up to one buffer after the queue is empty
            long devMs = 20 + ((long) devBufFrames * 1000) / Math.max(1, rate);
            return (now - emptyAt) / 1000000L >= devMs;
        }

        @Override
        long drainBudgetMs() {
            return 250 + ((long) bufferFrames() * 1000) / Math.max(1, rate);
        }

        /** Latest mono samples as delivered to the device (after EQ / limiter); false if not enough yet. */
        boolean viz(float[] dst) {
            synchronized (lk) {
                return h != 0 && isFloat && Nat.nViz(h, dst);
            }
        }
    }
}
