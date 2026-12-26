package com.aura.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.PowerManager;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.File;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 13.0: the streaming player. It shares nothing with the offline engine (own MediaPlayer, own screen); the two only
 * hand audio focus to each other, so starting one pauses the other. No EQ or DSP is applied to streams.
 * 14.0: a queue of search results (next / previous / auto-advance), a foreground {@link StreamService} (MediaSession,
 * notification, lock-screen controls) and lyrics supplied by the add-on when it has them.
 */
final class StreamPlayer {
    private static MediaPlayer mp;
    /** og56: the queue index that already got its one automatic retry. */
    private static int retryIndex = -1;
    private static AudioFocusRequest focus;
    private static AudioManager am;
    private static boolean preparing, resumeOnGain;
    /** Bumped on every state change so the screen knows when to repaint. */
    static volatile int version;
    static String title = "", artist = "", info = "", error = "";
    static volatile Bitmap art;
    /** 14.5: same transport options as the library player: shuffle, repeat (0 off, 1 all, 2 one), software volume, quality badge. */
    static boolean shuffle;
    static int repeat;
    static float vol = 1.0f;
    static volatile Qual.Tag tag = Qual.EMPTY;
    private static String resolvingBase = "";
    /** 14.0: the queue (search results) and the position in it. Only touched on the main thread. */
    private static final List<AddonHub.Hit> queue = new ArrayList<>();
    private static int index = -1, gen;
    /** og65 shuffle order and play history (see Shuf). */
    private static final Shuf<AddonHub.Hit> shuf = new Shuf<>();
    private static volatile boolean resolving;
    private static Context app;
    /** Lyrics the add-on supplied for the current song (null: it has none, or none yet) and the song they belong to. */
    static volatile AddonJson.Lyrics lyrics;
    static volatile String lyricsKey = "";
    /** True while the add-on is still being asked for lyrics, so the screen does not look elsewhere first. */
    static volatile boolean lyricsPending;

    static boolean active() {
        return mp != null;
    }

    /** True only while a song is being looked up/downloaded, before it is confirmed playable; nothing has a key to show lyrics for yet. */
    static boolean resolving() {
        return resolving;
    }

    /** True while the selected queue item is resolving, preparing, or playing. */
    static boolean busy() {
        return mp != null || resolving;
    }

    /** "Downloading 3.2 MB" / "Downloading 41%" while the current track's audio is being fetched, or "" when there is nothing to show
     *  (not yet started, size unknown and nothing received yet, or not resolving). Read straight from the live byte counter the
     *  download itself updates, so it reflects the real network transfer, not a guess. */
    static String progress() {
        if (resolvingBase.length() == 0) {
            return "";
        }
        long[] p = JsHost.PROGRESS.get(resolvingBase);
        if (p == null || p[0] <= 0) {
            return "";
        }
        String got = p[0] >= 1024 * 1024 ? String.format(java.util.Locale.US, "%.1f MB", p[0] / (1024.0 * 1024.0)) : (p[0] / 1024) + " KB";
        if (p[1] > 0) {
            return "Downloading " + Math.min(99, (int) (p[0] * 100L / p[1])) + "% (" + got + ")";
        }
        return "Downloading " + got;
    }

    /** Human-readable state for the stream player; never reports a selected/resolving track as empty. */
    static String stateLabel() {
        if (resolving) {
            String dl = progress();
            return dl.length() > 0 ? dl.toUpperCase(java.util.Locale.US) + "…" : "LOOKING UP THE SONG…";
        }
        if (preparing) return "BUFFERING STREAM…";
        if (mp != null) return playing() ? "PLAYING · " + info : "PAUSED · " + info;
        return error == null ? "" : error;
    }

    private static void changed() {
        version++;
        if (app != null) {
            StreamService.sync(app);
        }
    }

    static boolean hasNext() {
        if (index < 0 || queue.isEmpty()) {
            return false;
        }
        if (shuffle && queue.size() > 1) {
            return shuf.next(queue, index, repeat == 1) >= 0;   // og65: ends after the last song when repeat is off
        }
        return index + 1 < queue.size() || repeat == 1;
    }

