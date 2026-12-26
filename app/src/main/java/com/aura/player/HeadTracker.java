package com.aura.player;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * AMP360 head tracking. Only a real head-tracker sensor (Android exposes a headset's sensor as a dynamic sensor) is used,
 * never the phone's own motion sensors. It counts as available once the sensor has actually delivered data to this app and
 * the media route is Bluetooth. Many phones reserve this sensor for the system; then it is simply not available.
 * The listener runs only while probing or while audio is asking for the angle.
 */
final class HeadTracker {
    private static final int PERIOD_US = 20000;
    private static final long IDLE_MS = 3000;
    private static SensorManager sensors;
    private static AudioManager audio;
    private static Handler main;
    private static Sensor sensor;
    private static boolean listening;
    private static volatile boolean delivered, centre = true, btRoute;
    private static volatile long lastUse, routeAt;
    private static volatile double[] zero, now;

    private HeadTracker() {
    }

    private static final SensorEventListener EVENTS = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent e) {
            double[] q = HeadMath.quat(e.values[0], e.values[1], e.values[2]);
            if (centre || zero == null || e.firstEventAfterDiscontinuity) {
                zero = q;
                centre = false;
            }
            now = q;
            delivered = true;
        }

        @Override
        public void onAccuracyChanged(Sensor s, int accuracy) {
        }
    };

    private static final Runnable IDLE = new Runnable() {
        @Override
        public void run() {
            synchronized (HeadTracker.class) {
                if (!listening) return;
                if (SystemClock.elapsedRealtime() - lastUse >= IDLE_MS) stop();
                else main.postDelayed(this, IDLE_MS);
            }
        }
    };

    static synchronized void watch(Context c) {
        if (sensors != null) return;
        Context app = c.getApplicationContext();
        sensors = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        audio = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        main = new Handler(Looper.getMainLooper());
        if (sensors == null) return;
        sensors.registerDynamicSensorCallback(new SensorManager.DynamicSensorCallback() {
            @Override
            public void onDynamicSensorConnected(Sensor s) {
                if (s.getType() == Sensor.TYPE_HEAD_TRACKER) attach(s);
            }

            @Override
            public void onDynamicSensorDisconnected(Sensor s) {
                detach(s);
            }
        }, main);
        for (Sensor s : sensors.getDynamicSensorList(Sensor.TYPE_HEAD_TRACKER)) attach(s);
    }

    private static synchronized void attach(Sensor s) {
        stop();
        sensor = s;
        delivered = false;
        centre = true;
        routeAt = 0;
        start();   // probe: the idle check stops it again if nothing is playing
    }

    private static synchronized void detach(Sensor s) {
        if (sensor == null || sensor.getId() != s.getId()) return;
        stop();
        sensor = null;
        delivered = false;
        now = zero = null;
    }

    private static synchronized void start() {
        lastUse = SystemClock.elapsedRealtime();
        if (listening || sensor == null) return;
        try {
            listening = sensors.registerListener(EVENTS, sensor, PERIOD_US, 0, main);
        } catch (SecurityException e) {
            listening = false;
        }
        if (listening) main.postDelayed(IDLE, IDLE_MS);
    }

    private static synchronized void stop() {
        if (listening) sensors.unregisterListener(EVENTS);
        listening = false;
        if (main != null) main.removeCallbacks(IDLE);
    }

    private static boolean bluetooth() {
        long t = SystemClock.elapsedRealtime();
        if (routeAt == 0 || t - routeAt > 1000) {
            routeAt = t;
            boolean bt = false;
            AudioAttributes media = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build();
            for (AudioDeviceInfo d : audio.getAudioDevicesForAttributes(media)) {
                int type = d.getType();
                bt |= type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLE_HEADSET;
            }
            btRoute = bt;
        }
        return btRoute;
    }

    static boolean available() {
        return delivered && sensor != null && bluetooth();
    }

    static void recentre() {
        centre = true;
    }

    /** Radians, positive = turned right since the last recentre; 0 when tracking is not available. */
    static float yaw() {
        if (sensor == null) return 0f;
        start();
        double[] a = zero, b = now;
        return available() && a != null && b != null ? HeadMath.yaw(a, b) : 0f;
    }
}
