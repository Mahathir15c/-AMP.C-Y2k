package com.aura.player;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 18.7: Atmos OBJECT decoding. Compressed E-AC-3 / TrueHD packets are piped into oadec (GPL-3.0, separate process), which
 * renders the objects to 7.1.4 (WAVE order, mask 0x2D63F) as 32-bit float. AMP360 then places those 12 speakers around the
 * head. No Android classes here, so the desktop test runs the same code.
 */
final class ObjStream implements AutoCloseable {
    static final int CHANNELS = 12, MASK = 0x2D63F;

    /** Fills buf with the next compressed packet; returns its size, or 0 at the end. */
    interface Packets {
        int next(byte[] buf) throws IOException;
    }

    private final Process proc;
    private final DataInputStream out;
    private final Thread feeder, errors;
    private final StringBuilder log = new StringBuilder();
    private volatile boolean closed;

    ObjStream(File binary, final Packets packets) throws IOException {
        proc = new ProcessBuilder(binary.getAbsolutePath(), "decode", "-", "--render", "7.1.4", "--format", "pcm",
                "--sample-format", "f32", "-o", "/proc/self/fd/1").start();
        out = new DataInputStream(proc.getInputStream());
        feeder = new Thread(() -> {
            byte[] buf = new byte[1 << 17];
            try (OutputStream in = proc.getOutputStream()) {
                int n;
                while (!closed && (n = packets.next(buf)) > 0) in.write(buf, 0, n);
            } catch (IOException ignored) {   // the decoder stopped reading
            }
        }, "amp360-feed");
        errors = new Thread(() -> {
            byte[] buf = new byte[1024];
            try (InputStream e = proc.getErrorStream()) {
                int n;
                while ((n = e.read(buf)) > 0) {
                    synchronized (log) {
                        log.append(new String(buf, 0, n));
                        if (log.length() > 4000) log.delete(0, log.length() - 4000);
                    }
                }
            } catch (IOException ignored) {
            }
        }, "amp360-err");
        feeder.start();
        errors.start();
    }

    private byte[] raw = new byte[0];

    /** Up to out.length / 12 frames of 7.1.4; 0 at the end (or if the decoder refused the stream; see {@link #message}). */
    int read(float[] dst) throws IOException {
        int want = dst.length / CHANNELS * CHANNELS * 4;
        if (raw.length < want) raw = new byte[want];
        int got = 0;
        while (got < want) {
            int n = out.read(raw, got, want - got);
            if (n < 0) break;
            got += n;
        }
        int frames = got / (CHANNELS * 4);
        ByteBuffer.wrap(raw, 0, frames * CHANNELS * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(dst, 0, frames * CHANNELS);
        return frames;
    }

    /**
     * Full object mode: decodes the whole programme into an ADM BWF file (one PCM track per bed channel / object, with the
     * OAMD positions as ADM metadata) that {@link Adm} and the AMP360 renderer read. Returns null on success, else why not.
     * cancelled is polled; base gets ".wav" appended by oadec.
     */
    static String exportAdm(File binary, Packets packets, File base, java.util.function.BooleanSupplier cancelled) throws IOException {
        File wav = new File(base.getPath() + ".wav");
        if (wav.exists() && !wav.delete()) return "cannot replace " + wav.getName();
        final Process p = new ProcessBuilder(binary.getAbsolutePath(), "decode", "-", "--format", "adm", "-o", base.getPath())
                .redirectErrorStream(true).start();
        final StringBuilder log = new StringBuilder();
        Thread reader = new Thread(() -> {
            byte[] b = new byte[1024];
            try (InputStream in = p.getInputStream()) {
                int n;
                while ((n = in.read(b)) > 0) {
                    synchronized (log) {
                        log.append(new String(b, 0, n));
                        if (log.length() > 4000) log.delete(0, log.length() - 4000);
                    }
                }
            } catch (IOException ignored) {
            }
        }, "amp360-export-log");
        reader.start();
        byte[] buf = new byte[1 << 17];
        try (OutputStream in = p.getOutputStream()) {
            int n;
            while ((n = packets.next(buf)) > 0) {
                if (cancelled.getAsBoolean()) {
                    p.destroy();
                    wav.delete();
                    return "cancelled";
                }
                in.write(buf, 0, n);
            }
        } catch (IOException ignored) {   // decoder stopped reading: its message says why
        }
        try {
            while (!p.waitFor(100, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (cancelled.getAsBoolean()) {
                    p.destroy();
                    wav.delete();
                    return "cancelled";
                }
            }
            reader.join(500);
        } catch (InterruptedException e) {
            p.destroy();
            Thread.currentThread().interrupt();
            return "interrupted";
        }
        if (p.exitValue() == 0 && wav.length() > 44) return null;
        wav.delete();
        synchronized (log) {
            String s = log.toString().trim();
            int i = s.lastIndexOf("error:");
            return "decoder exit " + p.exitValue() + ": " + (i >= 0 ? s.substring(i) : s.substring(s.lastIndexOf('\n') + 1));
        }
    }

    /** The decoder's last words, for diagnostics. */
    String message() {
        try {
            errors.join(200);
        } catch (InterruptedException ignored) {
        }
        synchronized (log) {
            String s = log.toString().trim();
            int i = s.lastIndexOf("error:");
            return i >= 0 ? s.substring(i) : s.substring(s.lastIndexOf('\n') + 1);
        }
    }

    @Override
    public void close() {
        closed = true;
        proc.destroy();
        try {
            out.close();
        } catch (IOException ignored) {
        }
        try {
            feeder.join(1000);
            errors.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