    static void setShuffle(boolean on) {
        shuffle = on;
        try { Main.I.sp.edit().putBoolean("sshuf", on).apply(); } catch (Throwable ignored) { }
        version++;
    }

    static void cycleRepeat() {
        repeat = (repeat + 1) % 3;
        try { Main.I.sp.edit().putInt("srep", repeat).apply(); } catch (Throwable ignored) { }
        version++;
    }

    private static boolean prefsLoaded;

    static void loadPrefs() {
        if (prefsLoaded) {
            return;
        }
        prefsLoaded = true;
        try {
            shuffle = Main.I.sp.getBoolean("sshuf", false);
            repeat = Main.I.sp.getInt("srep", 0);
            vol = Main.I.sp.getInt("svol", 100) / 100.0f;
        } catch (Throwable ignored) {
        }
    }

    static void setVol(float v) {
        vol = Math.max(0.0f, Math.min(1.0f, v));
        try {
            if (mp != null) {
                mp.setVolume(vol, vol);
            }
            Main.I.sp.edit().putInt("svol", Math.round(vol * 100)).apply();
        } catch (Throwable ignored) {
        }
    }

    /** Badge text and class for what is playing (lossy codec + bitrate, CD, 24-bit, hi-res or plain lossless). */
    static Qual.Tag tagOf(AddonJson.Stream s) {
        String f = s.format == null ? "" : s.format.toUpperCase(java.util.Locale.ROOT);
        boolean lossy = f.contains("MP3") || f.contains("AAC") || f.contains("MP4") && s.bitDepth == 0 || f.equals("OGG") || f.equals("MPEG-TS");
        if (lossy && s.bitDepth == 0) {
            String n = f.contains("MP3") ? "MP3" : f.equals("OGG") ? "OGG" : "AAC";
            return new Qual.Tag(n + (s.bitrate > 0 ? " " + s.bitrate : ""), Qual.LOSSY);
        }
        String n = f.contains("MP4") ? "ALAC" : f.length() == 0 ? "LOSSLESS" : f;
        if (s.bitDepth > 16 || s.sampleRate > 48000) {
            String d = (s.bitDepth > 0 ? s.bitDepth : 24) + "/" + (s.sampleRate > 0 ? trim(s.sampleRate / 1000.0) : "?");
            return new Qual.Tag(n + " " + d, s.sampleRate > 48000 ? Qual.HIRES : Qual.BIT24);
        }
        if (s.bitDepth == 16 && (s.sampleRate == 44100 || s.sampleRate == 0)) {
            return new Qual.Tag(n + " 16/44.1", Qual.CD);
        }
        return new Qual.Tag(n, Qual.LOSSLESS);
    }

