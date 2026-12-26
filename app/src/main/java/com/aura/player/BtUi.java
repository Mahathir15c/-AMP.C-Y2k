package com.aura.player;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.media.AudioDeviceInfo;
import android.os.Build;
import android.os.ParcelUuid;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 12.5: Audio Lab > Bluetooth. Built from the shared themed rows, so every theme styles it like the other Lab pages. */
final class BtUi {
    private BtUi() {
    }

    private static android.widget.TextView delay;

    static View screen() {
        Bt.start(Main.I);
        final LinearLayout body = Lab.body();
        final String[] shown = {""};
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                Bt.update();
                // rebuild only when something visible changed
                String s = signature();
                if (!s.equals(shown[0])) {
                    shown[0] = s;
                    body.removeAllViews();
                    build(body);
                }
                // changes every second: updated in place so the page is not rebuilt under the finger
                if (delay != null) {
                    delay.setText(Bt.bufferDelay());
                }
            }
        };
        refresh.run();
        return Lab.page("BLUETOOTH", body, 1000, refresh);
    }

    private static String signature() {
        String s = Bt.permitted() + "|" + Bt.key() + Bt.name() + "|" + Bt.codecName() + Bt.codecRates() + Bt.codecDepths()
                + Bt.codecBitrate() + "|" + Bt.underruns + "|" + Bt.rssi + "|" + Bt.auto() + "|" + Bt.sp().getAll().hashCode()
                + "|" + output() + "|" + on();
        if (Bt.connected()) {
            s += Bt.battery() + (System.currentTimeMillis() - Bt.since) / 60000 + Bt.hasProfile(Bt.key());
        }
        return s + Bt.paired().size();
    }

    private static boolean on() {
        try {
            BluetoothAdapter a = Bt.adapter();
            return a != null && a.isEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    private static String output() {
        Engine e = Engine.I;
        Engine.Out o = e == null ? null : e.liveOut;
        if (o == null) {
            return "";
        }
        try {
            return o.at.rate() + " Hz · " + Engine.bits(o.enc);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String or(String s, String other) {
        return s == null || s.length() == 0 ? other : s;
    }

    private static View nav(String title, String sub, final Runnable r) {
        return Y.rowNav(title, sub, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                r.run();
            }
        });
    }

    private static void open(String action) {
        try {
            Main.I.startActivity(new Intent(action));
        } catch (Throwable t) {
            Main.I.flash("This phone has no such settings screen");
        }
    }

    private static final Runnable SETTINGS = new Runnable() {
        @Override
        public void run() {
            open(Settings.ACTION_BLUETOOTH_SETTINGS);
        }
    };

    private static void build(LinearLayout body) {
        if (!Bt.permitted()) {
            Lab.card(body, "PERMISSION",
                    Lab.note("AMP.C needs “Nearby devices” to read paired devices, codec and battery. It does not scan for devices or use location."),
                    nav("Allow Bluetooth access", "Opens the Android permission prompt", new Runnable() {
                        @Override
                        public void run() {
                            Main.I.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 7);
                        }
                    }),
                    nav("Permission blocked?", "Open AMP.C’s app settings", new Runnable() {
                        @Override
                        public void run() {
                            try {
                                Main.I.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        android.net.Uri.parse("package:" + Main.I.getPackageName())));
                            } catch (Throwable ignored) {
                            }
                        }
                    }));
        }
        if (Bt.connected()) {
            device(body);
            noise(body);
            profile(body);
        } else {
            Lab.card(body, "CONNECTED DEVICE",
                    Lab.note(on() ? "No Bluetooth headphone or speaker is connected." : "Bluetooth is off."),
                    nav("Connect a device", "Android only lets its own settings connect headphones", SETTINGS));
        }
        paired(body);
        phone(body);
        history(body);
    }

    private static String type(int t) {
        return t == 8 ? "Classic audio (A2DP)" : t == 26 ? "LE Audio headset" : t == 27 ? "LE Audio speaker" : "LE Audio broadcast";
    }

    private static void device(LinearLayout body) {
        AudioDeviceInfo d = Bt.dev;
        BluetoothDevice r = Bt.remote();
        String features = "";
        String major = "";
        if (r != null) {
            try {
                BluetoothClass c = r.getBluetoothClass();
                if (c != null) {
                    int k = c.getDeviceClass();
                    major = k == 0x404 || k == 0x418 ? "Headset / headphones" : k == 0x414 ? "Loudspeaker" : k == 0x420 ? "Car audio" : "Audio device";
                }
                ParcelUuid[] u = r.getUuids();
                if (u != null) {
                    String all = "";
                    for (ParcelUuid p : u) {
                        all += p.toString().substring(0, 8) + " ";
                    }
                    features = (all.contains("0000110b") ? "A2DP " : "")
                            + (all.contains("0000184e") || all.contains("00001850") ? "LE-Audio " : "")
                            + (all.contains("0000184f") ? "Auracast-receive " : "");
                }
            } catch (Throwable ignored) {
            }
        }
        Lab.card(body, "CONNECTED DEVICE",
                Y.rowInfo("Name", Bt.name()),
                Y.rowInfo("Connection", type(d.getType())),
                Y.rowInfo("Kind", or(major, "Not available")),
                Y.rowInfo("Advertised audio", or(features.trim(), "Not reported")),
                Y.rowInfo("Device BT version", "Not exposed"),
                Y.rowInfo("Battery", Bt.battery()));
        String file = "";
        Engine e = Engine.I;
        if (e != null && e.cur() != null && Fmt.label(e.cur()).length() > 0) {
            file = Fmt.label(e.cur());
        }
        Lab.card(body, "CODEC AND FORMAT",
                Y.rowInfo("Active codec", or(Bt.codecName(), "Not reported")),
                Y.rowInfo("Link sample rate", or(Bt.codecRates(), "Not reported")),
                Y.rowInfo("Link bit depth", or(Bt.codecDepths(), "Not reported")),
                Y.rowInfo("Link bit rate", or(Bt.codecBitrate(), "Not reported")),
                Y.rowInfo("App output", or(output(), "Play a song")),
                Y.rowInfo("Source file", or(file, "Not scanned")),
                Lab.note("Android usually tells ordinary apps the codec only when it changes, or not at all. "
                        + "Reconnect the headphone with AMP.C open, or check Developer options > Bluetooth audio codec."),
                nav("Developer options", "Android’s own codec, sample rate and quality switches", new Runnable() {
                    @Override
                    public void run() {
                        open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
                    }
                }));
        long min = (System.currentTimeMillis() - Bt.since) / 60000;
        int drops = BtLogic.disconnectsSince(Bt.sp().getString("history", ""), System.currentTimeMillis() - 86400000L, Bt.name());
        Lab.card(body, "STABILITY AND LATENCY",
                Y.rowInfo("Connected for", min + " min"),
                Y.rowInfo("Disconnects (24 h)", String.valueOf(drops)),
                Y.rowInfo("App audio dropouts", String.valueOf(Bt.underruns)),
                delayRow(),
                Y.rowInfo("Signal (RSSI)", or(Bt.rssi, "Not read")),
                nav("Read signal strength", "Works only with devices that accept a Bluetooth LE link", new Runnable() {
                    @Override
                    public void run() {
                        Bt.readRssi();
                    }
                }),
                nav("Restart audio output", "Reopens the stream if sound is stuck", new Runnable() {
                    @Override
                    public void run() {
                        Engine en = Engine.I;
                        if (en != null && en.cur() != null && !en.paused) {
                            en.restart();
                        } else {
                            Main.I.flash("Play a song first");
                        }
                    }
                }),
                Lab.note("Dropouts are gaps inside AMP.C’s own stream. Radio glitches and the headphone’s own delay are not visible to apps."));
    }

    private static View delayRow() {
        View row = Y.rowInfo("App buffer delay", Bt.bufferDelay());
        delay = (android.widget.TextView) ((LinearLayout) row).getChildAt(1);
        return row;
    }

    /** {name fragment, app label, package}: the makers' own apps, which speak each headset's private protocol. */
    private static final String[][] MAKERS = {
            {"wh-", "Sony Sound Connect", "com.sony.songpal.mdr"}, {"wf-", "Sony Sound Connect", "com.sony.songpal.mdr"},
            {"linkbuds", "Sony Sound Connect", "com.sony.songpal.mdr"}, {"bose", "Bose", "com.bose.bosemusic"},
            {"jbl", "JBL Headphones", "com.jbl.oneapp"}, {"soundcore", "soundcore", "com.oceanwing.soundcore"}};

    /** Android has no API to switch a headset's ANC / ENC, so the controls are shown disabled rather than faked. */
    private static void noise(LinearLayout body) {
        String name = Bt.name().toLowerCase(Locale.US);
        String label = "";
        Intent launch = null;
        for (String[] m : MAKERS) {
            if (name.contains(m[0])) {
                label = m[1];
                launch = Main.I.getPackageManager().getLaunchIntentForPackage(m[2]);
                break;
            }
        }
        final Intent app = launch;
        View anc = Y.rowInfo("ANC (noise cancelling)", "Unavailable");
        View enc = Y.rowInfo("ENC (call mic noise)", "Unavailable");
        anc.setAlpha(0.4f);
        enc.setAlpha(0.4f);
        View open = nav(app != null ? "Open " + label : "Maker’s app",
                app != null ? "Change noise control there" : "No supported maker app found for this device", new Runnable() {
            @Override
            public void run() {
                if (app != null) {
                    Main.I.startActivity(app);
                }
            }
        });
        if (app == null) {
            open.setAlpha(0.4f);
            open.setEnabled(false);
        }
        Lab.card(body, "NOISE CONTROL", anc, enc, open,
                Lab.note("Android gives apps no way to switch ANC or ENC. Use the headphone’s buttons or its maker’s app."));
    }

    private static void profile(LinearLayout body) {
        final boolean has = Bt.hasProfile(Bt.key());
        List<View> rows = new ArrayList<>();
        rows.add(Y.rowSwitch("Automatic profile switching", Bt.auto(), new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                Bt.setAuto(z);
            }
        }, "Loads this headphone’s EQ when it connects and restores your own settings when it disconnects."));
        rows.add(Y.rowSwitch("DSP bypass for this device", Bt.bypass(Bt.key()), new Y.BoolCb() {
            @Override
            public void on(boolean z) {
                Bt.setBypass(z);
            }
        }, "Turns off Parametric EQ, both graphic EQs, DSP Studio, limiter, pre-amp and channel tools."));
        rows.add(Y.rowInfo("Saved profile", has ? "Yes" : "None"));
        rows.add(nav(has ? "Update profile" : "Save profile", "Stores the current EQ and DSP on/off for " + Bt.name(), new Runnable() {
            @Override
            public void run() {
                if (Bt.bypass(Bt.key())) {
                    Main.I.flash("Turn DSP bypass off first");
                } else {
                    Bt.saveProfile();
                    Main.I.flash("Profile saved");
                }
            }
        }));
        if (has) {
            rows.add(nav("Delete profile", "This headphone will use your normal settings", new Runnable() {
                @Override
                public void run() {
                    Bt.deleteProfile();
                }
            }));
        }
        rows.add(nav("Parametric EQ", "Edit filters, then update the profile", new Runnable() {
            @Override
            public void run() {
                Main.I.push(Peq.screen());
            }
        }));
        Lab.card(body, "HEADPHONE EQ PROFILE", rows.toArray(new View[0]));
    }

    private static void paired(LinearLayout body) {
        if (!Bt.permitted()) {
            return;
        }
        List<View> rows = new ArrayList<>();
        for (BluetoothDevice d : Bt.paired()) {
            try {
                BluetoothClass c = d.getBluetoothClass();
                if (c != null && c.getMajorDeviceClass() != BluetoothClass.Device.Major.AUDIO_VIDEO) {
                    continue;
                }
                boolean now = Bt.connected() && (d.getAddress().equals(Bt.key()) || Bt.name().equals(d.getName()));
                rows.add(nav(or(d.getName(), d.getAddress()), (now ? "Connected" : "Tap to reconnect in Bluetooth settings")
                        + (Bt.hasProfile(d.getAddress()) ? " · EQ profile" : ""), SETTINGS));
            } catch (Throwable ignored) {
            }
        }
        rows.add(nav("Manage devices", "Pair, rename, connect or forget in Android settings", SETTINGS));
        Lab.card(body, "PAIRED AUDIO DEVICES", rows.toArray(new View[0]));
    }

    private static String feature(String method) {
        BluetoothAdapter a = Bt.adapter();
        Object v = a == null ? null : Bt.call(a, method);
        if (v instanceof Boolean) {
            return (Boolean) v ? "Yes" : "No";
        }
        if (v instanceof Integer) {
            return (Integer) v == 10 ? "Yes" : (Integer) v == 11 ? "No" : "Unknown";
        }
        return "Unknown";
    }

    private static void phone(LinearLayout body) {
        String le = feature("isLeAudioSupported");
        String min = le.equals("Yes") ? "5.2 or newer" : feature("isLe2MPhySupported").equals("Yes") ? "5.0 or newer" : "Not exposed";
        Lab.card(body, "THIS PHONE",
                Y.rowInfo("Model", Build.MANUFACTURER + " " + Build.MODEL),
                Y.rowInfo("Bluetooth version", min),
                Y.rowInfo("LE Audio (LC3)", le),
                Y.rowInfo("Auracast source", feature("isLeAudioBroadcastSourceSupported")),
                Y.rowInfo("Auracast assistant", feature("isLeAudioBroadcastAssistantSupported")),
                Y.rowInfo("LE 2M PHY", feature("isLe2MPhySupported")),
                Y.rowInfo("LE Coded PHY", feature("isLeCodedPhySupported")),
                Lab.note("Android has no exact version number. “Or newer” is what the listed features require."));
    }

    private static void history(LinearLayout body) {
        List<View> rows = new ArrayList<>();
        SimpleDateFormat f = new SimpleDateFormat("d MMM HH:mm", Locale.US);
        for (String[] h : BtLogic.history(Bt.sp().getString("history", ""))) {
            if (rows.size() >= 20) {
                break;
            }
            rows.add(Y.rowInfo(h[2], (h[1].equals("C") ? "Connected " : "Left ") + f.format(new Date(Long.parseLong(h[0])))));
        }
        if (rows.isEmpty()) {
            rows.add(Lab.note("Nothing recorded yet. History is kept while AMP.C is running."));
        } else {
            rows.add(nav("Clear history", "Removes the list above", new Runnable() {
                @Override
                public void run() {
                    Bt.sp().edit().remove("history").apply();
                }
            }));
        }
        Lab.card(body, "CONNECTION HISTORY", rows.toArray(new View[0]));
    }
}
