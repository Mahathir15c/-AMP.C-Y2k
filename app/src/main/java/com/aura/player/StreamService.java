package com.aura.player;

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
import android.R;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.os.SystemClock;

/**
 * 14.0: foreground service of the streaming player. It keeps add-on playback alive in the background and owns the
 * MediaSession (lock-screen and Bluetooth controls, seek bar) and the media notification. It only mirrors
 * {@link StreamPlayer}; the library player has its own {@link PlayerService} and the two never share a session.
 */
public final class StreamService extends Service {
    private static StreamService inst;
    private static final int ID = 2;
    private static final String CH = "ampc_stream";
    private MediaSession ms;
    private String metaKey = "";
    private Bitmap metaArt;
    private boolean foreground;
    private BroadcastReceiver noisy;

    /** Starts, refreshes or stops the service so that it matches the player. Main thread. */
    static void sync(Context c) {
        if (inst != null) {
            inst.refresh();
        } else if (StreamPlayer.busy()) {
            try {
                c.startForegroundService(new Intent(c, StreamService.class));
            } catch (RuntimeException e) {
                // not allowed to start from the background; the player keeps working, only the notification is missing
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        NotificationChannel ch = new NotificationChannel(CH, "Streaming", NotificationManager.IMPORTANCE_LOW);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        ms = new MediaSession(this, "AMPC Stream");
        ms.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                StreamPlayer.resume();
            }

            @Override
            public void onPause() {
                StreamPlayer.pause();
            }

            @Override
            public void onSkipToNext() {
                StreamPlayer.next();
            }

            @Override
            public void onSkipToPrevious() {
                StreamPlayer.prev();
            }

            @Override
            public void onSeekTo(long pos) {
                StreamPlayer.seek((int) pos);
            }

            @Override
            public void onStop() {
                StreamPlayer.stop();
            }
        });
        ms.setActive(true);
        noisy = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                StreamPlayer.pause();   // headphones unplugged
            }
        };
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public int onStartCommand(Intent in, int flags, int id) {
        String a = in == null ? null : in.getAction();
        if ("prev".equals(a)) {
            StreamPlayer.prev();
        } else if ("next".equals(a)) {
            StreamPlayer.next();
        } else if ("tg".equals(a)) {
            StreamPlayer.toggle();
        } else if ("stop".equals(a)) {
            StreamPlayer.stop();
        }
        if (!foreground) {
            startForeground(ID, build(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            foreground = true;
        }
        refresh();
        return START_NOT_STICKY;
    }

    private void refresh() {
        if (!StreamPlayer.busy()) {
            if (foreground) {
                stopForeground(STOP_FOREGROUND_REMOVE);
                foreground = false;
            }
            stopSelf();
            return;
        }
        String key = StreamPlayer.title + "|" + StreamPlayer.artist + "|" + StreamPlayer.info + "|" + StreamPlayer.dur();
        if (!key.equals(metaKey) || metaArt != StreamPlayer.art) {
            metaKey = key;
            metaArt = StreamPlayer.art;
            MediaMetadata.Builder b = new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, StreamPlayer.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, StreamPlayer.artist).putString(MediaMetadata.METADATA_KEY_ALBUM, StreamPlayer.info);
            if (StreamPlayer.dur() > 0) {
                b.putLong(MediaMetadata.METADATA_KEY_DURATION, StreamPlayer.dur());
            }
            if (metaArt != null) {
                b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, metaArt);
            }
            ms.setMetadata(b.build());
        }
        int st = StreamPlayer.playing() ? PlaybackState.STATE_PLAYING
                : (StreamPlayer.loading() || !StreamPlayer.active() ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PAUSED);
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP
                | (StreamPlayer.hasNext() ? PlaybackState.ACTION_SKIP_TO_NEXT : 0) | PlaybackState.ACTION_SKIP_TO_PREVIOUS;
        ms.setPlaybackState(new PlaybackState.Builder().setActions(actions)
                .setState(st, StreamPlayer.pos(), st == PlaybackState.STATE_PLAYING ? 1.0f : 0.0f, SystemClock.elapsedRealtime()).build());
        getSystemService(NotificationManager.class).notify(ID, build());
    }

    private Notification.Action act(String a, int icon, String label) {
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), label,
                PendingIntent.getService(this, a.hashCode(), new Intent(this, StreamService.class).setAction(a), PendingIntent.FLAG_IMMUTABLE)).build();
    }

    private Notification build() {
        boolean pl = StreamPlayer.playing();
        Notification.Builder b = new Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_media_play)
                .setContentTitle(StreamPlayer.title.length() == 0 ? "AMP.C" : StreamPlayer.title).setContentText(StreamPlayer.artist)
                .setSubText(StreamPlayer.info).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setCategory(Notification.CATEGORY_TRANSPORT)
                .setOnlyAlertOnce(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE));
        if (StreamPlayer.art != null) {
            b.setLargeIcon(StreamPlayer.art);
        }
        b.addAction(act("prev", R.drawable.ic_media_previous, "Previous"))
                .addAction(act("tg", pl ? R.drawable.ic_media_pause : R.drawable.ic_media_play, pl ? "Pause" : "Play"))
                .addAction(act("next", R.drawable.ic_media_next, "Next"));
        b.setStyle(new Notification.MediaStyle().setMediaSession(ms.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        return b.build();
    }

    @Override
    public void onTaskRemoved(Intent i) {
        StreamPlayer.stop();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        inst = null;
        try {
            unregisterReceiver(noisy);
        } catch (RuntimeException ignored) {
        }
        ms.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
