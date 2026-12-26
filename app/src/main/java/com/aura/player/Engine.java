package com.aura.player;

import android.os.ParcelFileDescriptor;
import java.io.FileInputStream;
import java.nio.channels.FileChannel;
import java.util.Arrays;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioMixerAttributes;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaCrypto;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;

/** Playback engine (static singleton): MediaExtractor + MediaCodec decode, EQ/DSP/Parametric EQ, AudioTrack output, queue, sleep timer, USB DAC / bit-perfect handling. */
public class Engine {
    public static Engine I = null;
    static final int RING = 65536;
    final AudioManager am;
    public float bal;
    public volatile boolean bitPerfectActive;
    final Context c;
    public volatile float dspMs;
    public volatile long durMs;
    public boolean eqOn;
    public volatile int eqVer;
    AudioFocusRequest fr;
    volatile int gen;
    public boolean inv;
    public volatile Sink live;
    volatile Out liveOut;
    volatile boolean lost;
    public boolean mono;
    public Runnable onChange;
    volatile boolean over;
    public volatile boolean paused;
    /** 10.4: quality badge of the track that is playing ("" until the stream format is known). */
    public volatile Qual.Tag qual = Qual.EMPTY;
    public volatile long posMs;
    public float pre;
    public int repeat;
    public boolean shuffle;
    public volatile long sleepAt;
    public Runnable svc;
    /** 9.7: lightweight hook the service uses to republish only the playback position (lock screen / notification slider). */
    public Runnable svcPos;
    public boolean swap;
    public boolean xfeed;
    static final float[] EF = {31.0f, 62.0f, 125.0f, 250.0f, 500.0f, 1000.0f, 2000.0f, 4000.0f, 8000.0f, 16000.0f};
    static final Object LOCK = new Object();
    public final List<T> list = new CopyOnWriteArrayList();
    public volatile int idx = -1;
    public volatile String path = "";
    public boolean bp = true;
    public float vol = 1.0f;
    public final float[] eq = new float[10];
    public float width = 1.0f;
    public volatile String bpNote = "";
    final LruCache<String, Bitmap> ac = new LruCache<String, Bitmap>(100663296) {
        /* JADX INFO: Access modifiers changed from: protected */
        @Override
        public int sizeOf(String str, Bitmap bitmap) {
            return bitmap.getByteCount();
        }
    };
    final HashSet<String> noArt = new HashSet<>();
    final Handler h = new Handler(Looper.getMainLooper());
    volatile long seekMs = -1;
    final AudioAttributes aa = new AudioAttributes.Builder().setUsage(1).setContentType(2).build();
    final Random rnd = new Random();
    final Runnable slp = new java.lang.Runnable() { @Override public void run() {
        Engine.this.sleepAt = 0L;
        final Sink audioTrack = Engine.this.live;
        if (audioTrack != null) {
            final int[] iArr = {0};
            Engine.this.h.post(new Runnable() {
                @Override
                public void run() {
                    int[] iArr2 = iArr;
                    iArr2[0] = iArr2[0] + 1;
                    try {
                        audioTrack.setVolume(Math.max(0.0f, 1.0f - (iArr[0] / 30.0f)) * Engine.this.vol);
                    } catch (Exception e) {
                    }
                    if (iArr[0] < 30) {
                        Engine.this.h.postDelayed(this, 100L);
                        return;
                    }
                    Engine.this.setPaused(true);
                    try {
                        audioTrack.setVolume(Engine.this.bitPerfectActive ? 1.0f : Engine.this.vol);
                    } catch (Exception e2) {
                    }
                }
            });
        } else {
            Engine.this.setPaused(true);
        }
    } };

    /** Releases audio focus. */
    void abandonFocus() {
        AudioFocusRequest audioFocusRequest = this.fr;
        if (audioFocusRequest != null) {
            this.am.abandonAudioFocusRequest(audioFocusRequest);
        }
    }

    public static class T {
        public long added;
        public String album = "";
        public String artist;
        public long dur;
        public boolean pn;
        public String title;
        public Uri u;
        /** 7.7: WAV-family header (null if not probed or not WAV), sample rate and DXD flag. */
        public Wav wav;
        public boolean probed;
        public int rate;
        public boolean dxd;
        /** 8.0: DSF / DSDIFF header (null if not probed or not DSD). */
        public Dsd dsd;
        public boolean dsdProbed;

        public T copy() {
            T t = new T();
            t.u = this.u;
            t.title = this.title;
            t.artist = this.artist;
            t.album = this.album;
            t.dur = this.dur;
            t.added = this.added;
            t.wav = this.wav;
            t.probed = this.probed;
            t.rate = this.rate;
            t.dxd = this.dxd;
            t.dsd = this.dsd;
            t.dsdProbed = this.dsdProbed;
            return t;
        }
    }

    static class Out {
        Sink at;
        /** 9.0: true when the native engine applies the Parametric EQ / limiter (Java Px.run is skipped). */
        boolean nativePeq;
        /** 9.0: one-line description of the output engine for the signal path. */
        String engine = "AudioTrack (classic)";
        boolean mix;
        int oc;
        int rate;
        AudioDeviceInfo usb;
        volatile long wr;
        float xa;
        float xl;
        float xr;
        int enc = 4;
        int ver = -1;
        double[] co = new double[50];
        double[] z = new double[80];
        float pre = 1.0f;
        float[] ring = new float[Engine.RING];

        Out() {
        }
    }

    static class Dec {
        boolean in;
        Codec mc;
        int rate;
        String src;
        MediaExtractor ex = new MediaExtractor();
        int ch = 2;
        int oc = 2;
        int pe = 2;

        Dec() {
        }

        static Dec start(Context context, Uri uri) throws Exception {
            MediaFormat mediaFormat;
            Dec dec = new Dec();
            dec.ex.setDataSource(context, uri, (Map<String, String>) null);
            int i = 0;
            while (true) {
                if (i >= dec.ex.getTrackCount()) {
                    mediaFormat = null;
                    i = -1;
                    break;
                }
                mediaFormat = dec.ex.getTrackFormat(i);
                if (mediaFormat.getString("mime").startsWith("audio/")) {
                    break;
                }
                i++;
            }
            if (i < 0) {
                dec.ex.release();
                throw new Exception("No audio stream in this file");
            }
            dec.ex.selectTrack(i);
            String string = mediaFormat.getString("mime");
            dec.src = string.substring(6).toUpperCase();
            if (!string.equals("audio/raw")) {
                mediaFormat.setInteger("pcm-encoding", 4);
            }
            mediaFormat.setInteger("max-output-channel-count", 99);   // do not let the platform fold multichannel down
            dec.mc = Codec.createDecoderByType(string);
            dec.mc.configure(mediaFormat, (Surface) null, (MediaCrypto) null, 0);
            dec.mc.start();
            return dec;
        }

        void stop() {
            try {
                this.mc.stop();
            } catch (Exception e) {
            }
            this.mc.release();
            this.ex.release();
        }
    }

    /** Creates the engine for an application context. */
    public Engine(Context context) {
        this.c = context.getApplicationContext();
        this.am = (AudioManager) this.c.getSystemService("audio");
        Dac.watch(this.c, this.am, this);   // 9.6: DAC connect / disconnect log and re-negotiation
        Drift.start();   // 10.9: clock-drift sampler and DSP guard event poller (static, survives theme changes)
    }

    /** 9.6: clears the bit-perfect mixer attributes Aura set for the DAC and re-opens the current stream. */
    public void releaseMixer() {
        try {
            AudioDeviceInfo u = usb();
            if (u != null) {
                this.am.clearPreferredMixerAttributes(this.aa, u);
            }
        } catch (Throwable t) {
        }
        if (cur() != null) {
            restart();
        }
    }

    /** Returns the connected USB audio output device, or null. */
    public AudioDeviceInfo usb() {
        AudioDeviceInfo[] devices = this.am.getDevices(2);
        int length = devices.length;
        for (int i = 0; i < length; i++) {
            AudioDeviceInfo audioDeviceInfo = devices[i];
            int type = audioDeviceInfo.getType();
            if (type == 11 || type == 22) {
                return audioDeviceInfo;
            }
        }
        return null;
    }

    /** Posts the onChange and service callbacks on the main thread. */
    void fire() {
        this.h.post(new java.lang.Runnable() { @Override public void run() {
            if (Engine.this.onChange != null) {
                Engine.this.onChange.run();
            }
            if (Engine.this.svc != null) {
                Engine.this.svc.run();
            } else {
                Engine.this.ensureService();
            }
        } });
    }

    long lastSvcStart;

