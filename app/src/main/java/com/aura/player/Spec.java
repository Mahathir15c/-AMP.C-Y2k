package com.aura.player;

import android.content.Context;
import java.io.InputStream;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.MediaCodec;
import android.media.MediaCrypto;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.view.Surface;
import com.aura.player.Dsp;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;

/** Decodes a whole file with MediaCodec and runs Dsp.Acc over it to produce an analysis (Spec.Out). */
public class Spec {

    /** Progress callback for the analysis run. */
    public interface CB {
        boolean cancelled();

        void p(int i);
    }

    /** Result of a spectrum/analysis run (format info, decoder, Dsp.Result, cover art). */
    public static class Out {
        public int ch;
        public String codec;
        public int declBits;
        public String decoder;
        public double dur;
        public Bitmap img;
        public boolean lossy;
        public String mime;
        public String pcm;
        public Dsp.Result r;
        public int rate;
        public long size;
        public String title;
    }

    /** Reads the declared bit depth from a WAV (offset 34) or FLAC (STREAMINFO) header; 0 if unknown. */
    /** Reads the declared bit depth from a WAV or FLAC header; 0 if unknown. */
    static int declBits(Context context, Uri uri) {
        int i = 0;
        InputStream in = null;
        try {
            in = context.getContentResolver().openInputStream(uri);
            byte[] bArr = new byte[64];
            if (in.read(bArr) >= 42) {
                if (bArr[0] != 82 || bArr[1] != 73 || bArr[2] != 70 || bArr[3] != 70) {
                    if (bArr[0] == 102 && bArr[1] == 76 && bArr[2] == 97 && bArr[3] == 67) {
                        i = (((bArr[21] & 255) >> 4) | ((bArr[20] & 1) << 4)) + 1;
                    }
                } else {
                    i = ((bArr[35] & 255) << 8) | (bArr[34] & 255);
                }
            }
        } catch (Throwable th) {
            // any failure (I/O, null stream) yields the 0 collected so far
        }
        if (in != null) {
            try { in.close(); } catch (Throwable ignored) { }
        }
        return i;
    }

    /** Human-readable name of an Android PCM encoding constant. */
    static String encName(int i) {
        return i == 4 ? "32-bit float" : i == 22 ? "32-bit int" : i == 21 ? "24-bit int" : i == 3 ? "8-bit" : "16-bit int";
    }

