package com.aura.player;

import android.app.ActivityManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.PowerManager;
import android.os.Process;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/** OG68 STEM Lab engine: decode, run the bundled htdemucs model on-device, mix / play and export the four stems. No network access. */
final class StemEngine {
    private StemEngine() {
    }

    static final String MODEL = "stem/htdemucs_og68.onnx";
    static final String[] NAMES = {"Vocals", "Drums", "Bass", "Other"};
    private static final int[] FILE_OF = {3, 0, 1, 2};   // UI order -> model order (drums, bass, other, vocals)

    // ---- job state, read by the screen ----
    static volatile boolean busy;
    static volatile int percent, version;
    static volatile String status = "";
    private static volatile boolean cancel;
    private static volatile OrtSession.RunOptions running;
    static int mode = 1;   // 0 low memory, 1 balanced, 2 high quality

    static File dir(Context c) {
        File d = new File(c.getNoBackupFilesDir(), "stems");   // hundreds of MB: never part of cloud backup
        d.mkdirs();
        return d;
    }

    static File stem(Context c, int ui) {
        return new File(dir(c), "stem" + FILE_OF[ui] + ".wav");
    }

    static String title(Context c) {
        File f = new File(dir(c), "title.txt");
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            byte[] b = new byte[(int) r.length()];
            r.readFully(b);
            return new String(b, "UTF-8");
        } catch (IOException e) {
            return null;   // no finished separation
        }
    }

    private static void say(String s, int pct) {
        status = s;
        percent = pct;
        version++;
    }

    static void cancel() {
        cancel = true;
        OrtSession.RunOptions r = running;
        if (r != null) {
            try {
                r.setTerminate(true);
            } catch (Exception ignored) {
                // the run has already finished
            }
        }
        say("Cancelling...", percent);
    }

    static synchronized void start(final Context app, final Uri uri, final String title) {
        if (busy) {
            return;
        }
        busy = true;
        cancel = false;
        StemPlayer.stop();
        say("Preparing...", 0);
        new Thread("stemlab") {
            @Override
            public void run() {
                Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + Process.THREAD_PRIORITY_LESS_FAVORABLE * 2);
                PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
                PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ampc:stemlab");
                wl.acquire(3 * 60 * 60 * 1000L);
                String end;
                try {
                    separate(app, uri, title);
                    end = "Done";
                } catch (InterruptedException e) {
                    end = "Cancelled";
                } catch (OutOfMemoryError e) {
                    end = "Not enough memory. Close other apps or use Low Memory mode.";
                } catch (Throwable t) {
                    end = cancel ? "Cancelled" : "Failed: " + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
                } finally {
                    new File(dir(app), "input.raw").delete();
                    if (wl.isHeld()) {
                        wl.release();
                    }
                }
                busy = false;
                say(end, end.equals("Done") ? 100 : 0);
            }
        }.start();
    }

    private static void separate(Context app, Uri uri, String title) throws Exception {
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        ((ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(mi);
        final int job = mode;   // the screen can change 'mode' while a job runs
        long floor = job == 0 ? 700_000_000L : 900_000_000L;
        if (mi.availMem < floor) {
            throw new IOException("about " + (floor / 1_000_000L) + " MB of free RAM is needed, " + (mi.availMem >> 20) + " MB is free. Close other apps and retry.");
        }
        File d = dir(app);
        new File(d, "title.txt").delete();
        for (int i = 0; i < 4; i++) {
            new File(d, "stem" + i + ".wav").delete();
        }
        File raw = new File(d, "input.raw");
        say("Reading audio...", 0);
        double[] stats = new double[3];   // sum, sum of squares, frames (mono)
        try (RandomAccessFile out = new RandomAccessFile(raw, "rw")) {
            out.setLength(0);
            decode(app, uri, out.getChannel(), stats);
        }
        long frames = (long) stats[2];
        if (frames < StemDsp.RATE) {
            throw new IOException("the track is too short or could not be decoded");
        }
        long need = frames * 8 * 4 + (64L << 20);
        if (d.getUsableSpace() < need) {
            throw new IOException("needs " + (need >> 20) + " MB of free storage");
        }
        float mean = (float) (stats[0] / frames);
        float std = (float) Math.sqrt(Math.max(0, stats[1] / frames - (double) mean * mean));

        say("Loading the model...", 0);
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        MappedByteBuffer model;
        try (AssetFileDescriptor fd = app.getAssets().openFd(MODEL); FileInputStream in = new FileInputStream(fd.getFileDescriptor())) {
            model = in.getChannel().map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getLength());
        }
        int cores = Runtime.getRuntime().availableProcessors();
        final long t0 = System.currentTimeMillis();
        final RandomAccessFile[] files = new RandomAccessFile[4];
        final long[] written = new long[4];
        final int seg = job == 0 ? StemDsp.SHORT_SEGMENT : StemDsp.SEGMENT;
        try (OrtSession.SessionOptions so = new OrtSession.SessionOptions()) {
            so.setIntraOpNumThreads(job == 0 ? 2 : Math.max(2, Math.min(job == 2 ? 6 : 4, cores - 2)));
            so.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            // Tiny attention weights become denormal floats, which many CPUs multiply very slowly.
            so.addConfigEntry("session.set_denormal_as_zero", "1");
            if (job == 0) {
                so.setCPUArenaAllocator(false);
                so.setMemoryPatternOptimization(false);
            }
            // CPU execution provider only. No accelerator is enabled, so none is claimed.
            try (OrtSession session = env.createSession(model, so);
                 FileInputStream rawIn = new FileInputStream(raw);
                 Chunk chunk = new Chunk(env, session, seg)) {
                for (int i = 0; i < 4; i++) {
                    files[i] = new RandomAccessFile(new File(d, "stem" + i + ".wav"), "rw");
                    files[i].write(StemDsp.wavHeader(0));
                }
                final FileChannel rc = rawIn.getChannel();
                final ByteBuffer read = ByteBuffer.allocate(seg * 8).order(ByteOrder.LITTLE_ENDIAN);
                final ByteBuffer write = ByteBuffer.allocate(seg * 8).order(ByteOrder.LITTLE_ENDIAN);
                int overlap = job == 2 ? seg / 2 : seg / 4;
                say("Separating... (several minutes on a phone)", 0);
                StemDsp.separate((frame, dst, n) -> {
                    read.clear();
                    read.limit(n * 8);
                    while (read.hasRemaining() && rc.read(read, frame * 8 + read.position()) > 0) {
                        // keep reading
                    }
                    int got = read.position() / 8;
                    read.flip();
                    read.asFloatBuffer().get(dst, 0, got * 2);
                    return got;
                }, frames, seg, overlap, mean, std, chunk, (k, block, n) -> {
                    write.clear();
                    write.asFloatBuffer().put(block, 0, n * 2);
                    files[k].write(write.array(), 0, n * 8);
                    written[k] += n;
                }, new StemDsp.Progress() {
                    @Override
                    public boolean cancelled() {
                        return cancel;
                    }

                    @Override
                    public void step(int done, int total) {
                        long left = (System.currentTimeMillis() - t0) / done * (total - done) / 1000;
                        say("Separating part " + done + " of " + total + " - about " + (left / 60) + " min " + (left % 60) + " s left", done * 100 / total);
                    }
                });
                for (int i = 0; i < 4; i++) {
                    files[i].seek(0);
                    files[i].write(StemDsp.wavHeader(written[i]));
                }
            }
            try (RandomAccessFile t = new RandomAccessFile(new File(d, "title.txt"), "rw")) {
                t.setLength(0);
                t.write(title.getBytes("UTF-8"));
            }
        } finally {
            for (RandomAccessFile f : files) {
                if (f != null) {
                    f.close();
                }
            }
        }
    }

    /** One model call. Input and output tensors wrap direct buffers that are created once and reused for every chunk. */
    private static final class Chunk implements StemDsp.Model, AutoCloseable {
        private final OrtSession session;
        private final StemFft fft;
        private final FloatBuffer mix, spec, specOut, waveOut;
        private final Map<String, OnnxTensor> in = new HashMap<>(), out = new HashMap<>();

        Chunk(OrtEnvironment env, OrtSession session, int seg) throws Exception {
            this.session = session;
            fft = new StemFft(seg);
            int bins = StemFft.BINS, t = fft.frames;
            mix = floats(2 * seg);
            spec = floats(4 * bins * t);
            specOut = floats(16 * bins * t);
            waveOut = floats(8 * seg);
            try {
                in.put("mix", OnnxTensor.createTensor(env, mix, new long[]{1, 2, seg}));
                in.put("spec", OnnxTensor.createTensor(env, spec, new long[]{1, 4, bins, t}));
                out.put("spec_out", OnnxTensor.createTensor(env, specOut, new long[]{1, 4, 4, bins, t}));
                out.put("wave_out", OnnxTensor.createTensor(env, waveOut, new long[]{1, 4, 2, seg}));
            } catch (Exception e) {
                close();
                throw e;
            }
        }

        private static FloatBuffer floats(int n) {
            return ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        }

        @Override
        public void run(float[] planar, float[][] stems) throws Exception {
            mix.duplicate().put(planar);
            fft.forward(planar, spec);
            try (OrtSession.RunOptions ro = new OrtSession.RunOptions()) {
                running = ro;
                if (cancel) {
                    throw new InterruptedException("Cancelled");
                }
                // pinned outputs: ONNX Runtime writes into our buffers; closing the result leaves them alive
                try (OrtSession.Result ignored = session.run(in, Collections.<String>emptySet(), out, ro)) {
                    fft.inverse(specOut, waveOut, stems);
                } finally {
                    running = null;
                }
            }
        }

        @Override
        public void close() {
            for (OnnxTensor t : in.values()) {
                t.close();
            }
            for (OnnxTensor t : out.values()) {
                t.close();
            }
        }
    }

    /** Decodes the whole track to interleaved stereo float at 44.1 kHz. */
    private static void decode(Context c, Uri uri, FileChannel out, double[] stats) throws Exception {
        Engine.T pt = new Engine.T();
        pt.u = uri;
        if (Dxd.probeDsd(c, pt) != null) {
            throw new IOException("DSD files are not supported by STEM Lab");
        }
        Wav wv = Dxd.probe(c, pt);
        if (Dxd.wantsNative(wv)) {
            try (android.os.ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(uri, "r")) {
                Wav.Reader rd = new Wav.Reader(new FileInputStream(pfd.getFileDescriptor()).getChannel(), wv);
                StemDsp.Resampler rs = new StemDsp.Resampler(wv.rate, StemDsp.RATE);
                float[] buf = new float[16384];
                int n;
                while ((n = rd.read(buf, 8192, 2)) > 0) {
                    check();
                    save(out, rs.push(buf, n), stats);
                }
                save(out, rs.flush(), stats);
            }
            return;
        }
        MediaExtractor ex = new MediaExtractor();
        Codec codec = null;
        try {
            ex.setDataSource(c, uri, null);
            MediaFormat format = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                if (f.getString("mime").startsWith("audio/")) {
                    format = f;
                    ex.selectTrack(i);
                    break;
                }
            }
            if (format == null) {
                throw new IOException("no audio stream");
            }
            String mime = format.getString("mime");
            if (!mime.equals("audio/raw")) {
                format.setInteger("pcm-encoding", 4);
            }
            codec = Codec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            StemDsp.Resampler rs = null;
            int ch = 2, enc = 2;
            boolean inDone = false;
            while (true) {
                check();
                if (!inDone) {
                    int in = codec.dequeueInputBuffer(4000L);
                    if (in >= 0) {
                        int n = ex.readSampleData(codec.getInputBuffer(in), 0);
                        if (n < 0) {
                            codec.queueInputBuffer(in, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            codec.queueInputBuffer(in, 0, n, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int o = codec.dequeueOutputBuffer(info, 4000L);
                if (o < 0) {
                    continue;
                }
                if (info.size > 0) {
                    if (rs == null) {
                        MediaFormat of = codec.getOutputFormat();
                        int rate = of.containsKey("sample-rate") ? of.getInteger("sample-rate") : format.getInteger("sample-rate");
                        ch = of.containsKey("channel-count") ? of.getInteger("channel-count") : format.getInteger("channel-count");
                        enc = of.containsKey("pcm-encoding") ? of.getInteger("pcm-encoding") : 2;
                        rs = new StemDsp.Resampler(rate, StemDsp.RATE);
                    }
                    ByteBuffer b = codec.getOutputBuffer(o);
                    b.order(ByteOrder.LITTLE_ENDIAN);
                    int bytes = Engine.bytes(enc), frames = info.size / (bytes * ch);
                    float[] f = new float[frames * 2];
                    for (int i = 0; i < frames; i++) {
                        int at = info.offset + i * ch * bytes;
                        f[i * 2] = Engine.sample(b, at, enc);
                        f[i * 2 + 1] = ch > 1 ? Engine.sample(b, at + bytes, enc) : f[i * 2];
                    }
                    save(out, rs.push(f, frames), stats);
                }
                codec.releaseOutputBuffer(o, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    break;
                }
            }
            if (rs != null) {
                save(out, rs.flush(), stats);
            }
        } finally {
            if (codec != null) {
                try {
                    codec.stop();
                } catch (Exception ignored) {
                    // codec never started
                }
                codec.release();
            }
            ex.release();
        }
    }

    private static void check() throws InterruptedException {
        if (cancel) {
            throw new InterruptedException("Cancelled");
        }
    }

    private static void save(FileChannel out, float[] f, double[] stats) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(f.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        b.asFloatBuffer().put(f);
        while (b.hasRemaining()) {
            out.write(b);
        }
        for (int i = 0; i + 1 < f.length; i += 2) {
            double m = (f[i] + f[i + 1]) * 0.5;
            stats[0] += m;
            stats[1] += m * m;
            stats[2]++;
        }
    }

    /** Copies one stem to Music/AMP.C Stems (call off the UI thread). */
    static void export(Context c, int ui) throws IOException {
        String t = title(c);
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, (t == null ? "track" : t).replaceAll("[^\\p{L}\\p{M}\\p{N} ._-]", "_") + " - " + NAMES[ui] + ".wav");
        v.put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/AMP.C Stems");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri u = c.getContentResolver().insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v);
        if (u == null) {
            throw new IOException("could not create the file");
        }
        try (FileInputStream in = new FileInputStream(stem(c, ui)); OutputStream out = c.getContentResolver().openOutputStream(u)) {
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) {
                out.write(b, 0, n);
            }
        } catch (IOException e) {
            c.getContentResolver().delete(u, null, null);
            throw e;
        }
        v.clear();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        c.getContentResolver().update(u, v, null, null);
    }

    /** Sample-locked four-stem player: all stems are read with the same frame index. */
    static final class StemPlayer {
        private StemPlayer() {
        }

        static final float[] db = new float[4];
        static final boolean[] mute = new boolean[4], solo = new boolean[4];
        static volatile boolean playing;
        static volatile long frame, total;
        private static volatile long seekTo = -1;
        private static Thread thread;

        static void seek(long to) {
            to = Math.max(0, Math.min(to, total - 1));
            frame = to;
            if (playing) {
                seekTo = to;
            }
        }

        /** Stem length in frames, known before the first Play. */
        static long length(Context c) {
            if (title(c) != null) {
                total = Math.max(0, (stem(c, 0).length() - 44) / 8);
            }
            return total;
        }

        static synchronized void play(final Context c) {
            if (playing || title(c) == null) {
                return;
            }
            if (Engine.I != null) {
                Engine.I.setPaused(true);
            }
            playing = true;
            thread = new Thread("stemplay") {
                @Override
                public void run() {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
                    mixLoop(c);
                }
            };
            thread.start();
        }

        static synchronized void stop() {
            playing = false;
            if (thread != null) {
                try {
                    thread.join(600);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                thread = null;
            }
        }

        private static void mixLoop(Context c) {
            RandomAccessFile[] f = new RandomAccessFile[4];
            AudioTrack at = null;
            try {
                for (int i = 0; i < 4; i++) {
                    f[i] = new RandomAccessFile(stem(c, i), "r");
                }
                total = (f[0].length() - 44) / 8;
                if (frame >= total) {
                    frame = 0;
                }
                AudioFormat fmt = new AudioFormat.Builder().setSampleRate(StemDsp.RATE).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build();
                at = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(fmt).setBufferSizeInBytes(Math.max(1 << 16, AudioTrack.getMinBufferSize(StemDsp.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)))
                    .build();
                seekTo = -1;
                at.play();
                byte[] raw = new byte[2048 * 8];
                float[] mix = new float[2048 * 2], last = StemDsp.gains(db, mute, solo);
                while (playing && frame < total && (Engine.I == null || Engine.I.paused || Engine.I.cur() == null)) {
                    long jump = seekTo;
                    if (jump >= 0) {
                        seekTo = -1;
                        frame = jump;
                        at.pause();
                        at.flush();
                        at.play();
                    }
                    int n = (int) Math.min(2048, total - frame);
                    float[] g = StemDsp.gains(db, mute, solo);
                    java.util.Arrays.fill(mix, 0f);
                    for (int k = 0; k < 4; k++) {
                        f[k].seek(44 + frame * 8);
                        f[k].readFully(raw, 0, n * 8);
                        FloatBuffer s = ByteBuffer.wrap(raw, 0, n * 8).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
                        for (int i = 0; i < n * 2; i++) {
                            float gain = last[k] + (g[k] - last[k]) * (i / 2) / n;   // ramp: no clicks on mute / solo
                            mix[i] += s.get(i) * gain;
                        }
                    }
                    last = g;
                    for (int i = 0; i < n * 2; i++) {
                        mix[i] = Math.max(-1f, Math.min(1f, mix[i]));
                    }
                    if (at.write(mix, 0, n * 2, AudioTrack.WRITE_BLOCKING) < 0) {
                        break;
                    }
                    frame += n;
                }
            } catch (Exception e) {
                status = "Playback failed: " + e.getMessage();
            } finally {
                playing = false;
                if (at != null) {
                    at.release();
                }
                for (RandomAccessFile x : f) {
                    if (x != null) {
                        try {
                            x.close();
                        } catch (IOException ignored) {
                            // read-only handle
                        }
                    }
                }
                version++;
            }
        }
    }
}
