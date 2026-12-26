package com.aura.player;

import android.R;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import com.aura.player.Engine;

/** Foreground media service: MediaSession, notification and transport actions that keep playback alive in the background. */
public class PlayerService extends Service {
    boolean fg;
    MediaSession ms;
    Handler h = new Handler(Looper.getMainLooper());
    final BroadcastReceiver nz = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (UsbOut.ignoreNoisy()) {
                return;
            }
            if (Engine.I != null) {
                Engine.I.setPaused(true);
            }
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** Creates the MediaSession, notification channel and receivers and attaches to the Engine. */
    @Override
    public void onCreate() {
        super.onCreate();
        Crash.install(this);
        if (Engine.I == null) {
            Engine.I = new Engine(this);
        }
        try {
            registerReceiver(this.nz, new IntentFilter("android.media.AUDIO_BECOMING_NOISY"), 4);
        } catch (Throwable th) {
        }
        NotificationChannel channel = new NotificationChannel("aura", "Playback", 2);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        channel.setShowBadge(false);
        ((NotificationManager) getSystemService(NotificationManager.class)).createNotificationChannel(channel);
        this.ms = new MediaSession(this, "Aura");
        this.ms.setFlags(3);
        this.ms.setCallback(new MediaSession.Callback() {
            @Override
            public void onPause() {
                Engine.I.setPaused(true);
            }

            @Override
            public void onPlay() {
                Engine.I.setPaused(false);
            }

            @Override
            public void onSkipToNext() {
                Engine.I.next();
            }

            @Override
            public void onSeekTo(long j) {
                Engine.I.seek(j);
            }

            @Override
            public void onSkipToPrevious() {
                Engine.I.prev();
            }
        });
        this.ms.setActive(true);
        Engine.I.svc = new java.lang.Runnable() { @Override public void run() {
            PlayerService.this.upd();
        } };
        Engine.I.svcPos = new java.lang.Runnable() { @Override public void run() {
            PlayerService.this.syncPos();
        } };
    }

    /** Handles notification/transport actions (play, pause, next, prev, stop). */
    @Override
    public int onStartCommand(Intent intent, int i, int i2) {
        if (!this.fg) {
            startForeground(1, build(null, null), 2);
            this.fg = true;
        }
        String action = intent != null ? intent.getAction() : null;
        Engine engine = Engine.I;
        try {
            if ("tg".equals(action)) {
                engine.toggle();
            } else if ("next".equals(action)) {
                engine.next();
            } else if ("prev".equals(action)) {
                engine.prev();
            }
        } catch (Throwable th) {
        }
        upd();
        return 2;
    }

    /** Refreshes the MediaSession state and the notification from the Engine. */
    void upd() {
        final Engine engine = Engine.I;
        if (engine == null || this.ms == null) {
            return;
        }
        final Engine.T t = (engine.idx < 0 || engine.idx >= engine.list.size()) ? null : engine.list.get(engine.idx);
        if (t != null) {
            // post the notification immediately (no art) so it never depends on cover-art loading, then refresh it with the art
            push(t, engine.cachedArt(t.u, 800));
            new Thread(new java.lang.Runnable() { @Override public void run() {
                Bitmap art = null;
                try {
                    art = engine.art(t.u, 800);
                } catch (Throwable th) {
                }
                final Bitmap art2 = art;
                if (art2 != null) {
                    PlayerService.this.h.post(new java.lang.Runnable() { @Override public void run() {
                        PlayerService.this.push(t, art2);
                    } });
                }
            } }).start();
        }
    }

    /** Posts the notification for a track with its cover art. */
    void push(Engine.T t, Bitmap bitmap) {
        try {
            push2(t, bitmap);
        } catch (Throwable th) {
            try {
                ((NotificationManager) getSystemService(NotificationManager.class)).notify(1, build(t, null));
            } catch (Throwable th2) {
            }
        }
    }

    void push2(Engine.T t, Bitmap bitmap) {
        Engine engine = Engine.I;
        if (this.ms == null) {
            return;
        }
        boolean z = !engine.paused;
        this.ms.setMetadata(new MediaMetadata.Builder().putString("android.media.metadata.TITLE", t.title).putString("android.media.metadata.ARTIST", t.artist).putString("android.media.metadata.ALBUM", t.album).putString("android.media.metadata.DISPLAY_TITLE", t.title).putString("android.media.metadata.DISPLAY_SUBTITLE", t.artist).putString("android.media.metadata.DISPLAY_DESCRIPTION", t.album).putLong("android.media.metadata.DURATION", t.dur).putBitmap("android.media.metadata.ALBUM_ART", bitmap).putBitmap("android.media.metadata.ART", bitmap).build());
        publishState(engine);
        ((NotificationManager) getSystemService(NotificationManager.class)).notify(1, build(t, bitmap));
    }

    /** 9.7: publishes play state + position (a pending seek target counts) so the lock-screen / notification slider follows seeks. */
    void publishState(Engine engine) {
        MediaSession m = this.ms;
        if (m == null) {
            return;
        }
        boolean z = !engine.paused;
        m.setPlaybackState(new PlaybackState.Builder().setActions(822L).setState(z ? 3 : 2, engine.curPos(), z ? 1.0f : 0.0f).build());
    }

    /** 9.7: republishes only the playback position (no notification rebuild); called after every seek. */
    void syncPos() {
        Engine engine = Engine.I;
        if (engine == null) {
            return;
        }
        try {
            publishState(engine);
        } catch (Throwable th) {
        }
    }

    /** Builds one notification action button. */
    Notification.Action act(String str, int i, String str2) {
        return new Notification.Action.Builder(Icon.createWithResource(this, i), str2, PendingIntent.getService(this, str.hashCode(), new Intent(this, (Class<?>) PlayerService.class).setAction(str), 67108864)).build();
    }

    /** Builds the media-style notification. */
    Notification build(Engine.T t, Bitmap bitmap) {
        boolean z = (Engine.I == null || Engine.I.paused) ? false : true;
        Notification.Builder contentIntent = new Notification.Builder(this, "aura").setSmallIcon(R.drawable.ic_media_play).setContentTitle(t == null ? "AMP.C" : t.title).setContentText(t == null ? "" : t.artist).setVisibility(1).setOngoing(true).setCategory("transport").setOnlyAlertOnce(true).setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, (Class<?>) Main.class), 67108864));
        if (bitmap != null) {
            contentIntent.setLargeIcon(bitmap);
        }
        contentIntent.addAction(act("prev", R.drawable.ic_media_previous, "Previous")).addAction(act("tg", z ? R.drawable.ic_media_pause : 17301540, z ? "Pause" : "Play")).addAction(act("next", R.drawable.ic_media_next, "Next"));
        contentIntent.setStyle(new Notification.MediaStyle().setMediaSession(this.ms.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        return contentIntent.build();
    }

    /** Stops the engine and the service when the app task is removed. */
    @Override
    public void onTaskRemoved(Intent intent) {
        if (Engine.I != null) {
            Engine.I.stop();
        }
        stopSelf();
    }

    /** Releases the MediaSession and receivers. */
    @Override
    public void onDestroy() {
        try {
            unregisterReceiver(this.nz);
        } catch (Throwable th) {
        }
        if (Engine.I != null) {
            Engine.I.svc = null;
            Engine.I.svcPos = null;
        }
        MediaSession mediaSession = this.ms;
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
            this.ms = null;
        }
        super.onDestroy();
    }
}