    /** Starts the foreground media service if it is not running, so the notification / lock-screen player exists whenever a track is loaded. */
    void ensureService() {
        try {
            if (cur() == null || this.paused) {
                return;
            }
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - this.lastSvcStart < 3000) {
                return;
            }
            this.lastSvcStart = now;
            this.c.startForegroundService(new Intent(this.c, (Class<?>) PlayerService.class));
        } catch (Throwable th) {
        }
    }

    /** Stops playback: abandons audio focus and bumps the generation so the decode loop exits. */
    public void stop() {
        abandonFocus();
        this.gen++;
    }

    /** Toggles play/pause. */
    public void toggle() {
        setPaused(!this.paused);
    }

    /** 11.8: set when the USB DAC vanished: the old stream is dead, so the next resume opens a fresh one. */
    volatile boolean reopen;

    /** Pauses or resumes. */
    public void setPaused(boolean z) {
        if (!z && this.reopen) {
            this.reopen = false;
            if (!this.over) {
                restart();
                return;
            }
        }
        if (this.over && !z) {
            play(this.idx);
            return;
        }
        if (z) {
            this.paused = z;
            abandonFocus();
        } else if (focus()) {
            this.paused = false;
        } else {
            this.paused = true;
        }
        fire();
    }

    /** Requests audio focus. */
    boolean focus() {
        if (this.fr == null) {
            this.fr = new AudioFocusRequest.Builder(1).setAudioAttributes(this.aa).setOnAudioFocusChangeListener(new AudioManager.OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(int i) {
                    if (i == 1) {
                        if (Engine.this.lost) {
                            Engine.this.lost = false;
                            Engine.this.paused = false;
                            Engine.this.fire();
                            return;
                        }
                        return;
                    }
                    if (i == -3) {
                        return;   // 10.4: LOSS_TRANSIENT_CAN_DUCK - the system already lowers the volume; pausing here left the player stuck paused when the gain callback never came
                    }
                    if (i == -1) {
                        Engine.this.lost = false;
                        Engine.this.paused = true;
                        Engine.this.fire();
                    } else if (!Engine.this.paused) {
                        Engine.this.lost = true;
                        Engine.this.paused = true;
                        Engine.this.fire();
                    }
                }
            }).build();
        }
        return this.am.requestAudioFocus(this.fr) == 1;
    }

    /** Cache key for cover art. */
    String key(Uri uri, int i) {
        return uri + "#" + i;
    }

    /** Cover art from the in-memory cache only. */
    public Bitmap cached(Uri uri, int i) {
        return this.ac.get(key(uri, i));
    }

    /** Loads (and caches) cover art for a track. */
    /** Cached cover art only (never decodes); null when not cached. */
    public Bitmap cachedArt(Uri uri, int i) {
        return this.ac.get(key(uri, i));
    }

    public Bitmap art(Uri uri, int i) {
        String key = key(uri, i);
        Bitmap bitmap = this.ac.get(key);
        if (bitmap == null && !this.noArt.contains(key)) {
            try {
                MediaMetadataRetriever mediaMetadataRetriever = new MediaMetadataRetriever();
                mediaMetadataRetriever.setDataSource(this.c, uri);
                byte[] embeddedPicture = mediaMetadataRetriever.getEmbeddedPicture();
                mediaMetadataRetriever.release();
                if (embeddedPicture != null) {
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(embeddedPicture, 0, embeddedPicture.length, options);
                    options.inSampleSize = Math.max(1, Math.min(options.outWidth, options.outHeight) / i);
                    options.inJustDecodeBounds = false;
                    bitmap = BitmapFactory.decodeByteArray(embeddedPicture, 0, embeddedPicture.length, options);
                }
            } catch (Exception e) {
            }
            if (bitmap != null) {
                this.ac.put(key, bitmap);
            } else {
                this.noArt.add(key);
            }
        }
        return bitmap;
    }

    /** Copies the latest analysis ring buffer for the visualizer. */
    public boolean snap(float[] fArr) {
        Out out = this.liveOut;
        if (out == null || this.paused) {
            return false;
        }
        try {
            if (out.nativePeq && out.at instanceof Sink.Oboe) {
                // 9.0: the native engine taps the signal after EQ / limiter, exactly as sent to the device
                return ((Sink.Oboe) out.at).viz(fArr);
            }
            long min = Math.min(out.wr, out.at.head());
            int length = fArr.length;
            if (min < length) {
                return false;
            }
            for (int i = 0; i < length; i++) {
                fArr[i] = out.ring[(int) (((min - length) + i) & 65535)];
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Applies the 10-band graphic EQ in place. */
    void eqRun(Out out, float[] fArr, int i) {
        if (out.ver != this.eqVer) {
            out.ver = this.eqVer;
            float f = 0.0f;
            for (float f2 : this.eq) {
                f = Math.max(f, f2);
            }
            out.pre = (float) Math.pow(10.0d, (-f) / 20.0f);
            for (int i2 = 0; i2 < 10; i2++) {
                double pow = Math.pow(10.0d, this.eq[i2] / 40.0f);
                double d = (6.283185307179586d * EF[i2]) / out.rate;
                double sin = Math.sin(d) / 2.82d;
                double cos = Math.cos(d);
                double d2 = 1.0d + (sin / pow);
                out.co[i2 * 5] = (1.0d + (sin * pow)) / d2;
                out.co[(i2 * 5) + 1] = ((-2.0d) * cos) / d2;
                out.co[(i2 * 5) + 2] = (1.0d - (sin * pow)) / d2;
                out.co[(i2 * 5) + 3] = (cos * (-2.0d)) / d2;
                out.co[(i2 * 5) + 4] = (1.0d - (sin / pow)) / d2;
            }
        }
        for (int i3 = 0; i3 < fArr.length; i3++) {
            int i4 = i3 % i;
            double d3 = fArr[i3] * out.pre;
            for (int i5 = 0; i5 < 10; i5++) {
                if (EF[i5] * 2.2d <= out.rate) {
                    int i6 = ((i4 * 10) + i5) * 4;
                    int i7 = i5 * 5;
                    double d4 = ((((out.co[i7] * d3) + (out.co[i7 + 1] * out.z[i6])) + (out.co[i7 + 2] * out.z[i6 + 1])) - (out.co[i7 + 3] * out.z[i6 + 2])) - (out.co[i7 + 4] * out.z[i6 + 3]);
                    out.z[i6 + 1] = out.z[i6];
                    out.z[i6] = d3;
                    out.z[i6 + 3] = out.z[i6 + 2];
                    out.z[i6 + 2] = d4;
                    d3 = d4;
                }
            }
            fArr[i3] = (float) d3;
        }
    }

    /** Seeks to a position in ms. */
    public void seek(long j) {
        this.seekMs = j;
        // 9.7: tell the MediaSession the new position right away (the decode thread only applies the seek a moment later),
        // then once more after it has, so the lock-screen / notification slider jumps with the audio instead of keeping the old position
        Runnable r = this.svcPos;
        if (r != null) {
            this.h.post(r);
            this.h.postDelayed(r, 350L);
        }
    }

    /** 9.7: position to show to the user: a pending seek target if one has not been applied yet, otherwise the decoder position. */
    public long curPos() {
        long s = this.seekMs;
        return s >= 0 ? s : this.posMs;
    }

    /** Index of the next track honoring shuffle/repeat, or -1. */
    int nextIdx(int i) {
        int size = this.list.size();
        if (size == 0) {
            return -1;
        }
        if (this.repeat == 2) {
            return i;
        }
        if (!this.shuffle || size <= 1) {
            this.shuf.off();
            return i + 1 < size ? i + 1 : this.repeat == 1 ? 0 : -1;
        }
        return this.shuf.next(this.list, i, this.repeat == 1);   // og65: every song once per round, ends when repeat is off
    }

    /** og65 shuffle order and play history. */
    final Shuf<T> shuf = new Shuf<>();

    /** The current track. */
    public T cur() {
        int i = this.idx;
        if (i < 0 || i >= this.list.size()) {
            return null;
        }
        return this.list.get(i);
    }

    /** Current output sample rate. */
    public int rate() {
        Out out = this.liveOut;
        if (out == null) {
            return 44100;
        }
        return out.rate;
    }

    /** Output underrun count (AudioTrack underruns, or native queue underflows + stream xruns). */
    public int underruns() {
        Out out = this.liveOut;
        if (out == null) {
            return 0;
        }
        try {
            return out.at.underruns();
        } catch (Exception e) {
            return 0;
        }
    }

    /** Replaces the queue and starts at an index. */
    public void setQueue(List<T> list, int i) {
        this.list.clear();
        Iterator<T> it = list.iterator();
        while (it.hasNext()) {
            this.list.add(it.next().copy());
        }
        play(i);
    }

    /** Plays a track immediately. */
    public void playNow(T t) {
        T copy = t.copy();
        if (cur() == null) {
            this.list.add(copy);
            play(this.list.size() - 1);
        } else {
            this.list.add(this.idx + 1, copy);
            play(this.idx + 1);
        }
    }

    /** Inserts a track after the current one. */
    public void playNext(T t) {
        int i;
        T copy = t.copy();
        copy.pn = true;
        if (cur() == null) {
            this.list.add(copy);
            return;
        }
        int i2 = this.idx + 1;
        while (true) {
            i = i2;
            if (i >= this.list.size() || !this.list.get(i).pn) {
                break;
            } else {
                i2 = i + 1;
            }
        }
        this.list.add(i, copy);
    }

    /** Appends a track to the queue. */
    public void addQueue(T t) {
        this.list.add(t.copy());
    }

    /** Removes a queue entry. */
    public void removeAt(int i) {
        if (i >= 0 && i < this.list.size()) {
            if (i != this.idx) {
                this.list.remove(i);
                if (i < this.idx) {
                    this.idx--;
                    return;
                }
                return;
            }
            this.list.remove(i);
            if (i < this.list.size()) {
                play(i);
                return;
            }
            this.gen++;
            this.idx = -1;
            this.paused = true;
            this.over = true;
            fire();
        }
    }

    /** Moves a queue entry. */
    public void move(int i, int i2) {
        int size = this.list.size();
        if (i >= 0 && i2 >= 0 && i < size && i2 < size && i != i2) {
            this.list.add(i2, this.list.remove(i));
            if (this.idx == i) {
                this.idx = i2;
                return;
            }
            if (i < this.idx && i2 >= this.idx) {
                this.idx--;
            } else {
                if (i <= this.idx || i2 > this.idx) {
                    return;
                }
                this.idx++;
            }
        }
    }

    /** Clears tracks after the current one. */
    public void clearUpcoming() {
        while (this.list.size() > this.idx + 1 && this.idx >= 0) {
            this.list.remove(this.list.size() - 1);
        }
    }

    /** Shuffles tracks after the current one. */
    public void shuffleUpcoming() {
        if (this.idx < 0 || this.idx + 1 >= this.list.size()) {
            return;
        }
        ArrayList arrayList = new ArrayList(this.list.subList(this.idx + 1, this.list.size()));
        Collections.shuffle(arrayList, this.rnd);
        Iterator it = arrayList.iterator();
        while (it.hasNext()) {
            ((T) it.next()).pn = false;
        }
        while (this.list.size() > this.idx + 1) {
            this.list.remove(this.list.size() - 1);
        }
        this.list.addAll(arrayList);
    }

    /** Skips to the next track. */
    public void next() {
        int i = this.repeat;
        if (i == 2) {
            this.repeat = 1;
        }
        int nextIdx = nextIdx(this.idx);
        this.repeat = i;
        if (nextIdx >= 0) {
            play(nextIdx);
        }
    }

    /** Previous track / restart. */
    public void prev() {
        if (this.posMs > 3000) {
            seek(0L);
        } else if (this.shuffle) {
            // og65: with shuffle, Previous goes back to the song that was really played before, not to the one above it in the list
            T back = this.shuf.previous(cur());
            int bi = back == null ? -1 : this.list.indexOf(back);
            if (bi >= 0) {
                play(bi);
            } else {
                this.shuf.cancelBack();
                seek(0L);
            }
        } else {
            play(Math.max(0, this.idx - 1));
        }
    }

    /** Restarts the current track. */
    public void restart() {
        long j = this.posMs;
        play(this.idx);
        this.seekMs = j;
    }

    /** Sets software volume (ignored in bit-perfect mode). */
    public void setVol(float f) {
        this.vol = f;
        Sink audioTrack = this.live;
        if (audioTrack == null || this.bitPerfectActive) {
            return;
        }
        audioTrack.setVolume(f);
    }

    /** Starts playback at a queue index on a new decode thread. */
    public void play(final int i) {
        if (i >= 0 && i < this.list.size()) {
            if (focus()) {
                this.reopen = false;
                this.shuf.started(this.list.get(i));
                this.idx = i;
                this.paused = false;
                this.over = false;
                this.seekMs = -1L;
                final Out out = this.liveOut;
                final int i2 = this.gen + 1;
                this.gen = i2;
                this.durMs = this.list.get(i).dur;
                this.posMs = 0L;
                this.qual = Qual.EMPTY;
                fire();
                new Thread(new java.lang.Runnable() { @Override public void run() {
                    boolean z;
                    // 10.4: silence + flush the old stream HERE, not on the UI thread. The UI thread used to wait for the audio
                    // output (which can be busy closing or starting) and the whole app froze for seconds.
                    if (out != null) {
                        try {
                            out.at.pauseNow();
                            out.at.flush();
                    Amp360.reset();
                        } catch (Throwable e) {
                        }
                    }
                    // 12.0: let a burst of skips settle, so only the last track opens a decoder and an output
                    try {
                        Thread.sleep(120L);
                    } catch (InterruptedException ignored) {
                    }
                    // 12.1: the old decode thread can start one more blocking write AFTER the flush above. A paused output never
                    // drains, so that write held LOCK forever: silence until the next skip flushed again. Keep flushing
                    // whatever stream is live until this request owns LOCK.
                    final boolean[] entered = {false};
                    new Thread(new java.lang.Runnable() { @Override public void run() {
                        while (true) {
                            try {
                                Thread.sleep(60L);
                            } catch (InterruptedException ignored) {
                            }
                            synchronized (entered) {
                                if (entered[0] || i2 != Engine.this.gen) {
                                    return;
                                }
                                Out stuck = Engine.this.liveOut;
                                if (stuck != null) {
                                    try {
                                        stuck.at.pauseNow();
                                        stuck.at.flush();
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }
                        }
                    } }, "aura-unstick").start();
                    synchronized (Engine.LOCK) {
                        synchronized (entered) {
                            entered[0] = true;
                        }
                        if (i2 != Engine.this.gen) {
                            return;   // 10.4: a newer tap already replaced this request (fast skipping no longer queues stale starts)
                        }
                        z = false;
                        // 12.0: a decoder or output that is still being torn down can fail once; retry instead of going silent
                        int at = i;
                        for (int tries = 1; i2 == Engine.this.gen; tries++) {
                            try {
                                z = Engine.this.decode(at, i2);
                                break;
                            } catch (Throwable th) {
                                Engine.this.path = "Playback error: " + th;
                                if (tries >= 3 || i2 != Engine.this.gen) {
                                    if (i2 == Engine.this.gen) {
                                        Engine.this.paused = true;   // show Play, not a silent "playing"
                                        Engine.this.reopen = true;
                                    }
                                    break;
                                }
                                at = Engine.this.idx;
                                if (Engine.this.posMs > 0) {
                                    Engine.this.seekMs = Engine.this.posMs;
                                }
                                try {
                                    Thread.sleep(300L * tries);
                                } catch (InterruptedException ignored) {
                                }
                            }
                        }
                    }
                    Engine.this.fire();
                    if (!z || i2 != Engine.this.gen) {
                        return;
                    }
                    Engine.this.over = true;
                    Engine.this.paused = true;
                    Engine.this.fire();
                } }).start();
                return;
            }
            this.paused = true;
            fire();
        }
    }

    /** Applies the DSP chain (bass/treble/stereo/etc.) in place. */
    void dspRun(Out out, float[] fArr, int i) {
        float f;
        float f2;
        int i2 = 0;
        if (this.inv) {
            for (int i3 = 0; i3 < fArr.length; i3++) {
                fArr[i3] = -fArr[i3];
            }
        }
        float pow = (float) Math.pow(10.0d, this.pre / 20.0f);
        if (i < 2) {
            if (this.pre != 0.0f) {
                while (i2 < fArr.length) {
                    fArr[i2] = fArr[i2] * pow;
                    i2++;
                }
                return;
            }
            return;
        }
        if (this.pre != 0.0f || this.bal != 0.0f || this.width != 1.0f || this.mono || this.swap || this.xfeed) {
            float f3 = this.bal > 0.0f ? 1.0f - this.bal : 1.0f;
            float f4 = this.bal < 0.0f ? this.bal + 1.0f : 1.0f;
            while (i2 + 1 < fArr.length) {
                float f5 = fArr[i2];
                float f6 = fArr[i2 + 1];
                if (this.swap) {
                    f = f5;
                    f2 = f6;
                } else {
                    f = f6;
                    f2 = f5;
                }
                if (this.mono) {
                    float f7 = (f + f2) * 0.5f;
                    f = f7;
                    f2 = f7;
                } else if (this.width != 1.0f) {
                    float f8 = (f2 + f) * 0.5f;
                    float f9 = (f2 - f) * 0.5f * this.width;
                    float f10 = f8 + f9;
                    f = f8 - f9;
                    f2 = f10;
                }
                if (this.xfeed) {
                    out.xl += out.xa * (f - out.xl);
                    out.xr += out.xa * (f2 - out.xr);
                    f2 = (0.75f * f2) + (out.xl * 0.35f);
                    f = (f * 0.75f) + (out.xr * 0.35f);
                }
                fArr[i2] = f2 * pow * f3;
                fArr[i2 + 1] = f * pow * f4;
                i2 += 2;
            }
        }
    }

    /** Describes the active processing chain as text. */
    public String proc() {
        Out out = this.liveOut;
        if (out == null) {
            return "idle";
        }
        if (out.mix) {
            return "none (bit-perfect path)";
        }
        StringBuilder sb = new StringBuilder();
        if (this.eqOn) {
            sb.append("EQ, ");
        }
        if (this.pre != 0.0f) {
            sb.append("preamp " + ((int) this.pre) + " dB, ");
        }
        if (this.bal != 0.0f) {
            sb.append("balance, ");
        }
        if (this.width != 1.0f) {
            sb.append("width, ");
        }
        if (this.mono) {
            sb.append("mono, ");
        }
        if (this.swap) {
            sb.append("swap, ");
        }
        if (this.xfeed) {
            sb.append("crossfeed, ");
        }
        if (this.inv) {
            sb.append("polarity inverted, ");
        }
        if (this.vol != 1.0f) {
            sb.append("volume " + ((int) (this.vol * 100.0f)) + "%, ");
        }
        String sb2 = sb.toString();
        return sb2.length() == 0 ? "none" : sb2.substring(0, sb2.length() - 2);
    }

    /** Arms the sleep timer. */
    public void sleepIn(int i) {
        this.h.removeCallbacks(this.slp);
        this.sleepAt = i > 0 ? System.currentTimeMillis() + (i * 60000) : 0L;
        if (i > 0) {
            this.h.postDelayed(this.slp, i * 60000);
        }
    }

    /** Reads one PCM sample as float. */
    static float sample(ByteBuffer byteBuffer, int i, int i2) {
        return i2 == 4 ? byteBuffer.getFloat(i) : i2 == 22 ? byteBuffer.getInt(i) / 2.1474836E9f : i2 == 21 ? (((byteBuffer.get(i + 2) << 16) | ((byteBuffer.get(i + 1) & 255) << 8)) | (byteBuffer.get(i) & 255)) / 8388608.0f : i2 == 3 ? ((byteBuffer.get(i) & 255) - 128) / 128.0f : byteBuffer.getShort(i) / 32768.0f;
    }

    /** Bytes per sample for an encoding. */
    static int bytes(int i) {
        if (i == 4 || i == 22) {
            return 4;
        }
        if (i != 21) {
            return i == 3 ? 1 : 2;
        }
        return 3;
    }

    /** Bit-depth label for an encoding. */
    static String bits(int i) {
        return i == 22 ? "32-bit" : i == 21 ? "24-bit" : i == 2 ? "16-bit" : "float32";
    }

    /** og63: "44.1 kHz" style text. */
    static String khzTxt(int hz) {
        return hz % 1000 == 0 ? (hz / 1000) + " kHz" : String.format(java.util.Locale.US, "%.1f kHz", hz / 1000.0);
    }

    /** og63: the sample rates (kHz) at which this DAC offers Android's bit-perfect mixer, e.g. "44.1 / 48 / 96 kHz". */
    String bpOffered(AudioDeviceInfo usb) {
        try {
            java.util.TreeSet<Integer> rates = new java.util.TreeSet<>();
            for (AudioMixerAttributes a : this.am.getSupportedMixerAttributes(usb)) {
                if (a.getMixerBehavior() == 1 && a.getFormat().getSampleRate() > 0) {
                    rates.add(a.getFormat().getSampleRate());
                }
            }
            StringBuilder sb = new StringBuilder();
            for (int r : rates) {
                if (sb.length() > 0) {
                    sb.append(" / ");
                }
                sb.append(r % 1000 == 0 ? String.valueOf(r / 1000) : String.format(java.util.Locale.US, "%.1f", r / 1000.0));
            }
            return sb.length() == 0 ? "" : sb + " kHz";
        } catch (Throwable t) {
            return "";
        }
    }

    private String lastBpFlash = "";

    /** og63: shows the bit-perfect result on screen when it changes (requested but not possible, or active). */
    void bpAnnounce(boolean requested, boolean active, String note, int rate, int enc) {
        final String msg;
        if (active) {
            msg = "BIT-PERFECT ON · " + bits(enc) + " · " + khzTxt(rate);
        } else if (requested) {
            msg = note;
        } else {
            lastBpFlash = "";
            return;
        }
        if (msg == null || msg.equals(lastBpFlash)) {
            return;
        }
        lastBpFlash = msg;
        final String shown = msg.length() > 170 ? msg.substring(0, 167) + "..." : msg;
        this.h.post(new java.lang.Runnable() { @Override public void run() {
            try {
                if (Main.I != null) {
                    Main.I.flash(shown);
                }
            } catch (Throwable ignored) {
            }
        } });
    }

    /** Creates the AudioTrack for a rate/channel layout. */
    /** 8.0: set while a DoP stream is opened; asks for the bit-perfect mixer even when the user switch is off. */
    volatile boolean forceBp = false;

    Out open(int i, int i2, String str) {
        String str2;
        boolean bpOn = this.bp || this.forceBp;
        Out out = new Out();
        out.rate = i;
        out.oc = i2;
        out.xa = (float) (1.0d - Math.exp((-4398.22971502571d) / i));
        this.bpNote = bpOn ? "" : "Not requested.";
        // OG69: Direct USB Exclusive. On any failure the reason is kept and the Android path below is used, labelled as such.
        if (UsbOut.enabled()) {
            try {
                UsbOut.Stream s = UsbOut.open(this.c, i, i2, bpOn);
                out.at = s;
                out.mix = bpOn;
                out.enc = s.encoding();
                out.engine = "AMP.C USB engine";
                this.bpNote = bpOn ? "Direct USB Exclusive, DSP bypassed. Checked in software up to the USB packets; the DAC's analog output is not verified."
                        : "Direct USB Exclusive with DSP allowed. Turn on bit-perfect for an untouched path.";
                this.bitPerfectActive = out.mix;
                s.setVolume(this.vol);
                this.live = s;
                this.liveOut = out;
                s.play();
                this.path = str + " · " + i + " Hz\n→ " + (bpOn ? "no processing" : "DSP") + "\n→ Direct USB Exclusive (Android mixer bypassed)";
                return out;
            } catch (Throwable t) {
                UsbOut.reason = t.getMessage() == null ? t.toString() : t.getMessage();
                UsbOut.releaseNow();
                this.path = "";
                final String why = UsbOut.reason;
                this.h.post(() -> {
                    if (Main.I != null) {
                        Main.I.flash("USB EXCLUSIVE OFF: " + why);
                    }
                });
            }
        } else {
            UsbOut.releaseNow();
        }
        int i3 = i2 > 1 ? 12 : 4;
        AudioDeviceInfo usb = usb();
        out.usb = usb;
        String str3 = usb != null ? "USB DAC (" + ((Object) usb.getProductName()) + ")" : "Android default output";
        if (!bpOn) {
            str2 = "float32 → Android mixer";
        } else if (usb == null) {
            str2 = "float32 → Android mixer (bit-perfect needs a USB DAC)";
            this.bpNote = "Bit-perfect is not possible: no USB DAC is connected (the phone speaker and Bluetooth cannot be bit-perfect). Playing through Android's mixer.";
        } else {
            AudioMixerAttributes audioMixerAttributes = null;
            int i4 = -1;
            int[] iArr = {22, 4, 21, 2};
            for (AudioMixerAttributes audioMixerAttributes2 : this.am.getSupportedMixerAttributes(usb)) {
                if (audioMixerAttributes2.getMixerBehavior() == 1) {
                    AudioFormat format = audioMixerAttributes2.getFormat();
                    if (format.getSampleRate() == i && format.getChannelMask() != 0 && Integer.bitCount(format.getChannelMask()) == i2) {
                        for (int i5 = 0; i5 < 4; i5++) {
                            if (iArr[i5] == format.getEncoding() && 4 - i5 > i4) {
                                i4 = 4 - i5;
                                audioMixerAttributes = audioMixerAttributes2;
                            }
                        }
                    }
                }
            }
            boolean granted = false;
            if (audioMixerAttributes != null) {
                // og63: Android refuses the request while an older stream is still being torn down (gapless / track change) and applies an
                // accepted request asynchronously. Retry a few times and wait until Android reports the new mixer before opening the stream.
                final boolean bg = android.os.Looper.myLooper() != android.os.Looper.getMainLooper();
                for (int attempt = 0; attempt < (bg ? 4 : 1) && !granted; attempt++) {
                    if (attempt > 0) {
                        try { Thread.sleep(90L); } catch (InterruptedException ie) { break; }
                    }
                    granted = this.am.setPreferredMixerAttributes(this.aa, usb, audioMixerAttributes);
                }
                if (granted && bg) {
                    for (int w = 0; w < 20; w++) {
                        AudioMixerAttributes now = null;
                        try { now = this.am.getPreferredMixerAttributes(this.aa, usb); } catch (Throwable ignored) { }
                        if (now != null && now.getFormat().getSampleRate() == i) {
                            break;
                        }
                        try { Thread.sleep(20L); } catch (InterruptedException ie) { break; }
                    }
                }
            }
            if (audioMixerAttributes == null || !granted) {
                String offered = bpOffered(usb);
                if (audioMixerAttributes == null) {
                    str2 = "float32 → Android mixer (DAC has no bit-perfect mode at " + i + " Hz)";
                    this.bpNote = "Bit-perfect is not possible here: this DAC has no bit-perfect mode at " + khzTxt(i) + (i2 == 2 ? "" : " / " + i2 + " channel")
                        + ". " + (offered.length() > 0 ? "It offers bit-perfect at: " + offered + ". " : "It offers no bit-perfect mode at all (Android or the DAC does not support it). ")
                        + "Playing through Android's mixer instead.";
                } else {
                    str2 = "float32 → Android mixer (Android refused the bit-perfect request)";
                    this.bpNote = "Bit-perfect was refused by Android for this stream (another app may be using the DAC). Playing through Android's mixer instead.";
                }
            } else {
                out.mix = true;
                out.enc = audioMixerAttributes.getFormat().getEncoding();
                i3 = audioMixerAttributes.getFormat().getChannelMask();
                str2 = "bit-perfect " + bits(out.enc) + ", mixer bypassed";
                this.bpNote = "Active: Android granted the bit-perfect mixer for this stream (" + bits(out.enc) + ", " + i + " Hz). Aura applies no processing.";
            }
        }
        try {
            out.at = build(i, i3, out, usb);
            if (out.at.isNative()) {
                out.nativePeq = ((Sink.Oboe) out.at).isFloat && !out.mix;
            }
        } catch (Exception e) {
            if (out.mix) {
                this.am.clearPreferredMixerAttributes(this.aa, usb);
            }
            out.mix = false;
            out.enc = 4;
            int i6 = i2 > 1 ? 12 : 4;
            this.bpNote = "Bit-perfect failed: the DAC rejected the stream format. Playing through Android's mixer instead.";
            out.at = build(i, i6, out, usb);
            out.nativePeq = out.at.isNative() && ((Sink.Oboe) out.at).isFloat;
            str2 = "float32 → Android mixer (bit-perfect unavailable)";
        }
        if (out.at.isNative()) {
            String oi = ((Sink.Oboe) out.at).info();
            int hw = Nat.intField(oi, "hw", 0);
            if (hw > 0 && hw != i) {
                // the hardware runs at another rate than the stream: Android resamples in its mixer
                this.bpNote = (this.bpNote.length() > 0 ? this.bpNote + " " : "") + "Android reports a hardware rate of " + hw + " Hz for this " + i + " Hz stream, so its mixer resamples (not bit-exact).";
                out.engine = out.engine + " · hardware " + hw + " Hz (resampled by Android)";
            }
        }
        this.bitPerfectActive = out.mix;
        bpAnnounce(this.bp, out.mix, this.bpNote, i, out.enc);
        out.at.setVolume(out.mix ? 1.0f : this.vol);
        this.live = out.at;
        this.liveOut = out;
        out.at.play();
        this.path = str + " · " + i + " Hz\n→ " + str2 + "\n→ " + out.engine + "\n→ " + str3;
        return out;
    }

    /** 9.0: native output settings (Settings -> Output): 0 = Auto (Oboe, falls back to AudioTrack), 1 = AudioTrack only. */
    int nativeMode() {
        try {
            return Dxd.sp().getInt("native_engine", 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Latency preference: 0 low latency, 1 standard, 2 power saving. */
    int nativePerf() {
        try {
            return Dxd.sp().getInt("native_perf", 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    boolean nativeExclusive() {
        try {
            return Dxd.sp().getBoolean("native_excl", false);
        } catch (Throwable t) {
            return false;
        }
    }

    /** One-line state of the native engine for Settings / Diagnostics. */
    public String nativeStatus() {
        if (!Nat.ok) {
            return "Native engine not available in this build (" + Nat.loadError + "). Using AudioTrack.";
        }
        Out out = this.liveOut;
        if (out != null && out.at instanceof Sink.Oboe) {
            return "Oboe " + Nat.nVersion() + " active";
        }
        return "Oboe " + Nat.nVersion() + " ready" + (out != null ? " (this stream uses AudioTrack: " + out.engine + ")" : "");
    }

    /** Multi-line live details of the native stream, or an explanation if it is not in use. */
    public String nativeDetails() {
        Out out = this.liveOut;
        if (!Nat.ok) {
            return nativeStatus();
        }
        if (out == null || !(out.at instanceof Sink.Oboe)) {
            return nativeStatus();
        }
        Sink.Oboe o = (Sink.Oboe) out.at;
        String in = o.info();
        StringBuilder sb = new StringBuilder();
        sb.append("API           ").append(Nat.field(in, "api")).append(" (Oboe ").append(Nat.field(in, "version")).append(")\n");
        sb.append("STREAM        ").append(Nat.field(in, "rate")).append(" Hz · ").append(Nat.field(in, "ch")).append(" ch · ").append(Nat.field(in, "fmt")).append("\n");
        String hw = Nat.field(in, "hw");
        sb.append("HARDWARE RATE ").append(hw.length() == 0 || hw.equals("-1") || hw.equals("0") ? "not reported by Android" : hw + " Hz").append("\n");
        sb.append("MODE          ").append(Nat.field(in, "perf")).append(" · ").append(Nat.field(in, "share"));
        if (!Nat.field(in, "share").equals(Nat.field(in, "reqshare"))) {
            sb.append(" (").append(Nat.field(in, "reqshare")).append(" was requested, not granted)");
        }
        sb.append(Nat.field(in, "mmap").equals("1") ? " · MMAP" : " · no MMAP").append("\n");
        int rate = Math.max(1, Nat.intField(in, "rate", 44100));
        int buf = Nat.intField(in, "buf", 0);
        sb.append("DEVICE BUFFER ").append(buf).append(" frames (").append(String.format(java.util.Locale.US, "%.1f", buf * 1000.0 / rate)).append(" ms), burst ").append(Nat.field(in, "burst")).append("\n");
        String lat = Nat.field(in, "lat");
        if (lat.length() > 0) {
            try {
                sb.append("LATENCY       ").append(String.format(java.util.Locale.US, "%.1f", Double.parseDouble(lat))).append(" ms (device, measured by Android)\n");
            } catch (Exception e) {
            }
        }
        sb.append("QUEUE         ").append(Nat.field(in, "ring")).append(" frames, underflows ").append(Nat.field(in, "uf")).append(", xruns ").append(Nat.field(in, "xr")).append("\n");
        sb.append("CALLBACK LOAD ").append(Nat.field(in, "load")).append(" %\n");
        sb.append("CALLBACK TIME avg ").append(Nat.field(in, "cbavg")).append(" µs · worst ").append(Nat.field(in, "cbmax")).append(" µs · late ").append(Nat.field(in, "late")).append(" of ").append(Nat.field(in, "cbs")).append(" callbacks\n");
        sb.append("QUEUE FILL    lowest ").append(Nat.field(in, "rmin")).append(" · highest ").append(Nat.field(in, "rmax")).append(" frames\n");
        int totBlocks = Nat.intField(in, "tot", 0);
        int altBlocks = Nat.intField(in, "alt", 0);
        sb.append("CORE SAMPLES  ").append(totBlocks == 0 ? "no audio yet" : altBlocks + " of " + totBlocks + " blocks modified by the native core" + (altBlocks == 0 ? " (stream passed through unchanged; Android's own mixer is not covered by this count)" : "")).append("\n");
        sb.append("NATIVE EQ     ").append(out.nativePeq ? (Px.on ? "Parametric EQ " + Px.n + " filters" : "Parametric EQ off") + (Px.lim ? " + soft limiter" : "") : "not in this path");
        if (o.routeNote.length() > 0) {
            sb.append("\nROUTE         ").append(o.routeNote);
        }
        return sb.toString();
    }

    /**
     * Builds the output (bit-perfect mixer attributes when enabled). 9.0: tries the Oboe native engine first (unless disabled in
     * Settings) and falls back to AudioTrack if it is missing or cannot open the stream exactly as requested.
     */
    Sink build(int i, int i2, Out out, AudioDeviceInfo audioDeviceInfo) {
        if (nativeMode() == 0 && Nat.ok) {
            try {
                int ch = Integer.bitCount(i2);
                int fmt = out.enc == 22 ? Nat.I32 : out.enc == 21 ? Nat.I24 : out.enc == 2 ? Nat.I16 : Nat.F32;
                int dev = audioDeviceInfo != null ? audioDeviceInfo.getId() : 0;
                // bit-perfect streams must stay on the standard path with no fallbacks; Android's bit-perfect mixer does not apply to MMAP streams
                boolean strict = out.mix;
                int perf = strict ? 1 : nativePerf();
                boolean excl = !strict && nativeExclusive();
                Sink.Oboe o = Sink.Oboe.open(out.rate, ch, fmt, dev, perf, excl, strict, !out.mix);
                out.engine = "Oboe " + Nat.field(o.info(), "api") + " · " + Nat.field(o.info(), "perf") + " · " + Nat.field(o.info(), "share")
                    + " · buffer " + Nat.field(o.info(), "buf") + " frames" + (out.mix ? " · raw " + bits(out.enc) + " words, no processing" : " · native EQ");
                return o;
            } catch (Throwable t) {
                out.engine = "AudioTrack (Oboe not used: " + t.getMessage() + ")";
            }
        } else if (nativeMode() != 0) {
            out.engine = "AudioTrack (selected in Settings)";
        } else {
            out.engine = "AudioTrack (native library not loaded)";
        }
        return new Sink.Track(buildTrack(i, i2, out, audioDeviceInfo));
    }

    /** Builds an AudioTrack (the pre-9.0 output). */
    AudioTrack buildTrack(int i, int i2, Out out, AudioDeviceInfo audioDeviceInfo) {
        AudioTrack build = new AudioTrack.Builder().setAudioAttributes(this.aa).setAudioFormat(new AudioFormat.Builder().setEncoding(out.enc).setSampleRate(i).setChannelMask(i2).build()).setBufferSizeInBytes(Math.max(AudioTrack.getMinBufferSize(i, i2, out.enc) * 4, RING)).setTransferMode(1).build();
        if (audioDeviceInfo != null) {
            build.setPreferredDevice(audioDeviceInfo);
        }
        return build;
    }

    /** Releases an Out and its AudioTrack. */
    void close(Out out) {
        if (out != null) {
            if (out.at != null) {
                if (this.live == out.at) {
                    this.live = null;
                    this.liveOut = null;
                    this.bitPerfectActive = false;
                }
                try {
                    out.at.release();
                } catch (Exception e) {
                }
            }
            if (!out.mix || out.usb == null) {
                return;
            }
            try {
                this.am.clearPreferredMixerAttributes(this.aa, out.usb);
            } catch (Exception e2) {
            }
        }
    }

    /** Converts decoded PCM to float, runs EQ/DSP/Parametric EQ when not bit-perfect, feeds the analysis ring buffer and writes to the AudioTrack. */
    void write(Out out, ByteBuffer byteBuffer, MediaCodec.BufferInfo bufferInfo, int i, int i2, int i3) {
        int bytes = bytes(i);
        byteBuffer.order(ByteOrder.LITTLE_ENDIAN);
        int i4 = bufferInfo.size / (bytes * i2);
        long nanoTime = System.nanoTime();
        if (i2 > 2 && i3 == 2) {   // 18.6: every channel is used (before, only the first two were)
            float[] all = new float[i4 * i2];
            for (int k = 0; k < all.length; k++) {
                all[k] = sample(byteBuffer, bufferInfo.offset + k * bytes, i);
            }
            writeRendered(out, Amp360.render(all, i2, this.srcMask, out.rate, null, 0), nanoTime);
            return;
        }
        float[] fArr = new float[i4 * i3];
        for (int i5 = 0; i5 < i4; i5++) {
            for (int i6 = 0; i6 < i3; i6++) {
                fArr[(i5 * i3) + i6] = sample(byteBuffer, bufferInfo.offset + (((i5 * i2) + i6) * bytes), i);
            }
        }
        writeF(out, fArr, i3, nanoTime);
    }

    /** DSP chain + output for interleaved float frames (shared by the MediaCodec and native-WAV paths). */
    void writeF(Out out, float[] fArr, int i3, long nanoTime) {
        if (i3 == 2 && !out.mix) {
            fArr = Amp360.stereo(fArr, out.rate);
        }
        writeOut(out, fArr, i3, nanoTime);
    }

    /** Stereo that AMP360 / the fold-down has already produced from a multichannel source. */
    void writeRendered(Out out, float[] fArr, long nanoTime) {
        writeOut(out, fArr, 2, nanoTime);
    }

    /** WAVE channel mask of the file being decoded, 0 = default for its channel count. */
    volatile int srcMask;

    private void writeOut(Out out, float[] fArr, int i3, long nanoTime) {
        if (this.eqOn && !out.mix) {   // 10.2: the home-screen (classic) Equalizer is independent of the DSP Studio Graphic EQ; each has its own switch
            eqRun(out, fArr, i3);
        }
        if (!out.mix) {
            dspRun(out, fArr, i3);
        }
        if (!out.mix && !out.nativePeq) {
            Px.run(fArr, i3, out.rate);
        }
        if (!out.mix) {
            Rec.javaGuard(out, fArr);   // 10.9: catches NaN / runaway values from the Java-side filters and recovers
        }
        int length = fArr.length / i3;
        for (int i7 = 0; i7 < length; i7++) {
            float f = 0.0f;
            for (int i8 = 0; i8 < i3; i8++) {
                f += fArr[(i7 * i3) + i8];
            }
            out.ring[(int) ((out.wr + i7) & 65535)] = f / i3;
        }
        out.wr += length;
        this.dspMs = (this.dspMs * 0.9f) + (((System.nanoTime() - nanoTime) / 1000000.0f) * 0.1f);
        if (out.enc != 4) {
            int bytes2 = bytes(out.enc);
            if (out.mix) {
                Bpv.scan(out, fArr, bytes2);   // 10.9: bit-perfect verification, checks the float to integer step
            }
            ByteBuffer order = ByteBuffer.allocate(fArr.length * bytes2).order(ByteOrder.LITTLE_ENDIAN);
            for (float f2 : fArr) {
                if (bytes2 == 2) {
                    order.putShort((short) Math.max(-32768, Math.min(32767, Math.round(f2 * 32768.0f))));
                } else if (bytes2 == 4) {
                    long round = Math.round(f2 * 2.147483648E9d);
                    if (round > 2147483647L) {
                        round = 2147483647L;
                    }
                    if (round < -2147483648L) {
                        round = -2147483648L;
                    }
                    order.putInt((int) round);
                } else {
                    int max = (int) Math.max(-8388608L, Math.min(8388607L, Math.round(f2 * 8388608.0d)));
                    order.put((byte) max);
                    order.put((byte) (max >> 8));
                    order.put((byte) (max >> 16));
                }
            }
            order.position(0);
            out.at.writeBytes(order.array(), 0, order.capacity());
            return;
        }
        out.at.write(fArr, 0, fArr.length);
    }

    /** Waits for the AudioTrack buffer to play out. */
    void drain(Out out, int i) throws InterruptedException {
        out.at.stop();
        long budget = out.at.drainBudgetMs();
        for (long j = 0; j < budget && i == this.gen; j += 20) {
            if (out.at.drained()) {
                break;
            }
            Thread.sleep(20L);
        }
    }

    /**
     * Decode loop for one track (and, gaplessly, the tracks that follow it). Pulls compressed data from the
     * MediaExtractor into the MediaCodec, hands decoded PCM to {@link #write}, handles pause / seek and
     * opens a new AudioTrack only when the sample rate or channel layout changes.
     *
     * @param i   index in {@link #list} to start with
     * @param gen generation token; the loop stops as soon as {@link #gen} no longer equals it
     * @return true if the end of the playlist was reached normally, false if the generation changed
     */
    volatile int chainTo = -1;

    /** Plays the track at index i and, when the next track needs a different decoder, chains into it. */
    boolean decode(int i, int gen) throws Exception {
        Amp360.reset();
        while (true) {
            this.chainTo = -1;
            T cur = this.list.get(i);
            Wav w = Dxd.probe(this.c, cur);
            Dsd ds = Dxd.probeDsd(this.c, cur);
            boolean z;
            if (ds != null) {
                if (!ds.supported()) {
                    throw new Exception(ds.dst ? "DST-compressed DSDIFF is not supported (only uncompressed DSD)" : "This DSD file has no readable audio data");
                }
                z = decodeDsd(i, gen, ds);
            } else if (Dxd.wantsNative(w)) {
                z = decodeNative(i, gen, w);
            } else {
                z = FfDec.wants(this.c, cur) ? decodeFf(i, gen) : decodeCodec(i, gen);
            }
            int nx = this.chainTo;
            if (nx < 0 || gen != this.gen || nx >= this.list.size()) {
                return z;
            }
            i = nx;
            T nt = this.list.get(i);
            nt.pn = false;
            this.idx = i;
            this.durMs = nt.dur;
            this.posMs = 0L;
            fire();
        }
    }

    /** 7.7: plays a RIFF/RF64/BW64/Wave64 master with the built-in reader (no MediaCodec), down-sampling only if the output cannot take the rate. */
    boolean decodeNative(int i, int gen, Wav w) throws Exception {
        return decodeNative(i, gen, w, null);
    }

    /** src, when given, is read instead of the track's own file (AMP360 full-object ADM). */
    boolean decodeNative(int i, int gen, Wav w, android.net.Uri src) throws Exception {
        boolean z = false;
        T cur = this.list.get(i);
        cur.pn = false;
        ParcelFileDescriptor pfd = this.c.getContentResolver().openFileDescriptor(src != null ? src : cur.u, "r");
        Out out = null;
        try {
            FileChannel fc = new FileInputStream(pfd.getFileDescriptor()).getChannel();
            Wav.Reader rd = new Wav.Reader(fc, w);
            int oc = w.ch > 1 ? 2 : 1;
            int k = Dxd.factor(w.rate, Dxd.cap());
            while (true) {
                try {
                    out = open(w.rate >> k, oc, "WAV");
                    break;
                } catch (Throwable th) {
                    if ((w.rate >> (k + 1)) < 44100) {
                        throw new Exception("The audio output rejected " + Dxd.khz(w.rate >> k) + ": " + th);
                    }
                    k++;
                }
            }
            int outRate = w.rate >> k;
            Dxd.Chain chain = k > 0 ? new Dxd.Chain(w.rate, oc, k) : null;
            this.durMs = w.durationMs();
            if (cur.dur <= 0) {
                cur.dur = this.durMs;
            }
            this.qual = Qual.of("WAV", w.rate, w.tag == 3 ? Math.min(w.bits, 32) : (w.validBits > 0 && w.validBits < w.bits ? w.validBits : w.bits));
            String path0 = this.path;
            int nl = path0.indexOf('\n');
            String rest = nl >= 0 ? path0.substring(nl) : "";
            StringBuilder sb = new StringBuilder();
            if (Dxd.isDxd(w.rate) && Dxd.badgeOn()) {
                sb.append('[').append(Dxd.badgeText(w.rate)).append("] ");
            }
            sb.append(Dxd.describe(w)).append("\n→ Native reader (").append(w.containerName()).append(", no MediaCodec)");
            if (k > 0) {
                sb.append("\n→ SRC ").append(Dxd.khz(w.rate)).append(" → ").append(Dxd.khz(outRate)).append(" (").append(1 << k).append(":1 linear-phase FIR, ~100 dB stop-band)");
                this.bpNote = "Not bit-perfect: the file is " + Dxd.khz(w.rate) + " but the output is limited to " + Dxd.khz(outRate) + ", so Aura down-samples it (Settings → DXD & large WAV).";
            } else {
                sb.append("\n→ Direct at ").append(Dxd.khz(w.rate));
            }
            this.path = sb.append(rest).toString();
            fire();
            int fr = Math.max(4096, w.rate / 25);
            fr -= fr % (1 << k);
            float[] buf = new float[fr * oc];
            final boolean multi = w.ch > 2;
            final Adm adm = multi ? Adm.load(fc, w) : null;
            float[] all = multi ? new float[fr * w.ch] : null;
            if (multi) {
                this.path = this.path + "\n→ " + w.ch + " channels" + (adm != null ? ", ADM metadata: " + adm.beds + " bed + " + adm.objects + " objects" : "") + " → stereo / AMP360";
                fire();
            }
            while (true) {
                if (gen != this.gen) {
                    z = false;
                    break;
                }
                if (this.paused) {
                    out.at.pause();
                    while (this.paused && gen == this.gen) {
                        Thread.sleep(40L);
                    }
                    if (gen != this.gen) {
                        z = false;
                        break;
                    }
                    out.at.play();
                }
                if (this.seekMs >= 0) {
                    long j = this.seekMs;
                    this.seekMs = -1L;
                    rd.seek((j * w.rate) / 1000);
                    if (chain != null) {
                        chain.reset();
                    }
                    out.at.pauseNow();
                    out.at.flush();
                    Amp360.reset();
                    out.at.play();
                    this.posMs = j;
                }
                double atSec = (double) rd.position() / w.rate;
                int n = multi ? rd.read(all, fr, w.ch) : rd.read(buf, fr, oc);
                if (n <= 0) {
                    int indexOf = this.list.indexOf(cur);
                    int ni = nextIdx(indexOf >= 0 ? indexOf : i);
                    if (ni >= 0 && ni < this.list.size()) {
                        this.chainTo = ni;
                    }
                    z = true;
                    break;
                }
                if (multi) {
                    buf = Amp360.render(Arrays.copyOf(all, n * w.ch), w.ch, w.chMask, w.rate, adm, atSec);
                }
                float[] data = buf;
                int dn = n;
                if (chain != null) {
                    dn = chain.process(buf, n);
                    data = chain.result();
                }
                if (dn > 0) {
                    if (multi) {
                        writeRendered(out, Arrays.copyOf(data, dn * oc), System.nanoTime());
                    } else {
                        writeF(out, Arrays.copyOf(data, dn * oc), oc, System.nanoTime());
                    }
                }
                this.posMs = (rd.position() * 1000L) / w.rate;
            }
            if (z && out != null && gen == this.gen) {
                drain(out, gen);
            }
        } finally {
            close(out);
            try {
                pfd.close();
            } catch (Throwable th2) {
            }
        }
        return z;
    }

    /** 8.0: writes DoP words (24-bit values) to a 32-bit or 24-bit packed bit-perfect stream, untouched. count = number of ints (frames * 2). */
    void writeDop(Out out, int[] w, int count) {
        boolean wide = out.enc == 22;
        ByteBuffer bb = ByteBuffer.allocate(count * (wide ? 4 : 3)).order(ByteOrder.LITTLE_ENDIAN);
        for (int j = 0; j < count; j++) {
            int v = w[j];
            if (wide) {
                bb.putInt(v << 8);
            } else {
                bb.put((byte) v);
                bb.put((byte) (v >> 8));
                bb.put((byte) (v >> 16));
            }
        }
        bb.position(0);
        out.at.writeBytes(bb.array(), 0, bb.capacity());
        int frames = count / 2;
        for (int j = 0; j < frames; j++) {
            out.ring[(int) ((out.wr + j) & 65535)] = 0.0f;
        }
        out.wr += frames;
    }

    /**
     * 8.0: plays a DSF / DSDIFF file with the built-in reader. Auto sends DoP (DSD over PCM) when Android grants the bit-perfect mixer with a
     * 32-bit or 24-bit format at rate/16 (DSD64 = 176.4 kHz); otherwise the DSD is converted to PCM (16:1 Kaiser FIR, then 2:1 stages if the output rate is capped).
     */
    boolean decodeDsd(int i, int gen, Dsd d) throws Exception {
        boolean z = false;
        T cur = this.list.get(i);
        cur.pn = false;
        ParcelFileDescriptor pfd = this.c.getContentResolver().openFileDescriptor(cur.u, "r");
        Out out = null;
        try {
            FileChannel fc = new FileInputStream(pfd.getFileDescriptor()).getChannel();
            Dsd.Reader rd = new Dsd.Reader(fc, d);
            int base = d.rate / 16;
            int oc = rd.oc;
            boolean dop = false;
            String why = "";
            int mode = Dxd.sp().getInt("dsd_mode", 0);
            if (mode == 1) {
                why = "PCM conversion is selected in Settings";
            } else if (Fx.spatialOn()) {
                why = "AMP360 / Stage / 8D / Reverb is on, so the DSD is converted to PCM to be processed";
            } else if (base > Dxd.cap()) {
                why = "DoP needs " + Dxd.khz(base) + ", above the maximum output rate (" + Dxd.khz(Dxd.cap()) + ")";
            } else {
                this.forceBp = true;
                try {
                    out = open(base, 2, "DSD");
                } catch (Throwable th) {
                    out = null;
                    why = "the output rejected " + Dxd.khz(base);
                } finally {
                    this.forceBp = false;
                }
                if (out != null) {
                    if (out.mix && (out.enc == 22 || out.enc == 21)) {
                        dop = true;
                    } else {
                        why = out.mix ? "the DAC granted a bit-perfect format that cannot carry DoP" : "no bit-perfect USB DAC (" + this.bpNote + ")";
                        close(out);
                        out = null;
                    }
                }
            }
            int k = 0;
            Dsd.Dec conv = null;
            Dxd.Chain chain = null;
            int outRate = base;
            if (!dop) {
                k = Dxd.factor(base, Dxd.cap());
                while (true) {
                    try {
                        out = open(base >> k, oc, "DSD");
                        break;
                    } catch (Throwable th) {
                        if ((base >> (k + 1)) < 44100) {
                            throw new Exception("The audio output rejected " + Dxd.khz(base >> k) + ": " + th);
                        }
                        k++;
                    }
                }
                outRate = base >> k;
                conv = new Dsd.Dec(d.rate, oc);
                chain = k > 0 ? new Dxd.Chain(base, oc, k) : null;
            }
            this.durMs = d.durationMs();
            if (cur.dur <= 0) {
                cur.dur = this.durMs;
            }
            this.qual = Qual.dsd(d.rate);
            String path0 = this.path;
            int nl = path0.indexOf('\n');
            String rest = nl >= 0 ? path0.substring(nl) : "";
            StringBuilder sb = new StringBuilder();
            sb.append(d.describe()).append("\n→ Native DSD reader (").append(d.containerName()).append(", no MediaCodec)");
            if (dop) {
                sb.append("\n→ DoP ").append(Dxd.khz(base)).append(" on a ").append(out.enc == 22 ? "32-bit" : "24-bit").append(" bit-perfect stream, no processing");
            } else {
                sb.append("\n→ DSD → PCM ").append(Dxd.khz(outRate)).append(" (16:1 Kaiser FIR");
                if (k > 0) {
                    sb.append(" + ").append(1 << k).append(":1");
                }
                sb.append(", 1 dB headroom)");
                this.bpNote = "DoP not used: " + why + ". The DSD is converted to PCM, so EQ and DSP apply.";
            }
            this.path = sb.append(rest).toString();
            fire();
            int fr = Math.max(4096, base / 25);
            fr -= fr % (1 << k);
            fr -= fr % 2;
            int n = fr * 2;
            byte[][] in = new byte[oc][n];
            float[] fbuf = new float[fr * oc];
            int[] words = new int[fr * 2];
            int phase = 0;
            if (dop) {
                int lead = base / 5;
                while (lead > 0) {
                    int c2 = Math.min(lead, fr);
                    phase = Dsd.dopSilence(c2, words, phase);
                    writeDop(out, words, c2 * 2);
                    lead -= c2;
                }
            }
            while (true) {
                if (gen != this.gen) {
                    z = false;
                    break;
                }
                if (this.paused) {
                    out.at.pause();
                    while (this.paused && gen == this.gen) {
                        Thread.sleep(40L);
                    }
                    if (gen != this.gen) {
                        z = false;
                        break;
                    }
                    out.at.play();
                }
                if (this.seekMs >= 0) {
                    long j = this.seekMs;
                    this.seekMs = -1L;
                    rd.seek(((j * d.rate) / 8000) & ~1L);
                    if (conv != null) {
                        conv.reset();
                    }
                    if (chain != null) {
                        chain.reset();
                    }
                    out.at.pauseNow();
                    out.at.flush();
                    Amp360.reset();
                    out.at.play();
                    this.posMs = j;
                }
                int got = rd.read(in, n);
                got -= got % 2;
                if (got <= 0) {
                    int indexOf = this.list.indexOf(cur);
                    int ni = nextIdx(indexOf >= 0 ? indexOf : i);
                    if (ni >= 0 && ni < this.list.size()) {
                        this.chainTo = ni;
                    }
                    z = true;
                    break;
                }
                if (dop) {
                    phase = Dsd.dop(in, got, oc, words, phase);
                    writeDop(out, words, got);
                } else {
                    int cn = conv.process(in, got, fbuf);
                    float[] data = fbuf;
                    int dn = cn;
                    if (chain != null) {
                        dn = chain.process(fbuf, cn);
                        data = chain.result();
                    }
                    if (dn > 0) {
                        writeF(out, Arrays.copyOf(data, dn * oc), oc, System.nanoTime());
                    }
                }
                this.posMs = (rd.position() * 8000L) / d.rate;
            }
            if (z && out != null && gen == this.gen) {
                if (dop) {
                    int tail = base / 7;
                    while (tail > 0) {
                        int c2 = Math.min(tail, fr);
                        phase = Dsd.dopSilence(c2, words, phase);
                        writeDop(out, words, c2 * 2);
                        tail -= c2;
                    }
                }
                drain(out, gen);
            }
        } finally {
            close(out);
            try {
                pfd.close();
            } catch (Throwable th2) {
            }
        }
        return z;
    }

    /** 10.4: declared bit depth of a lossless file (FLAC / WAV header, else the decoder's own PCM encoding), 0 when unknown. */
    int declaredBits(T t, Dec dec) {
        int b = 0;
        try {
            b = Spec.declBits(this.c, t.u);
        } catch (Throwable ignored) {
        }
        if (b <= 0 && dec != null && dec.src != null && dec.src.equals("RAW")) {
            b = dec.pe == 21 ? 24 : dec.pe == 22 ? 32 : dec.pe == 3 ? 8 : dec.pe == 2 ? 16 : 0;
        }
        return b;
    }

    /** 18.6: AC-3 / E-AC-3 / TrueHD through FFmpeg; the decoded bed goes to AMP360 (or a stereo fold-down). */
    boolean decodeFf(int i, int gen) throws Exception {
        boolean done = false;
        T cur = this.list.get(i);
        cur.pn = false;
        Out out = null;
        Amp360.levels = null;
        Amp360.note = "";
        if (Amp360.active()) {
            Boolean r = decodeObjects(i, gen);
            if (r != null) {
                return r;
            }
        }
        try (FfDec d = FfDec.open(this.c, cur.u)) {
            if (d == null) {
                throw new Exception("This Dolby Digital / TrueHD file cannot be decoded");
            }
            int oc = d.channels > 1 ? 2 : 1;
            out = open(d.rate, oc, "DOLBY");
            if (d.durationMs > 0) {
                this.durMs = d.durationMs;
                if (cur.dur <= 0) {
                    cur.dur = d.durationMs;
                }
            }
            this.srcMask = d.mask;
            this.qual = Qual.of("EAC3", d.rate, 0);
            int nl = this.path.indexOf('\n');
            this.path = "FFmpeg decoder · " + d.channels + " ch bed · " + d.rate + " Hz"
                    + (d.atmos ? "\n→ Atmos stream: the bed is rendered, the objects are not decoded" : "") + (nl >= 0 ? this.path.substring(nl) : "");
            fire();
            final int fr = 2048;
            float[] buf = new float[fr * d.channels];
            long frames = 0;
            while (gen == this.gen) {
                if (this.paused) {
                    out.at.pause();
                    while (this.paused && gen == this.gen) {
                        Thread.sleep(40L);
                    }
                    if (gen != this.gen) {
                        break;
                    }
                    out.at.play();
                }
                if (this.seekMs >= 0) {
                    long j = this.seekMs;
                    this.seekMs = -1L;
                    if (d.seek(j)) {
                        out.at.pauseNow();
                        out.at.flush();
                        Amp360.reset();
                        out.at.play();
                        frames = j * d.rate / 1000;
                        this.posMs = j;
                    }
                }
                int n = d.read(buf, fr);
                if (n <= 0) {
                    int at = this.list.indexOf(cur);
                    int ni = nextIdx(at >= 0 ? at : i);
                    if (ni >= 0 && ni < this.list.size()) {
                        this.chainTo = ni;
                    }
                    done = true;
                    break;
                }
                float[] data = Arrays.copyOf(buf, n * d.channels);
                if (d.channels > 2) {
                    writeRendered(out, Amp360.render(data, d.channels, d.mask, d.rate, null, 0), System.nanoTime());
                } else {
                    writeF(out, data, d.channels, System.nanoTime());
                }
                frames += n;
                this.posMs = frames * 1000L / d.rate;
            }
            if (done && gen == this.gen) {
                drain(out, gen);
            }
        } finally {
            close(out);
        }
        return done;
    }

    /** 18.7: Atmos objects through oadec. Null = this file has no object programme (or no decoder): use the bed path. */
    Boolean decodeObjects(int i, int gen) throws Exception {
        T cur = this.list.get(i);
        java.io.File bin = new java.io.File(this.c.getApplicationInfo().nativeLibraryDir, "libampoadec.so");
        if (!bin.canExecute()) {
            Amp360.note = "Object decoder is not in this build";
            return null;
        }
        FfDec.Demux dm = FfDec.Demux.open(this.c, cur.u, 0);
        if (dm == null) {
            return null;
        }
        if (Amp360.fullObjects) {
            Boolean r = decodeFullObjects(i, gen, bin, dm);
            if (r != null) {
                return r;
            }
            dm = FfDec.Demux.open(this.c, cur.u, 0);   // fall through to the live 7.1.4 render
            if (dm == null) {
                return null;
            }
        }
        ObjStream s = null;
        Out out = null;
        try {
            long total = 0;
            try (FfDec info = FfDec.open(this.c, cur.u)) {
                if (info == null) {
                    return null;
                }
                total = info.durationMs;
                this.srcMask = ObjStream.MASK;
                final int rate = info.rate;
                s = new ObjStream(bin, dm);
                final float[] buf = new float[2048 * ObjStream.CHANNELS];
                int n = s.read(buf);
                if (n <= 0) {
                    Amp360.note = s.message();
                    Amp360.log("Object decoder: " + Amp360.note);
                    return null;
                }
                out = open(rate, 2, "DOLBY");
                if (total > 0) {
                    this.durMs = total;
                    if (cur.dur <= 0) {
                        cur.dur = total;
                    }
                }
                this.qual = Qual.of("EAC3", rate, 0);
                String label = "ATMOS OBJECTS → 7.1.4 → 360";
                int nl = this.path.indexOf('\n');
                this.path = "oadec object decoder · 7.1.4 render · " + rate + " Hz\n→ AMP360 binaural" + (nl >= 0 ? this.path.substring(nl) : "");
                fire();
                long frames = 0;
                while (gen == this.gen) {
                    if (this.paused) {
                        out.at.pause();
                        while (this.paused && gen == this.gen) {
                            Thread.sleep(40L);
                        }
                        if (gen != this.gen) {
                            break;
                        }
                        out.at.play();
                    }
                    if (this.seekMs >= 0) {   // restart the decoder at the new place
                        long j = this.seekMs;
                        this.seekMs = -1L;
                        s.close();
                        dm.close();
                        dm = FfDec.Demux.open(this.c, cur.u, j);
                        if (dm == null) {
                            throw new Exception("Seek failed");
                        }
                        s = new ObjStream(bin, dm);
                        out.at.pauseNow();
                        out.at.flush();
                        Amp360.reset();
                        out.at.play();
                        frames = j * rate / 1000;
                        this.posMs = j;
                        n = s.read(buf);
                    }
                    if (n <= 0) {
                        int at = this.list.indexOf(cur);
                        int ni = nextIdx(at >= 0 ? at : i);
                        if (ni >= 0 && ni < this.list.size()) {
                            this.chainTo = ni;
                        }
                        drain(out, gen);
                        return true;
                    }
                    writeRendered(out, Amp360.objects(Arrays.copyOf(buf, n * ObjStream.CHANNELS), rate, label), System.nanoTime());
                    frames += n;
                    this.posMs = frames * 1000L / rate;
                    n = s.read(buf);
                }
                return false;
            }
        } finally {
            if (s != null) {
                s.close();
            }
            if (dm != null) {
                dm.close();
            }
            Amp360.levels = null;
            if (out != null) {
                close(out);
            }
        }
    }

    /** Every object at its own OAMD position: export ADM with oadec, then play it through the ADM renderer. Null = fall back. */
    Boolean decodeFullObjects(int i, int gen, java.io.File bin, FfDec.Demux dm) throws Exception {
        T cur = this.list.get(i);
        // one file per playback: a cancelled, still running export must never delete or overwrite the next track's file
        java.io.File[] old = this.c.getCacheDir().listFiles((d, n) -> n.startsWith("amp360obj"));
        if (old != null) for (java.io.File f : old) f.delete();
        java.io.File base = new java.io.File(this.c.getCacheDir(), "amp360obj" + gen);
        java.io.File wav = new java.io.File(base.getPath() + ".wav");
        try {
            long ms;
            try (FfDec info = FfDec.open(this.c, cur.u)) {
                ms = info == null ? 0 : info.durationMs;
            }
            long need = (ms > 0 ? ms / 1000 : 600) * 48000L * 32 * 3;   // up to 32 tracks of 24-bit 48 kHz
            if (this.c.getCacheDir().getUsableSpace() < need + (200L << 20)) {
                Amp360.log("Full objects need " + (need >> 20) + " MB free; using live 7.1.4");
                return null;
            }
            Amp360.log("Preparing all objects…");
            long t0 = System.currentTimeMillis();
            String error = ObjStream.exportAdm(bin, dm, base, () -> gen != this.gen);
            if (gen != this.gen) {
                return false;
            }
            Wav w = null;
            if (error == null) {
                try (FileInputStream in = new FileInputStream(wav)) {
                    w = Wav.parse(in.getChannel());
                }
            }
            if (w == null) {
                Amp360.log("Full objects failed (" + (error == null ? "unreadable ADM" : error) + "); using live 7.1.4");
                return null;
            }
            Amp360.log("Objects ready in " + (System.currentTimeMillis() - t0) / 1000 + " s · " + w.ch + " tracks");
            return decodeNative(i, gen, w, android.net.Uri.fromFile(wav));
        } finally {
            dm.close();
            wav.delete();
        }
    }

    boolean decodeCodec(int i, int gen) throws Exception {
        boolean z = false;
        T cur = this.list.get(i);
        cur.pn = false;
        Dec dec = Dec.start(this.c, cur.u);
        Out out = null;
        MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
        int ci = i;
        try {
            while (true) {
                if (gen != this.gen) {
                    z = false;
                    break;
                }
                if (this.paused && out != null) {
                    out.at.pause();
                    while (this.paused && gen == this.gen) {
                        Thread.sleep(40L);
                    }
                    if (gen != this.gen) {
                        z = false;
                        break;
                    }
                    out.at.play();
                }
                if (this.seekMs >= 0) {
                    long j = this.seekMs;
                    this.seekMs = -1L;
                    dec.ex.seekTo(1000 * j, 2);
                    dec.mc.flush();
                    dec.in = false;
                    if (out != null) {
                        out.at.pauseNow();
                        out.at.flush();
                    Amp360.reset();
                        out.at.play();
                    }
                    this.posMs = j;
                }
                int dequeueInputBuffer;
                if (!dec.in && (dequeueInputBuffer = dec.mc.dequeueInputBuffer(4000L)) >= 0) {
                    int readSampleData = dec.ex.readSampleData(dec.mc.getInputBuffer(dequeueInputBuffer), 0);
                    if (readSampleData < 0) {
                        dec.mc.queueInputBuffer(dequeueInputBuffer, 0, 0, 0L, 4);
                        dec.in = true;
                    } else {
                        dec.mc.queueInputBuffer(dequeueInputBuffer, 0, readSampleData, dec.ex.getSampleTime(), 0);
                        dec.ex.advance();
                    }
                }
                int dequeueOutputBuffer = dec.mc.dequeueOutputBuffer(bufferInfo, 4000L);
                if (dequeueOutputBuffer == -2) {
                    // output format known/changed: (re)open the AudioTrack only if rate or channels differ
                    MediaFormat outputFormat = dec.mc.getOutputFormat();
                    dec.rate = outputFormat.getInteger("sample-rate");
                    dec.ch = outputFormat.getInteger("channel-count");
                    dec.pe = outputFormat.containsKey("pcm-encoding") ? outputFormat.getInteger("pcm-encoding") : 2;
                    dec.oc = dec.ch > 1 ? 2 : 1;
                    // Android channel masks are the WAVE mask shifted by two bits
                    this.srcMask = outputFormat.containsKey("channel-mask") ? outputFormat.getInteger("channel-mask") >>> 2 : 0;
                    if (gen == this.gen) {
                        this.qual = Qual.of(dec.src, dec.rate, Qual.lossyName(dec.src) != null ? 0 : declaredBits(cur, dec));
                    }
                    Out open;
                    if (out != null && out.rate == dec.rate && out.oc == dec.oc) {
                        open = out;
                    } else {
                        if (out != null) {
                            drain(out, gen);
                            close(out);
                        }
                        open = open(dec.rate, dec.oc, dec.src);
                    }
                    try {
                        fire();
                    } catch (Throwable th) {
                        out = open;
                        throw th;
                    }
                    out = open;
                } else if (dequeueOutputBuffer >= 0) {
                    if (out != null && bufferInfo.size > 0) {
                        write(out, dec.mc.getOutputBuffer(dequeueOutputBuffer), bufferInfo, dec.pe, dec.ch, dec.oc);
                    }
                    dec.mc.releaseOutputBuffer(dequeueOutputBuffer, false);
                    this.posMs = bufferInfo.presentationTimeUs / 1000;
                    if ((bufferInfo.flags & 4) != 0) {
                        // end of this track: move on to the next one without closing the AudioTrack (gapless)
                        int indexOf = this.list.indexOf(cur);
                        if (indexOf >= 0) {
                            ci = indexOf;
                        }
                        int ni = nextIdx(ci);
                        if (ni < 0 || ni >= this.list.size()) {
                            z = true;
                            break;
                        }
                        if (Dxd.wantsNative(Dxd.probe(this.c, this.list.get(ni))) || Dxd.probeDsd(this.c, this.list.get(ni)) != null
                                || FfDec.wants(this.c, this.list.get(ni))) {
                            this.chainTo = ni; // next track needs the native reader: finish this one, then chain
                            z = true;
                            break;
                        }
                        T nt;
                        Dec nd;
                        try {
                            nt = this.list.get(ni);
                            nd = Dec.start(this.c, nt.u);
                            dec.stop();
                        } catch (Exception e) {
                            z = true;
                            break;
                        }
                        try {
                            nt.pn = false;
                            this.idx = ni;
                            this.durMs = nt.dur;
                            this.posMs = 0L;
                            fire();
                        } catch (Exception e2) {
                            dec = nd;
                            z = true;
                            break;
                        } catch (Throwable th) {
                            dec = nd;
                            throw th;
                        }
                        dec = nd;
                        cur = nt;
                        ci = ni;
                    }
                }
            }
            if (z && out != null && gen == this.gen) {
                drain(out, gen);
            }
        } catch (Throwable th) {
            close(out);
            dec.stop();
            throw th;
        }
        close(out);
        dec.stop();
        return z;
    }
}
