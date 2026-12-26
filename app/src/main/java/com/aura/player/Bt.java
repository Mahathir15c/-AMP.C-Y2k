package com.aura.player;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.List;

/**
 * 12.5: Bluetooth audio monitor. Reports only what Android actually hands an ordinary app; everything newer than
 * the oldest APIs is read reflectively and simply stays unknown when the phone refuses.
 */
final class Bt {
    private static Context app;
    private static AudioManager am;
    private static final Handler H = new Handler(Looper.getMainLooper());

    /** Current Bluetooth output, null when none. */
    static AudioDeviceInfo dev;
    private static String devKey = "", devName = "";
    static long since;
    static int underruns;
    private static int lastUnder = -1;
    private static Object lastStream;
    private static A2dp codec;
    private static int battery = -1;
    private static String batteryFor = "";
    static String rssi = "";

    private static final class A2dp {
        String name = "", rates = "", depths = "", bitrate = "", device = "";
    }

    static void start(Context c) {
        if (app == null) {
            app = c.getApplicationContext();
            am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            am.registerAudioDeviceCallback(new AudioDeviceCallback() {
                @Override
                public void onAudioDevicesAdded(AudioDeviceInfo[] d) {
                    update();
                }

                @Override
                public void onAudioDevicesRemoved(AudioDeviceInfo[] d) {
                    update();
                }
            }, H);
            IntentFilter f = new IntentFilter();
            f.addAction("android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED");
            f.addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED");
            try {
                app.registerReceiver(new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context x, Intent i) {
                        receive(i);
                    }
                }, f);
            } catch (Throwable ignored) {
            }
        }
        update();
        applyProfile();
    }

    static boolean permitted() {
        return app != null && app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    static SharedPreferences sp() {
        return app.getSharedPreferences("bt", 0);
    }

    static BluetoothAdapter adapter() {
        BluetoothManager m = app == null ? null : (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
        return m == null ? null : m.getAdapter();
    }

    static Object call(Object o, String method) {
        try {
            return o.getClass().getMethod(method).invoke(o);
        } catch (Throwable t) {
            return null;
        }
    }

    static boolean isBt(int type) {
        return type == 8 || type == 26 || type == 27 || type == 30;
    }

    static boolean isLe(int type) {
        return type == 26 || type == 27 || type == 30;
    }

    static String address(AudioDeviceInfo d) {
        Object a = d == null ? null : call(d, "getAddress");
        return a == null ? "" : a.toString();
    }

    private static AudioDeviceInfo find() {
        AudioDeviceInfo first = null;
        String routed = routedAddress();
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (isBt(d.getType())) {
                if (first == null || (routed.length() > 0 && routed.equals(address(d)))) {
                    first = d;
                }
            }
        }
        return first;
    }

    /** Where Android currently sends media audio (empty when it will not say). */
    private static String routedAddress() {
        try {
            List<?> l = (List<?>) AudioManager.class.getMethod("getAudioDevicesForAttributes", AudioAttributes.class)
                    .invoke(am, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build());
            Object a = l.isEmpty() ? null : call(l.get(0), "getAddress");
            return a == null ? "" : a.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    static boolean connected() {
        return dev != null;
    }

    static String name() {
        return devName;
    }

    static String key() {
        return devKey;
    }

    static synchronized void update() {
        if (app == null) {
            return;
        }
        AudioDeviceInfo d = find();
        String key = "", name = "";
        if (d != null) {
            String a = address(d);
            name = String.valueOf(d.getProductName());
            key = a.length() > 0 ? a : name;
        }
        if (key.equals(devKey)) {
            dev = d;
            if (name.length() > 0) {
                devName = name;
            }
            return;
        }
        SharedPreferences p = sp();
        String hist = p.getString("history", "");
        long now = System.currentTimeMillis();
        if (devKey.length() > 0) {
            hist = BtLogic.addHistory(hist, now, false, devName, 100);
        }
        if (key.length() > 0) {
            hist = BtLogic.addHistory(hist, now, true, name, 100);
        }
        p.edit().putString("history", hist).apply();
        dev = d;
        devKey = key;
        devName = name;
        since = now;
        underruns = 0;
        lastUnder = -1;
        rssi = "";
        if (codec != null && !codec.device.equals(key)) {
            codec = null;
        }
        H.removeCallbacks(sample);
        if (d != null) {
            H.postDelayed(sample, 1000L);
            readCodec();
        }
        applyProfile();
    }

    /** App-side underruns of the live stream, counted only while a Bluetooth output is connected. */
    private static final Runnable sample = new Runnable() {
        @Override
        public void run() {
            if (dev == null) {
                return;
            }
            try {
                Engine e = Engine.I;
                Engine.Out o = e == null ? null : e.liveOut;
                if (o != null) {
                    int u = o.at.underruns();
                    if (o == lastStream && lastUnder >= 0 && u > lastUnder) {
                        underruns += u - lastUnder;
                    }
                    lastStream = o;
                    lastUnder = u;
                }
            } catch (Throwable ignored) {
            }
            H.postDelayed(this, 1000L);
        }
    };

    /** Audio queued in the app's own stream. The headset's internal delay is not included (Android does not report it). */
    static String bufferDelay() {
        try {
            Engine e = Engine.I;
            Engine.Out o = e == null ? null : e.liveOut;
            if (o == null || e.paused) {
                return "Play a song";
            }
            long frames = o.wr - o.at.head();
            int r = o.at.rate();
            return frames < 0 || r <= 0 ? "Not available" : (frames * 1000 / r) + " ms";
        } catch (Throwable t) {
            return "Not available";
        }
    }

    private static void receive(Intent i) {
        try {
            BluetoothDevice d = (BluetoothDevice) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (String.valueOf(i.getAction()).endsWith("BATTERY_LEVEL_CHANGED")) {
                if (d != null) {
                    batteryFor = d.getAddress();
                    battery = i.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1);
                }
            } else {
                setCodec(i.getParcelableExtra("android.bluetooth.extra.CODEC_STATUS"), d == null ? devKey : d.getAddress());
            }
        } catch (Throwable ignored) {
        }
    }

    private static void setCodec(Object status, String device) {
        Object cfg = status == null ? null : call(status, "getCodecConfig");
        if (cfg == null) {
            return;
        }
        Object type = call(cfg, "getCodecType"), rate = call(cfg, "getSampleRate"), bits = call(cfg, "getBitsPerSample");
        if (type == null) {
            return;
        }
        A2dp c = new A2dp();
        c.device = device;
        // Android 15+ names vendor codecs (aptX Adaptive and so on) itself
        Object ext = call(cfg, "getExtendedCodecType");
        Object extName = ext == null ? null : call(ext, "getCodecName");
        c.name = extName != null ? extName.toString() : BtLogic.codecName((Integer) type);
        c.rates = rate == null ? "" : BtLogic.rates((Integer) rate);
        c.depths = bits == null ? "" : BtLogic.depths((Integer) bits);
        Object s1 = call(cfg, "getCodecSpecific1");
        c.bitrate = (Integer) type == 4 && s1 != null ? BtLogic.ldacRate((Long) s1) : "";
        codec = c;
    }

    /** Asks the A2DP service directly. Most phones refuse ordinary apps; then only the change broadcast can fill this. */
    static void readCodec() {
        BluetoothAdapter a = adapter();
        if (a == null || !permitted()) {
            return;
        }
        try {
            a.getProfileProxy(app, new BluetoothProfile.ServiceListener() {
                @Override
                public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    try {
                        for (BluetoothDevice d : proxy.getConnectedDevices()) {
                            if (d.getAddress().equals(devKey)) {
                                setCodec(proxy.getClass().getMethod("getCodecStatus", BluetoothDevice.class).invoke(proxy, d), devKey);
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    adapter().closeProfileProxy(profile, proxy);
                }

                @Override
                public void onServiceDisconnected(int profile) {
                }
            }, BluetoothProfile.A2DP);
        } catch (Throwable ignored) {
        }
    }

    private static A2dp current() {
        return codec != null && codec.device.equals(devKey) ? codec : null;
    }

    /** Codec of the connected device, "" when Android has not told us. LE Audio always carries LC3. */
    static String codecName() {
        if (dev == null) {
            return "";
        }
        if (isLe(dev.getType())) {
            return "LC3 (LE Audio)";
        }
        A2dp c = current();
        return c == null ? "" : c.name;
    }

    static String codecRates() {
        return current() == null ? "" : current().rates;
    }

    static String codecDepths() {
        return current() == null ? "" : current().depths;
    }

    static String codecBitrate() {
        return current() == null ? "" : current().bitrate;
    }

    /** The paired device behind the current output; needs the permission. */
    static BluetoothDevice remote() {
        try {
            BluetoothAdapter a = adapter();
            if (a == null || !permitted()) {
                return null;
            }
            for (BluetoothDevice d : a.getBondedDevices()) {
                if (d.getAddress().equals(devKey) || devName.equals(d.getName())) {
                    return d;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static List<BluetoothDevice> paired() {
        List<BluetoothDevice> l = new ArrayList<>();
        try {
            if (permitted() && adapter() != null) {
                l.addAll(adapter().getBondedDevices());
            }
        } catch (Throwable ignored) {
        }
        return l;
    }

    static String battery() {
        BluetoothDevice d = remote();
        if (d != null) {
            Object v = call(d, "getBatteryLevel");
            if (v instanceof Integer && (Integer) v >= 0) {
                return v + " %";
            }
            if (d.getAddress().equals(batteryFor) && battery >= 0) {
                return battery + " %";
            }
        }
        return permitted() ? "Not reported" : "Needs permission";
    }

    /** Real RSSI over a short GATT link; only devices that accept a Bluetooth LE connection answer. */
    static void readRssi() {
        final BluetoothDevice d = remote();
        if (d == null) {
            rssi = "Needs permission";
            return;
        }
        rssi = "Reading...";
        try {
            final BluetoothGatt[] g = {null};
            final Runnable timeout = new Runnable() {
                @Override
                public void run() {
                    if (rssi.equals("Reading...")) {
                        rssi = "Device did not answer";
                    }
                    if (g[0] != null) {
                        g[0].close();
                        g[0] = null;
                    }
                }
            };
            g[0] = d.connectGatt(app, false, new BluetoothGattCallback() {
                @Override
                public void onConnectionStateChange(BluetoothGatt gatt, int status, int state) {
                    if (state == BluetoothProfile.STATE_CONNECTED) {
                        gatt.readRemoteRssi();
                    }
                }

                @Override
                public void onReadRemoteRssi(BluetoothGatt gatt, int value, int status) {
                    rssi = status == 0 ? value + " dBm (LE link)" : "Device did not answer";
                    H.post(timeout);
                }
            }, BluetoothDevice.TRANSPORT_LE);
            H.postDelayed(timeout, 8000L);
        } catch (Throwable t) {
            rssi = "Not available";
        }
    }

    // ------------------------------------------------------------------ per-device EQ profiles and DSP bypass

    static boolean auto() {
        return sp().getBoolean("auto", true);
    }

    static boolean hasProfile(String key) {
        return sp().contains("prof_" + key);
    }

    static boolean bypass(String key) {
        return sp().getBoolean("byp_" + key, false);
    }

    private static BtLogic.Snap capture(Main m) {
        BtLogic.Snap s = new BtLogic.Snap();
        s.pxOn = Px.on;
        s.pxLim = Px.lim;
        s.px = Px.txt == null ? "" : Px.txt;
        s.eqOn = m.e.eqOn;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < m.e.eq.length; i++) {
            b.append(i > 0 ? "," : "").append(m.e.eq[i]);
        }
        s.eq = b.toString();
        s.fxMaster = Fx.master;
        s.geqOn = Fx.geqOn;
        return s;
    }

    private static void apply(Main m, BtLogic.Snap s) {
        Px.on = s.pxOn;
        Px.lim = s.pxLim;
        Px.txt = s.px;
        Px.parse(s.px);
        Px.putB("px_on", s.pxOn);
        Px.putB("px_lim", s.pxLim);
        Px.putS("px_prof", s.px);
        Px.push();
        String[] v = s.eq.split(",");
        for (int i = 0; i < m.e.eq.length && i < v.length; i++) {
            try {
                m.e.eq[i] = Float.parseFloat(v[i]);
            } catch (NumberFormatException ignored) {
            }
        }
        m.e.eqOn = s.eqOn;
        m.sp.edit().putBoolean("eqOn", s.eqOn).apply();
        m.e.eqVer++;
        Scr.saveEq();
        Scr.eqChanged();
        Fx.master = s.fxMaster;
        Fx.geqOn = s.geqOn;
        Fx.changed();
    }

    /** Pre-amp, balance, width and the channel tools: neutral while bypassed (their saved settings are untouched). */
    private static void extras(Main m, boolean off) {
        SharedPreferences p = m.sp;
        m.e.pre = off ? 0 : p.getInt("pre", 12) - 12;
        m.e.bal = off ? 0 : (p.getInt("bal", 100) - 100) / 100.0f;
        m.e.width = off ? 1 : p.getInt("wid", 100) / 100.0f;
        m.e.mono = !off && p.getBoolean("mono", false);
        m.e.swap = !off && p.getBoolean("swap", false);
        m.e.xfeed = !off && p.getBoolean("xf", false);
        m.e.inv = !off && p.getBoolean("inv", false);
        m.e.eqVer++;
    }

    /**
     * Brings EQ / DSP in line with the connected device: its saved profile and bypass, or the user's own settings
     * ("base", remembered before the first change) once no such device is connected.
     */
    static void applyProfile() {
        Main m = Main.I;
        if (app == null || m == null || m.e == null || m.sp == null) {
            return;
        }
        try {
            SharedPreferences p = sp();
            boolean prof = dev != null && auto() && hasProfile(devKey);
            boolean byp = dev != null && bypass(devKey);
            BtLogic.Snap base = BtLogic.Snap.decode(p.getString("base", null));
            if (!prof && !byp) {
                if (base != null) {
                    apply(m, base);
                    extras(m, false);
                    p.edit().remove("base").apply();
                }
                return;
            }
            if (base == null) {
                base = capture(m);
                p.edit().putString("base", base.encode()).apply();
            }
            BtLogic.Snap s = prof ? BtLogic.Snap.decode(p.getString("prof_" + devKey, null)) : null;
            if (s == null) {
                s = BtLogic.Snap.decode(base.encode());
            }
            if (byp) {
                s.pxOn = s.pxLim = s.eqOn = s.fxMaster = false;
            }
            apply(m, s);
            extras(m, byp);
        } catch (Throwable ignored) {
        }
    }

    static void saveProfile() {
        Main m = Main.I;
        if (m != null && dev != null && !bypass(devKey)) {
            SharedPreferences.Editor e = sp().edit().putString("prof_" + devKey, capture(m).encode());
            if (sp().getString("base", null) == null) {
                e.putString("base", capture(m).encode());
            }
            e.apply();
        }
    }

    static void deleteProfile() {
        sp().edit().remove("prof_" + devKey).apply();
        applyProfile();
    }

    static void setAuto(boolean on) {
        sp().edit().putBoolean("auto", on).apply();
        applyProfile();
    }

    static void setBypass(boolean on) {
        sp().edit().putBoolean("byp_" + devKey, on).apply();
        applyProfile();
    }
}