    /** Runs the analysis: extractor + codec decode, feeding Dsp.Acc; reports progress through CB. */
    public static Out run(Context context, Uri uri, String str, CB cb) throws Exception {
        Out out = new Out();
        out.title = str;
        out.declBits = declBits(context, uri);
        Integ.prepare(context, uri);   // 10.9: FLAC STREAMINFO (bit depth and stored MD5) for the integrity check
        try {
            AssetFileDescriptor openAssetFileDescriptor = context.getContentResolver().openAssetFileDescriptor(uri, "r");
            out.size = openAssetFileDescriptor.getLength();
            openAssetFileDescriptor.close();
        } catch (Throwable th) {
        }
        Engine.T pt = new Engine.T();
        pt.u = uri;
        Dsd dsd = Dxd.probeDsd(context, pt);
        if (dsd != null) {
            if (!dsd.supported()) {
                throw new Exception(dsd.dst ? "DST-compressed DSDIFF cannot be analysed" : "This DSD file has no readable audio data");
            }
            return runDsd(context, uri, str, cb, dsd, out);
        }
        Wav wv = Dxd.probe(context, pt);
        if (Dxd.wantsNative(wv)) {
            return runNative(context, uri, str, cb, wv, out);
        }
        MediaExtractor mediaExtractor = new MediaExtractor();
        mediaExtractor.setDataSource(context, uri, (Map<String, String>) null);
        MediaFormat mediaFormat = null;
        int i3 = 0;
        while (true) {
            if (i3 >= mediaExtractor.getTrackCount()) {
                i3 = -1;
                break;
            }
            MediaFormat trackFormat = mediaExtractor.getTrackFormat(i3);
            if (trackFormat.getString("mime").startsWith("audio/")) {
                mediaFormat = trackFormat;
                break;
            }
            i3++;
        }
        if (i3 < 0) {
            throw new Exception("No audio stream");
        }
        mediaExtractor.selectTrack(i3);
        String string = mediaFormat.getString("mime");
        long j = mediaFormat.containsKey("durationUs") ? mediaFormat.getLong("durationUs") : 0L;
        out.mime = string;
        out.codec = string.substring(6).toUpperCase();
        out.dur = j / 1000000.0d;
        out.lossy = string.equals("audio/mpeg") || string.equals("audio/mp4a-latm") || string.equals("audio/vorbis") || string.equals("audio/opus") || string.equals("audio/3gpp") || string.equals("audio/ac3") || string.equals("audio/eac3");
        if (!string.equals("audio/raw")) {
            mediaFormat.setInteger("pcm-encoding", 4);
        }
        Codec codec = Codec.createDecoderByType(string);
        Dsp.Acc acc2 = null;
        try {
            codec.configure(mediaFormat, (Surface) null, (MediaCrypto) null, 0);
            codec.start();
            out.decoder = codec.getName();
            if (codec.bits() > 0) {
                out.declBits = codec.bits();
            }
            int chans = 2;
            int enc = 2;
            boolean inputDone = false;
            boolean outputDone = false;
            MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
            while (!outputDone) {
                if (cb != null && cb.cancelled()) {
                    throw new Exception("Cancelled");
                }
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(4000L);
                    if (inIdx >= 0) {
                        int n = mediaExtractor.readSampleData(codec.getInputBuffer(inIdx), 0);
                        if (n < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, n, mediaExtractor.getSampleTime(), 0);
                            mediaExtractor.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(bufferInfo, 4000L);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    out.rate = of.getInteger("sample-rate");
                    chans = of.getInteger("channel-count");
                    out.ch = chans;
                    enc = of.containsKey("pcm-encoding") ? of.getInteger("pcm-encoding") : 2;
                    out.pcm = encName(enc);
                    acc2 = new Dsp.Acc(out.rate, chans, ((long) out.rate * j) / 1000000L, true);
                } else if (outIdx >= 0) {
                    if (acc2 == null) {
                        // some decoders never send a format-change; fall back to the input format
                        MediaFormat of = codec.getOutputFormat();
                        out.rate = of.containsKey("sample-rate") ? of.getInteger("sample-rate") : mediaFormat.getInteger("sample-rate");
                        chans = of.containsKey("channel-count") ? of.getInteger("channel-count") : mediaFormat.getInteger("channel-count");
                        out.ch = chans;
                        enc = of.containsKey("pcm-encoding") ? of.getInteger("pcm-encoding") : 2;
                        out.pcm = encName(enc);
                        acc2 = new Dsp.Acc(out.rate, chans, ((long) out.rate * j) / 1000000L, true);
                    }
                    if (bufferInfo.size > 0) {
                        ByteBuffer outputBuffer = codec.getOutputBuffer(outIdx);
                        outputBuffer.order(ByteOrder.LITTLE_ENDIAN);
                        int bytes = Engine.bytes(enc);
                        int frames = bufferInfo.size / (bytes * chans);
                        float[] fArr = new float[frames * chans];
                        for (int k = 0; k < frames * chans; k++) {
                            fArr[k] = Engine.sample(outputBuffer, bufferInfo.offset + (k * bytes), enc);
                        }
                        acc2.add(fArr, frames);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if (cb != null && j > 0) {
                        cb.p((int) Math.min(99L, (bufferInfo.presentationTimeUs * 100) / j));
                    }
                    if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                }
            }
        } finally {
            try { codec.stop(); } catch (Exception e) { }
            codec.release();
            mediaExtractor.release();
        }
        if (acc2 == null) {
            throw new Exception("Nothing decoded");
        }
        return finish(acc2, out, str);
    }

    /** Classification, DXD notes and the spectrogram image (shared by the codec and native-WAV paths). */
    static Out finish(Dsp.Acc acc2, Out out, String str) {
        Integ.fileTitle = str;
        Adv.lastTitle = str;
        out.r = acc2.finish();
        if (out.dur == 0.0d) {
            out.dur = out.r.frames / out.rate;
        }
        Dsp.classify(out.r, out.lossy, out.declBits, out.rate, out.dur);
        if (Dxd.isDxd(out.rate)) {
            out.r.okEv.add(0, String.format("DXD-class file (%s): content reaches %.1f kHz = %.0f%% of the %.1f kHz Nyquist band.", Dxd.khz(out.rate), out.r.cutoff / 1000.0f, 100.0f * out.r.cutoff / (out.rate / 2.0f), out.rate / 2000.0f));
            out.r.okEv.add(1, out.r.cutoff > 40000.0f ? "Ultrasonic content above 40 kHz is present (the extra bandwidth of the format is actually used)." : "No content above 40 kHz: the extra bandwidth of the format is unused.");
        }
        Bitmap createBitmap = Bitmap.createBitmap(out.r.px, Dsp.W, Dsp.H, Bitmap.Config.ARGB_8888);
        Bitmap createBitmap2 = Bitmap.createBitmap(970, 582, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(createBitmap2);
        Th.dc(canvas, -16247798);
        canvas.drawBitmap(createBitmap, 56.0f, 34.0f, (Paint) null);
        Paint paint = new Paint(1);
        Th.pc(paint, Y.LF);
        paint.setTextSize(13.0f);
        canvas.drawText(str + "  —  " + (out.rate / 1000.0f) + " kHz", 56.0f, 20.0f, paint);
        float f = out.rate / 2.0f;
        float f2 = tickStep(f);
        float f3 = 0.0f;
        while (true) {
            float f4 = f3;
            if (f4 > f) {
                break;
            }
            float f5 = 546.0f - ((f4 / f) * 512.0f);
            canvas.drawText(((int) (f4 / 1000.0f)) + "k", 14.0f, 4.0f + f5, paint);
            canvas.drawRect(50.0f, f5, 56.0f, 1.0f + f5, paint);
            f3 = f4 + f2;
        }
        for (int i8 = 0; i8 <= 6; i8++) {
            int i9 = (int) ((out.dur * i8) / 6.0d);
            canvas.drawText((i9 / 60) + ":" + String.format("%02d", Integer.valueOf(i9 % 60)), 40.0f + ((i8 / 6.0f) * 900.0f), 566.0f, paint);
        }
        out.img = createBitmap2;
        return out;
    }

    /** Frequency-axis tick spacing: 1/2/5 x 10^n Hz giving at most about 9 ticks, never finer than 2 kHz. */
    static float tickStep(float nyq) {
        if (nyq <= 14000.0f) {
            return 2000.0f;
        }
        if (nyq <= 30000.0f) {
            return 4000.0f;
        }
        double raw = nyq / 8.0, mag = Math.pow(10.0, Math.floor(Math.log10(raw)));
        double m = raw / mag;
        double nice = m <= 1 ? 1 : m <= 2 ? 2 : m <= 5 ? 5 : 10;
        return (float) Math.max(8000.0, nice * mag);
    }

    /** 8.0: analysis of DSF / DSDIFF files: the DSD is converted to PCM (16:1, then 2:1 stages down to at most 352.8 kHz) and analysed like any PCM file. */
    static Out runDsd(Context context, Uri uri, String str, CB cb, Dsd d, Out out) throws Exception {
        int base = d.rate / 16;
        int k = Dxd.factor(base, 352800);
        int rate = base >> k;
        int oc = d.ch > 1 ? 2 : 1;
        out.mime = "audio/x-dsd";
        out.codec = d.containerName() + " " + d.level();
        out.decoder = "Aura DSD to PCM converter";
        out.rate = rate;
        out.ch = oc;
        out.declBits = 1;
        out.pcm = "DSD 1-bit, analysed as float at " + Dxd.khz(rate);
        out.dur = d.bytes * 8.0 / d.rate;
        out.lossy = false;
        android.os.ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "r");
        long total = (d.bytes / 2) >> k;
        Dsp.Acc acc = new Dsp.Acc(rate, oc, total, true);
        try {
            java.nio.channels.FileChannel fc = new java.io.FileInputStream(pfd.getFileDescriptor()).getChannel();
            Dsd.Reader rd = new Dsd.Reader(fc, d);
            Dsd.Dec conv = new Dsd.Dec(d.rate, oc);
            Dxd.Chain chain = k > 0 ? new Dxd.Chain(base, oc, k) : null;
            int fr = Math.max(8192, base / 10);
            fr -= fr % (1 << k);
            fr -= fr % 2;
            int n = fr * 2;
            byte[][] in = new byte[oc][n];
            float[] buf = new float[fr * oc];
            int lastP = -1;
            while (true) {
                if (cb != null && cb.cancelled()) {
                    throw new Exception("Cancelled");
                }
                int got = rd.read(in, n);
                got -= got % 2;
                if (got <= 0) {
                    break;
                }
                int cn = conv.process(in, got, buf);
                float[] data = buf;
                int dn = cn;
                if (chain != null) {
                    dn = chain.process(buf, cn);
                    data = chain.result();
                }
                if (dn > 0) {
                    acc.add(data, dn);
                }
                if (cb != null && d.bytes > 0) {
                    int p = (int) Math.min(99L, (rd.position() * 100) / d.bytes);
                    if (p != lastP) {
                        lastP = p;
                        cb.p(p);
                    }
                }
            }
        } finally {
            try {
                pfd.close();
            } catch (Throwable th) {
            }
        }
        return finish(acc, out, str);
    }

    /** 7.7: analysis of RIFF (above 192 kHz), RF64, BW64 and Wave64 files with the built-in reader. */
    static Out runNative(Context context, Uri uri, String str, CB cb, Wav w, Out out) throws Exception {
        out.mime = "audio/x-wav";
        out.codec = w.containerName();
        out.decoder = "Aura native WAV reader";
        out.rate = w.rate;
        out.ch = w.ch;
        out.declBits = w.validBits > 0 ? w.validBits : w.bits;
        out.pcm = w.tag == 3 ? "float" + w.bits + " (native)" : "int" + w.bits + " (native)";
        out.dur = w.frames / (double) w.rate;
        out.lossy = false;
        int oc = Math.min(2, Math.max(1, w.ch));
        android.os.ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "r");
        Dsp.Acc acc = new Dsp.Acc(w.rate, oc, w.frames, true);
        try {
            java.nio.channels.FileChannel fc = new java.io.FileInputStream(pfd.getFileDescriptor()).getChannel();
            Wav.Reader rd = new Wav.Reader(fc, w);
            int fr = Math.max(8192, w.rate / 10);
            float[] buf = new float[fr * oc];
            int lastP = -1;
            while (true) {
                if (cb != null && cb.cancelled()) {
                    throw new Exception("Cancelled");
                }
                int n = rd.read(buf, fr, oc);
                if (n <= 0) {
                    break;
                }
                acc.add(buf, n);
                if (cb != null && w.frames > 0) {
                    int p = (int) Math.min(99L, (rd.position() * 100) / w.frames);
                    if (p != lastP) {
                        lastP = p;
                        cb.p(p);
                    }
                }
            }
        } finally {
            try {
                pfd.close();
            } catch (Throwable th) {
            }
        }
        return finish(acc, out, str);
    }
}
