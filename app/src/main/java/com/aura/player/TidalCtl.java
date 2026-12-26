package com.aura.player;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import java.util.List;

/**
 * 13.5: remote control of the TIDAL app. TIDAL decodes and plays the song (AMP.C's engine cannot, and EQ / DSP do not
 * apply); AMP.C connects to TIDAL's own media session, asks it to play a song, and shows the play / pause / next / seek
 * interface, the cover and the song details on its own player screen. Nothing is downloaded or decoded here.
 */
final class TidalCtl {
    static final String PKG = "com.aspiro.tidal";
    private static final Handler H = new Handler(Looper.getMainLooper());

    /** Bumped on every change reported by TIDAL so the screen knows when to repaint. */
    static volatile int version;
    /** One short line for the screen: what AMP.C is doing, or why it could not. */
    static volatile String status = "";

    private static MediaBrowser browser;
    private static MediaController ctl;
    private static Runnable whenReady;
    private static boolean connecting;
    private static int attempt;

    private static final MediaController.Callback CB = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState s) {
            version++;
        }

        @Override
        public void onMetadataChanged(MediaMetadata m) {
            version++;
        }

        @Override
        public void onSessionDestroyed() {
            ctl = null;
            version++;
        }
    };

    private TidalCtl() {
    }

    static boolean installed(Context c) {
        try {
            c.getPackageManager().getPackageInfo(PKG, 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    static boolean connected() {
        return ctl != null;
    }

    // ------------------------------------------------------------------ connection

    /** Connects to TIDAL's media service (starting it if needed). {@code ready} runs on the main thread once connected. */
    static void connect(final Context c, final Runnable ready) {
        if (ctl != null) {
            if (ready != null) {
                ready.run();
            }
            return;
        }
        whenReady = ready;
        if (connecting) {
            return;
        }
        if (!installed(c)) {
            status = "TIDAL app is not installed";
            version++;
            return;
        }
        ComponentName cn = null;
        try {
            Intent i = new Intent("android.media.browse.MediaBrowserService").setPackage(PKG);
            List<ResolveInfo> l = c.getPackageManager().queryIntentServices(i, PackageManager.GET_META_DATA);
            if (l != null && !l.isEmpty()) {
                cn = new ComponentName(PKG, l.get(0).serviceInfo.name);
            }
        } catch (Throwable ignored) {
        }
        if (cn == null) {
            status = "This TIDAL version does not allow remote control";
            version++;
            return;
        }
        connecting = true;
        status = "Connecting to TIDAL...";
        version++;
        final int mine = ++attempt;
        browser = new MediaBrowser(c.getApplicationContext(), cn, new MediaBrowser.ConnectionCallback() {
            @Override
            public void onConnected() {
                connecting = false;
                try {
                    ctl = new MediaController(c.getApplicationContext(), browser.getSessionToken());
                    ctl.registerCallback(CB, H);
                    status = "";
                } catch (Throwable e) {
                    ctl = null;
                    status = "Could not connect to TIDAL";
                }
                version++;
                Runnable r = whenReady;
                whenReady = null;
                if (ctl != null && r != null) {
                    r.run();
                }
            }

            @Override
            public void onConnectionFailed() {
                connecting = false;
                status = "TIDAL did not accept the connection. Open TIDAL once, then try again";
                version++;
            }

            @Override
            public void onConnectionSuspended() {
                ctl = null;
                connecting = false;
                version++;
            }
        }, null);
        try {
            browser.connect();
        } catch (Throwable e) {
            connecting = false;
            status = "Could not connect to TIDAL";
            version++;
        }
        // a connection that never answers must not leave the screen waiting for ever
        H.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (connecting && mine == attempt) {
                    connecting = false;
                    status = "TIDAL did not answer. Open TIDAL once, then try again";
                    version++;
                }
            }
        }, 8000L);
    }

    static void disconnect() {
        try {
            if (ctl != null) {
                ctl.unregisterCallback(CB);
            }
            if (browser != null) {
                browser.disconnect();
            }
        } catch (Throwable ignored) {
        }
        ctl = null;
        browser = null;
        connecting = false;
    }

    // ------------------------------------------------------------------ starting a song

    /** Asks TIDAL to play a song by title and artist. TIDAL stays in the background. */
    static void playSong(final Context c, final String title, final String artist) {
        final Bundle ex = new Bundle();
        ex.putString(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Media.ENTRY_CONTENT_TYPE);
        ex.putString(MediaStore.EXTRA_MEDIA_TITLE, title);
        ex.putString(MediaStore.EXTRA_MEDIA_ARTIST, firstArtist(artist));
        search(c, (title + " " + firstArtist(artist)).trim(), ex);
    }

    static void playPlaylist(final Context c, final String name) {
        Bundle ex = new Bundle();
        ex.putString(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE);
        ex.putString("android.intent.extra.playlist", name);
        search(c, name, ex);
    }

    private static void search(final Context c, final String query, final Bundle extras) {
        status = "Asking TIDAL to play...";
        version++;
        connect(c, new Runnable() {
            @Override
            public void run() {
                try {
                    ctl.getTransportControls().playFromSearch(query, extras);
                    status = "";
                } catch (Throwable e) {
                    status = "TIDAL could not start this song";
                }
                version++;
            }
        });
        // if TIDAL has not started playing after a while, say so (the screen then offers "Open in TIDAL")
        H.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!playing() && !loading() && status.length() == 0) {
                    status = "TIDAL did not start playing. Press play, or open it in TIDAL";
                    version++;
                }
            }
        }, 7000L);
    }

    /** Fallback for the screen's button: opens the song's page in the TIDAL app. */
    static void openInTidal(Context c, String kind, String id) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://tidal.com/browse/" + kind + "/" + Uri.encode(id)));
            i.setPackage(PKG);
            c.startActivity(i);
        } catch (Throwable e) {
            Main.I.flash("Install the TIDAL app to play");
        }
    }

    private static String firstArtist(String a) {
        if (a == null) {
            return "";
        }
        int i = a.indexOf(',');
        return (i > 0 ? a.substring(0, i) : a).trim();
    }

    // ------------------------------------------------------------------ what TIDAL is playing

    private static MediaMetadata md() {
        try {
            return ctl == null ? null : ctl.getMetadata();
        } catch (Throwable e) {
            return null;
        }
    }

    private static PlaybackState st() {
        try {
            return ctl == null ? null : ctl.getPlaybackState();
        } catch (Throwable e) {
            return null;
        }
    }

    private static String str(String key) {
        MediaMetadata m = md();
        String s = m == null ? null : m.getString(key);
        return s == null ? "" : s;
    }

    static boolean has() {
        MediaMetadata m = md();
        return m != null && str(MediaMetadata.METADATA_KEY_TITLE).length() > 0;
    }

    static String title() {
        return str(MediaMetadata.METADATA_KEY_TITLE);
    }

    static String artist() {
        String a = str(MediaMetadata.METADATA_KEY_ARTIST);
        return a.length() > 0 ? a : str(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
    }

    static String album() {
        return str(MediaMetadata.METADATA_KEY_ALBUM);
    }

    static Bitmap art() {
        MediaMetadata m = md();
        if (m == null) {
            return null;
        }
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) {
            b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        }
        if (b == null) {
            b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        }
        return b;
    }

    static boolean playing() {
        PlaybackState s = st();
        return s != null && s.getState() == PlaybackState.STATE_PLAYING;
    }

    static boolean loading() {
        PlaybackState s = st();
        return s != null && (s.getState() == PlaybackState.STATE_BUFFERING || s.getState() == PlaybackState.STATE_CONNECTING);
    }

    static long dur() {
        MediaMetadata m = md();
        return m == null ? 0 : Math.max(0, m.getLong(MediaMetadata.METADATA_KEY_DURATION));
    }

    /** Position in ms, moved forward by the time since TIDAL last reported it. */
    static long pos() {
        PlaybackState s = st();
        if (s == null) {
            return 0;
        }
        long p = s.getPosition();
        if (s.getState() == PlaybackState.STATE_PLAYING && s.getLastPositionUpdateTime() > 0) {
            p += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
        }
        long d = dur();
        return Math.max(0, d > 0 ? Math.min(d, p) : p);
    }

    // ------------------------------------------------------------------ transport

    static void toggle() {
        try {
            if (ctl == null) {
                return;
            }
            if (playing() || loading()) {
                ctl.getTransportControls().pause();
            } else {
                ctl.getTransportControls().play();
            }
        } catch (Throwable ignored) {
        }
    }

    static void next() {
        try {
            if (ctl != null) {
                ctl.getTransportControls().skipToNext();
            }
        } catch (Throwable ignored) {
        }
    }

    static void prev() {
        try {
            if (ctl != null) {
                ctl.getTransportControls().skipToPrevious();
            }
        } catch (Throwable ignored) {
        }
    }

    static void seek(long ms) {
        try {
            if (ctl != null) {
                ctl.getTransportControls().seekTo(Math.max(0, ms));
                version++;
            }
        } catch (Throwable ignored) {
        }
    }

    /** TIDAL's own custom action whose name contains {@code word} (for example "shuffle"), or null when it offers none. */
    static PlaybackState.CustomAction custom(String word) {
        PlaybackState s = st();
        if (s == null || s.getCustomActions() == null) {
            return null;
        }
        for (PlaybackState.CustomAction a : s.getCustomActions()) {
            String n = (a.getAction() + " " + a.getName()).toLowerCase(java.util.Locale.ROOT);
            if (n.contains(word)) {
                return a;
            }
        }
        return null;
    }

    static boolean runCustom(String word) {
        PlaybackState.CustomAction a = custom(word);
        try {
            if (a != null && ctl != null) {
                ctl.getTransportControls().sendCustomAction(a, null);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }
}