    private static String trim(double d) {
        return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    static boolean hasPrev() {
        return index > 0 || shuffle;
    }

    static int queueSize() {
        return queue.size();
    }

    static int queueIndex() {
        return index;
    }

    /** Titles of the queue, for the queue screen. */
    static List<AddonHub.Hit> queueItems() {
        return new ArrayList<>(queue);
    }

    /** Removes a queued song other than the one playing. */
    static void remove(int i) {
        if (i >= 0 && i < queue.size() && i != index) {
            queue.remove(i);
            if (i < index) {
                index--;
            }
            version++;
        }
    }

    /** Starts the queue at {@code start}: each song is resolved (stream address, headers) just before it plays. */
    static void playQueue(Context c, List<AddonHub.Hit> hits, int start) {
        app = c.getApplicationContext();
        queue.clear();
        shuf.clear();
        queue.addAll(hits);
        YtQuickAdapter.loadMode(c);
        retryIndex = -1;
        YtQuickAdapter.noProxy = false;
        playIndex(Math.max(0, Math.min(start, queue.size() - 1)));
    }

    static void playIndex(final int i) {
        if (i < 0 || i >= queue.size()) {
            return;
        }
        index = i;
        final AddonHub.Hit h = queue.get(i);
        shuf.started(h);
        final int my = ++gen;
        if (resolvingBase.length() > 0) {
            JsStore.cancel(resolvingBase);
        }
        resolvingBase = h.a.base;
        tag = Qual.EMPTY;
        resolving = true;
        title = h.t.title;
        artist = h.t.artists;
        info = h.a.m.name;
        error = "";
        art = null;
        lyrics = null;
        lyricsKey = "";
        lyricsPending = false;
        changed();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String err = null;
                AddonJson.Stream st = null;
                try {
                    st = AddonHub.resolve(h.a, h.t);
                } catch (Exception e) {
                    err = e.getMessage() == null ? "Could not get this song" : e.getMessage();
                }
                final AddonJson.Stream s = st;
                final String fe = err;
                Main.I.h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (my != gen) {
                            return;   // the user already chose another song
                        }
                        resolving = false;
                        if (s == null) {
                            error = fe;
                            changed();
                            return;
                        }
                        Map<String, String> headers = new java.util.HashMap<>(s.headers);
                        if (h.a.m.auth.stream) {
                            headers.putAll(h.a.headers());
                        }
                        String d = (s.format.length() > 0 ? s.format.toUpperCase() : "") + (s.bitDepth > 0 ? " " + s.bitDepth + "-bit" : "")
                                + (s.sampleRate > 0 ? " " + s.sampleRate / 1000.0 + " kHz" : "") + (s.bitrate > 0 ? " " + s.bitrate + " kbps" : "");
                        SPlayer.pauseLibrary(Main.I);
                        tag = tagOf(s);
                        play(Main.I, s.url, headers, h.t.title, h.t.artists, h.a.m.name + (d.trim().length() > 0 ? " \u00b7 " + d.trim() : ""), h.t.artwork);
                        fetchLyrics(h, my);
                    }
                });
            }
        }, "aura-stream-resolve").start();
    }

    /** Lyrics only when the add-on declares them and really has them for this song. */
    private static void fetchLyrics(final AddonHub.Hit h, final int my) {
        if (!h.a.m.caps.contains("lyrics")) {
            return;
        }
        lyricsPending = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                AddonJson.Lyrics l = null;
                try {
                    l = AddonHub.lyrics(h.a, h.t);
                } catch (Exception ignored) {
                    // no lyrics is not an error the listener needs to see
                }
                final AddonJson.Lyrics fl = l;
                Main.I.h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (my == gen) {
                            lyricsKey = h.t.title + "|" + h.t.artists;
                            lyrics = fl;
                            lyricsPending = false;
                            version++;
                        }
                    }
                });
            }
        }, "aura-stream-lyrics").start();
    }

    static void next() {
        if (!hasNext()) {
            return;
        }
        if (shuffle && queue.size() > 1) {
            int k = shuf.next(queue, index, repeat == 1);
            if (k >= 0) {
                playIndex(k);
            }
        } else {
            shuf.off();
            playIndex(index + 1 < queue.size() ? index + 1 : 0);
        }
    }

    /** Like a CD player: after the first seconds the button restarts the song, otherwise it goes back one. */
    static void prev() {
        if (pos() > 3000) {
            seek(0);
        } else if (shuffle) {
            // og65: with shuffle, Previous goes back through the songs that were really played
            AddonHub.Hit back = shuf.previous(index >= 0 && index < queue.size() ? queue.get(index) : null);
            int bi = back == null ? -1 : queue.indexOf(back);
            if (bi >= 0) {
                playIndex(bi);
            } else {
                shuf.cancelBack();
                seek(0);
            }
        } else if (!hasPrev()) {
            seek(0);
        } else {
            playIndex(index - 1);
        }
    }

    static boolean playing() {
        try {
            return mp != null && !preparing && mp.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    static boolean loading() {
        return preparing;
    }

    static int pos() {
        try {
            return mp == null || preparing ? 0 : mp.getCurrentPosition();
        } catch (Exception e) {
            return 0;
        }
    }

    static int dur() {
        try {
            return mp == null || preparing ? 0 : Math.max(0, mp.getDuration());
        } catch (Exception e) {
            return 0;
        }
    }

    static void play(Context c, String url, Map<String, String> headers, String t, String a, String details, String artUrl) {
        app = c.getApplicationContext();
        release();
        title = t;
        artist = a;
        info = details;
        error = "";
        art = null;
        try {
            if (url != null && url.startsWith("file://")) {
                java.io.File local = new java.io.File(Uri.parse(url).getPath());
                if (!local.isFile() || !(local.getCanonicalPath().contains(File.separator + "ampc-downloads" + File.separator)
                        || local.getCanonicalPath().contains(File.separator + "cache" + File.separator + "ytaudio" + File.separator)))
                    throw new Exception("This local audio file is outside AMP.C's managed download folder");
            } else {
                AddonJson.check(url);
            }
            am = (AudioManager) c.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
            AudioAttributes aa = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(aa)
                    .setOnAudioFocusChangeListener(new AudioManager.OnAudioFocusChangeListener() {
                        @Override
                        public void onAudioFocusChange(int change) {
                            if (mp == null) {
                                return;
                            }
                            if (change == AudioManager.AUDIOFOCUS_LOSS) {
                                resumeOnGain = false;
                                pause();
                            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                                resumeOnGain = playing();
                                pause();
                            } else if (change == AudioManager.AUDIOFOCUS_GAIN && resumeOnGain) {
                                resumeOnGain = false;
                                resume();
                            }
                        }
                    }).build();
            if (am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                throw new Exception("Android did not give the audio to AMP.C");
            }
            UsbOut.handBack("the Stream player uses Android output");
            mp = new MediaPlayer();
            mp.setAudioAttributes(aa);
            mp.setWakeMode(c.getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer p) {
                    preparing = false;
                    retryIndex = -1;
                    p.setVolume(vol, vol);
                    p.start();
                    changed();
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer p) {
                    if (repeat == 2) {
                        playIndex(index);
                    } else if (hasNext()) {
                        next();
                    } else {
                        stop();
                    }
                }
            });
            final MediaPlayer.OnErrorListener errL = new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer p, final int what, final int extra) {
                    final int g = gen;
                    release();
                    if ((YtProxy.owns(url) || YtQuickAdapter.ownsFile(url)) && !YtQuickAdapter.preferAac && index >= 0) {
                        // 14.10: Android's player rejected the Opus/WebM stream: ask again for the AAC (m4a) version of the same song
                        YtQuickAdapter.preferAac = true;
                        playIndex(index);
                        return true;
                    }
                    if ((YtProxy.owns(url) || YtQuickAdapter.ownsFile(url)) && !YtQuickAdapter.noProxy && index >= 0) {
                        // og56: AAC failed as well: last try is the direct address without the loopback proxy
                        YtQuickAdapter.noProxy = true;
                        playIndex(index);
                        return true;
                    }
                    if (!YtProxy.owns(url) && url != null && !url.startsWith("file://") && index >= 0 && retryIndex != index) {
                        // og56: one automatic retry (fresh address) before giving up
                        retryIndex = index;
                        playIndex(index);
                        return true;
                    }
                    final String code = what + "/" + extra;
                    error = "This stream could not be played (" + code + ")";
                    changed();
                    final String u = url;
                    final Map<String, String> hs = headers;
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            String why = diagnose(u, hs);
                            final String msg = (why != null ? why : (extra == -110 ? "The stream did not start within 12 seconds (slow or blocked connection)" : "Android could not open or decode this audio")) + " (" + code + ")";
                            Main.I.h.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (g == gen && error.startsWith("This stream could not be played")) {
                                        error = msg;
                                        changed();
                                    }
                                }
                            });
                        }
                    }, "aura-stream-diagnose").start();
                    return true;
                }
            };
            mp.setOnErrorListener(errL);
            preparing = true;
            mp.setDataSource(c.getApplicationContext(), Uri.parse(url), headers);
            mp.prepareAsync();
            // og56: a stream that never starts ("BUFFERING STREAM..." forever) is treated like an error, so the fallbacks run
            final MediaPlayer watched = mp;
            Main.I.h.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (mp == watched && preparing) {
                        errL.onError(watched, -1, -110);
                    }
                }
            }, 12000);
        } catch (Exception e) {
            String message = e.getMessage() == null ? "Could not start the stream" : e.getMessage();
            release();
            error = message;
        }
        changed();
        if (artUrl != null && artUrl.length() > 0) {
            fetchArt(artUrl);
        }
    }

    /** og56: asks the server what it really sends, so the error says why instead of showing Android's raw code. Runs off the UI thread. */
    private static String diagnose(String url, Map<String, String> headers) {
        if (url == null || url.startsWith("file://")) {
            return null;
        }
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(8000);
            h.setReadTimeout(8000);
            h.setRequestProperty("Range", "bytes=0-2047");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    h.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            int code = h.getResponseCode();
            String type = h.getContentType() == null ? "" : h.getContentType().toLowerCase(java.util.Locale.US);
            if (code >= 400) {
                return "The server refused this song (HTTP " + code + ")"
                        + (code == 401 || code == 403 ? ": the link expired or needs a sign-in" : code == 404 || code == 410 ? ": the link no longer exists" : "");
            }
            byte[] buf = new byte[512];
            int n;
            try (InputStream in = h.getInputStream()) {
                n = in.read(buf);
            }
            if (n <= 0) {
                return "The server sent an empty answer";
            }
            String head = new String(buf, 0, n, "ISO-8859-1").trim().toLowerCase(java.util.Locale.US);
            if (type.contains("text/html") || head.startsWith("<!doctype") || head.startsWith("<html")) {
                return "The link returned a web page, not audio";
            }
            if (type.contains("dash+xml") || (head.startsWith("<?xml") && head.contains("<mpd"))) {
                return "This is a DASH manifest, which Android's player cannot play";
            }
            if (type.contains("json") || head.startsWith("{") || head.startsWith("[")) {
                return "The link returned data (JSON), not audio";
            }
            return null;
        } catch (java.net.UnknownHostException | java.net.SocketTimeoutException e) {
            return "Could not reach the server, check your internet connection";
        } catch (Exception e) {
            return "Could not reach the server" + (e.getMessage() == null ? "" : ": " + e.getMessage());
        } finally {
            if (h != null) {
                h.disconnect();
            }
        }
    }

    private static void fetchArt(final String u) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AddonJson.check(u);
                    HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
                    h.setConnectTimeout(8000);
                    h.setReadTimeout(8000);
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    try (InputStream in = h.getInputStream()) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) > 0 && b.size() < 3 << 20) {
                            b.write(buf, 0, n);
                        }
                    }
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = 2;
                    Bitmap bm = BitmapFactory.decodeByteArray(b.toByteArray(), 0, b.size(), o);
                    if (bm != null && mp != null) {
                        art = bm;
                        Main.I.h.post(new Runnable() {
                            @Override
                            public void run() {
                                changed();
                            }
                        });
                    }
                } catch (Exception ignored) {
                    // no artwork is fine
                }
            }
        }, "aura-stream-art").start();
    }

    static void pause() {
        try {
            if (mp != null && !preparing && mp.isPlaying()) {
                mp.pause();
            }
        } catch (Exception ignored) {
        }
        changed();
    }

    static void resume() {
        try {
            if (mp != null && !preparing && focus != null && am.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                mp.start();
            }
        } catch (Exception ignored) {
        }
        changed();
    }

    static void toggle() {
        if (playing()) {
            pause();
        } else {
            resume();
        }
    }

    static void seek(int ms) {
        try {
            if (mp != null && !preparing) {
                mp.seekTo(Math.max(0, ms));
            }
        } catch (Exception ignored) {
        }
        changed();
    }

    /** Ends playback and forgets the queue (the user pressed Stop, or the last song finished). */
    static void stop() {
        gen++;
        if (resolvingBase.length() > 0) {
            JsStore.cancel(resolvingBase);
            resolvingBase = "";
        }
        tag = Qual.EMPTY;
        resolving = false;
        queue.clear();
        shuf.clear();
        index = -1;
        lyrics = null;
        release();
    }

    /** Frees the MediaPlayer and the audio focus but keeps the queue (used between songs). */
    private static void release() {
        preparing = false;
        resumeOnGain = false;
        if (mp != null) {
            try {
                mp.release();
            } catch (Exception ignored) {
            }
            mp = null;
        }
        if (am != null && focus != null) {
            am.abandonAudioFocusRequest(focus);
        }
        focus = null;
        art = null;
        changed();
    }
}
