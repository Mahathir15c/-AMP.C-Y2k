package com.aura.player;

import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.concurrent.locks.LockSupport;

/**
 * OG69: Direct USB Exclusive output. While a stream is open AMP.C owns the DAC's audio interfaces; Android's mixer, resampler
 * and effects are not in the path. The claim is kept for a few seconds between streams so track changes do not bounce the DAC.
 */
final class UsbOut {
    private UsbOut() {
    }

    private static native int nSpeed(int fd);
    private static native long nStart(int fd, int ep, int fbEp, int maxPacket, int interval, int rate, int frameBytes);
    private static native int nWrite(long h, byte[] a, int off, int len);
    private static native void nPause(long h, boolean paused);
    private static native void nFlush(long h);
    private static native long nPlayed(long h);
    private static native long[] nStats(long h);
    private static native void nStop(long h);

    /** Why the last stream did not use USB exclusive output ("" when it did). */
    static volatile String reason = "";
    private static volatile long quietUntil;
    private static UsbDevice dev;
    private static UsbDeviceConnection con;
    private static UsbProfile profile;
    private static UsbInterface control, streaming;
    private static Stream live;
    private static int[] volUnit;
    private static float volMin, volMax;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable RELEASE = UsbOut::releaseNow;

    private static android.content.SharedPreferences prefs;

    private static synchronized android.content.SharedPreferences sp() {
        if (prefs == null) {
            prefs = Main.I != null ? Main.I.sp : Engine.I.c.getSharedPreferences("p", 0);   // the service can outlive the screen
        }
        return prefs;
    }

    private static final Runnable IDLE = () -> handBack("paused for a minute");
    private static boolean watching;

    /** Releases the DAC and leaves the player paused at its position; Play re-opens the stream. */
    static void handBack(String why) {
        synchronized (UsbOut.class) {
            if (con == null) {
                return;
            }
        }
        Engine e = Engine.I;
        if (e != null) {
            e.setPaused(true);
            e.reopen = true;
        }
        releaseNow();
        reason = why + "; press Play to continue";
    }

    private static void lost(String why) {
        MAIN.post(() -> handBack(why));
    }

    private static synchronized void watch(Context app) {
        if (watching) {
            return;
        }
        watching = true;
        android.content.IntentFilter f = new android.content.IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        f.addAction(Dac.ACTION_USB + ".AGAIN");
        app.registerReceiver(new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context c, android.content.Intent in) {
                String action = in.getAction();
                UsbManager um = (UsbManager) c.getSystemService(Context.USB_SERVICE);
                if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                    UsbDevice gone = in.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
                    boolean ours;
                    synchronized (UsbOut.class) {
                        ours = dev != null && gone != null && gone.getDeviceName().equals(dev.getDeviceName());
                    }
                    if (ours) {
                        handBack("DAC unplugged");
                    }
                } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                    UsbDevice d = um == null ? null : Dac.findAudioDevice(um);
                    if (enabled() && d != null && !um.hasPermission(d)) {
                        android.content.Intent it = new android.content.Intent(Dac.ACTION_USB + ".AGAIN").setPackage(c.getPackageName());
                        um.requestPermission(d, android.app.PendingIntent.getBroadcast(c, 1, it,
                                android.app.PendingIntent.FLAG_MUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
                    }
                } else {
                    reason = in.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                            ? "DAC is back; press Play to continue" : "USB permission was declined";
                }
            }
        }, f, Context.RECEIVER_NOT_EXPORTED);
    }

    static boolean enabled() {
        return sp().getBoolean("usbx", false);
    }

    /** True just after claiming or releasing: Android then reports the DAC as gone, which is not an unplug. */
    static boolean ignoreNoisy() {
        return SystemClock.elapsedRealtime() < quietUntil;
    }

    static synchronized boolean active() {
        return live != null;
    }

    static float volumeDb() {
        return sp().getFloat("usbx_db", -30f);
    }

    static synchronized void setVolumeDb(float db) {
        db = Math.max(-60f, Math.min(0f, db));
        sp().edit().putFloat("usbx_db", db).apply();
        applyHardwareVolume();
    }

    private static int volRequest(int request, boolean set, int channel, byte[] data) {
        return con.controlTransfer(set ? 0x21 : 0xA1, request, 0x0200 | channel, volUnit[0] << 8 | control.getId(), data, data.length, 500);
    }

    private static boolean readVolumeRange(int uac) {
        byte[] lo = new byte[2], hi = new byte[2];
        if (uac == 2) {
            byte[] r = new byte[8];     // first subrange of RANGE: count, min, max, res
            if (volRequest(0x02, false, volUnit[1], r) < 8) {
                return false;
            }
            lo = new byte[]{r[2], r[3]};
            hi = new byte[]{r[4], r[5]};
        } else if (volRequest(0x82, false, volUnit[1], lo) != 2 || volRequest(0x83, false, volUnit[1], hi) != 2) {
            return false;
        }
        volMin = db(lo);
        volMax = db(hi);
        return volMax > volMin;
    }

    private static float db(byte[] b) {
        return (short) ((b[0] & 0xFF) | b[1] << 8) / 256f;
    }

    private static boolean applyHardwareVolume() {
        if (con == null || volUnit == null) {
            return false;
        }
        float want = Math.max(volMin, Math.min(volMax, volumeDb()));
        int v = Math.round(want * 256f);
        boolean ok = true;
        for (int k = 1; k < volUnit.length; k++) {
            ok &= volRequest(0x01, true, volUnit[k], new byte[]{(byte) v, (byte) (v >> 8)}) == 2;
        }
        return ok;
    }

    private static UsbInterface setting(int iface, int alt) throws Exception {
        for (int i = 0; i < dev.getInterfaceCount(); i++) {
            UsbInterface x = dev.getInterface(i);
            if (x.getId() == iface && x.getAlternateSetting() == alt) {
                return x;
            }
        }
        throw new Exception("Android does not list interface " + iface + " setting " + alt);
    }

    private static void claim(Context c) throws Exception {
        UsbManager um = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        UsbDevice d = um == null ? null : Dac.findAudioDevice(um);
        if (con != null && d != null && d.getDeviceName().equals(dev.getDeviceName())) {
            return;
        }
        releaseNow();
        if (d == null) {
            throw new Exception("no USB DAC is connected");
        }
        if (!um.hasPermission(d)) {
            throw new Exception("USB permission is not granted (switch Direct USB Exclusive off and on again)");
        }
        UsbDeviceConnection open = um.openDevice(d);
        if (open == null) {
            throw new Exception("Android refused to open the DAC");
        }
        dev = d;
        con = open;
        profile = UsbProfile.parse(open.getRawDescriptors());
    }

    /** Opens a stream at exactly this rate, or throws with the reason. */
    static synchronized Stream open(Context c, int rate, int srcChannels, boolean bitPerfect) throws Exception {
        MAIN.removeCallbacks(RELEASE);
        if (!Nat.ok) {
            throw new Exception("native library not loaded");
        }
        if (live != null) {
            live.release();
            MAIN.removeCallbacks(RELEASE);
        }
        quietUntil = SystemClock.elapsedRealtime() + 2500;
        claim(c);
        UsbProfile.Alt a = profile.pick(rate, srcChannels);
        if (a == null) {
            throw new Exception("this DAC has no PCM output setting for " + rate + " Hz / " + srcChannels + " ch");
        }
        control = setting(a.control, 0);
        streaming = setting(a.iface, a.alt);
        if (!con.claimInterface(control, true) || !con.claimInterface(streaming, true)) {
            throw new Exception("Android did not release the DAC's audio interfaces");
        }
        con.setInterface(setting(a.iface, 0));
        byte[] hz = {(byte) rate, (byte) (rate >> 8), (byte) (rate >> 16), (byte) (rate >> 24)};
        String clockText;
        if (a.uac == 2) {
            int[] clk = profile.clock(a);
            if (clk == null) {
                throw new Exception("no clock source found for this output");
            }
            int id = clk[0];
            if (clk[1] >= 0) {
                byte[] pin = {1};
                con.controlTransfer(0x21, 0x01, 0x0100, clk[1] << 8 | a.control, pin, 1, 500);
            }
            int index = id << 8 | a.control;
            con.controlTransfer(0x21, 0x01, 0x0100, index, hz, 4, 1000);
            byte[] now = new byte[4];
            if (con.controlTransfer(0xA1, 0x01, 0x0100, index, now, 4, 1000) != 4 || !java.util.Arrays.equals(now, hz)) {
                throw new Exception("the DAC clock does not accept " + rate + " Hz");
            }
            byte[] valid = {1};
            for (int t = 0; t < 20; t++) {
                if (con.controlTransfer(0xA1, 0x01, 0x0200, index, valid, 1, 500) != 1 || valid[0] != 0) {
                    break;
                }
                Thread.sleep(10);
            }
            if (valid[0] == 0) {
                throw new Exception("the DAC clock reports not valid at " + rate + " Hz");
            }
            clockText = "clock source " + id + " confirmed";
            if (!con.setInterface(streaming)) {
                throw new Exception("the DAC refused the streaming setting");
            }
        } else {
            if (!con.setInterface(streaming)) {
                throw new Exception("the DAC refused the streaming setting");
            }
            int set = con.controlTransfer(0x22, 0x01, 0x0100, a.ep, hz, 3, 1000);
            clockText = set == 3 ? "UAC1 endpoint rate set" : "UAC1 fixed rate (set request not accepted)";
        }
        volUnit = profile.volume(a);
        if (volUnit != null && !readVolumeRange(a.uac)) {
            volUnit = null;
        }
        boolean hw = applyHardwareVolume();   // before any audio: never start at whatever level the DAC was left at
        int speed = nSpeed(con.getFileDescriptor());
        long h = nStart(con.getFileDescriptor(), a.ep, a.fbEp, a.maxPacket, a.interval, rate, a.channels * a.subslot);
        if (h == 0) {
            throw new Exception("the endpoint cannot carry " + rate + " Hz at " + a.bits + "-bit");
        }
        live = new Stream(h, a, rate, srcChannels, bitPerfect, hw);
        if (!bitPerfect) {
            live.fx = Sink.Oboe.processor(rate, srcChannels);
        }
        watch(c.getApplicationContext());
        live.describe = "UAC" + a.uac + " · " + dev.getProductName() + "\nInterface " + a.iface + " alt " + a.alt + " · endpoint 0x"
                + Integer.toHexString(a.ep) + " · " + new String[]{"no sync", "asynchronous", "adaptive", "synchronous"}[a.sync]
                + (a.fbEp != 0 ? " · feedback 0x" + Integer.toHexString(a.fbEp) : " · no feedback endpoint")
                + "\n" + rate + " Hz · " + a.bits + "-bit in " + a.subslot * 8 + "-bit slots · " + a.channels + " ch · "
                + (speed >= 3 ? "high" : "full") + " speed\n" + clockText + " · "
                + (hw ? "hardware volume" : bitPerfect ? "no hardware volume: FULL SCALE output" : "software volume (not bit-exact)");
        reason = "";
        return live;
    }

    static synchronized void releaseNow() {
        MAIN.removeCallbacks(RELEASE);
        if (live != null) {
            live.release();
            MAIN.removeCallbacks(RELEASE);
        }
        if (con == null) {
            return;
        }
        quietUntil = SystemClock.elapsedRealtime() + 2500;
        try {
            if (streaming != null) {
                con.setInterface(setting(streaming.getId(), 0));
                con.releaseInterface(streaming);
                UsbTone.reattach(con.getFileDescriptor(), streaming.getId());
            }
            if (control != null) {
                con.releaseInterface(control);
                UsbTone.reattach(con.getFileDescriptor(), control.getId());
            }
        } catch (Throwable ignored) {
            // unplugged
        }
        con.close();
        con = null;
        dev = null;
        streaming = control = null;
        volUnit = null;
    }

    static synchronized String status() {
        if (live == null) {
            return enabled() ? "Not streaming." + (reason.length() > 0 ? "\nAndroid output in use (NOT exclusive): " + reason : "")
                    : "Off. Audio uses Android's shared output.";
        }
        return "DIRECT USB EXCLUSIVE\n" + live.describe + "\n" + live.health();
    }

    static final class Stream extends Sink {
        private long h;
        private final UsbProfile.Alt a;
        private final int rate, src;
        private final boolean bitPerfect, hardware;
        private volatile float app = 1f;
        private volatile int epoch;
        String describe = "";
        private Sink.Oboe fx;

        private Stream(long h, UsbProfile.Alt a, int rate, int src, boolean bitPerfect, boolean hardware) {
            this.h = h;
            this.a = a;
            this.rate = rate;
            this.src = src;
            this.bitPerfect = bitPerfect;
            this.hardware = hardware;
        }

        /** Android encoding whose word size matches the DAC's slot, so Engine produces the words directly. */
        int encoding() {
            return fx != null ? 4 : a.subslot == 2 ? 2 : a.subslot == 3 ? 21 : 22;   // with DSP: float in, converted after the native chain
        }

        synchronized String health() {
            if (h == 0) {
                return "closed";
            }
            long[] s = nStats(h);
            return "Buffer " + s[0] * 1000 / rate + " ms · underruns " + s[1] + " · bad packets " + s[2]
                    + (s[3] > 0 ? String.format(java.util.Locale.US, " · feedback %.4f frames/packet", s[3] / 65536.0) : "")
                    + "\n" + (s[6] > 0 ? "VERIFY FAILED: " + s[6] + " blocks differ" : s[5] > 0
                    ? "USB PCM path verified: " + s[5] + " blocks identical (ring to USB packets)" : "Verification: not enough audio yet");
        }

        @Override
        void write(float[] f, int off, int n) {
            if (fx == null) {
                return;     // bit-perfect: Engine hands over integer words through writeBytes
            }
            float[] p = java.util.Arrays.copyOfRange(f, off, off + n);
            fx.process(p, n);
            int ss = a.subslot;
            byte[] out = new byte[n * ss];
            for (int i = 0; i < n; i++) {
                int v = (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, Math.round(p[i] * 2147483648.0)));
                for (int b = 0; b < ss; b++) {
                    out[i * ss + b] = (byte) (v >> (8 * (b + 4 - ss)));
                }
            }
            writeBytes(out, 0, out.length);
        }

        @Override
        void writeBytes(byte[] in, int off, int n) {
            int ss = a.subslot, frames = n / (ss * src);
            float gain = bitPerfect ? 1f : app * (hardware ? 1f : (float) Math.pow(10, volumeDb() / 20));
            byte[] out = in;
            if (src != a.channels || gain != 1f) {
                out = new byte[frames * ss * a.channels];
                for (int f = 0; f < frames; f++) {
                    for (int c = 0; c < a.channels && c < 2; c++) {
                        int from = off + (f * src + Math.min(c, src - 1)) * ss, to = (f * a.channels + c) * ss;
                        if (gain == 1f) {
                            System.arraycopy(in, from, out, to, ss);
                        } else {
                            int v = 0;
                            for (int b = 0; b < ss; b++) {
                                v |= (in[from + b] & 0xFF) << (8 * (b + 4 - ss));
                            }
                            v = (int) (v * (double) gain);
                            for (int b = 0; b < ss; b++) {
                                out[to + b] = (byte) (v >> (8 * (b + 4 - ss)));
                            }
                        }
                    }
                }
                off = 0;
                n = out.length;
            }
            int e = epoch;
            while (n > 0 && epoch == e) {
                int took;
                synchronized (this) {
                    if (h == 0 || epoch != e) {
                        return;
                    }
                    took = nWrite(h, out, off, n);
                }
                if (took < 0) {
                    lost("The USB DAC was disconnected or stopped answering");
                    return;
                }
                off += took;
                n -= took;
                if (n > 0) {
                    LockSupport.parkNanos(4000000L);
                }
            }
        }

        @Override
        synchronized void play() {
            if (h != 0) {
                nPause(h, false);
            }
            MAIN.removeCallbacks(IDLE);
        }

        @Override
        synchronized void pause() {
            if (h != 0) {
                nPause(h, true);
                MAIN.removeCallbacks(IDLE);
                MAIN.postDelayed(IDLE, 60000);      // give the DAC back to Android after a minute of pause
            }
        }

        @Override
        void flush() {
            epoch++;
            if (fx != null) {
                fx.flush();
            }
            synchronized (this) {
                if (h != 0) {
                    nFlush(h);
                }
            }
        }

        @Override
        void stop() {
            // queued audio plays out; see drained()
        }

        @Override
        void release() {
            epoch++;
            synchronized (this) {
                if (h == 0) {
                    return;
                }
                nStop(h);
                h = 0;
            }
            MAIN.removeCallbacks(IDLE);
            if (fx != null) {
                fx.release();
            }
            synchronized (UsbOut.class) {
                if (live == this) {
                    live = null;
                    MAIN.postDelayed(RELEASE, 4000);
                }
            }
        }

        @Override
        synchronized long head() {
            return h == 0 ? 0 : nPlayed(h);
        }

        @Override
        synchronized int underruns() {
            return h == 0 ? 0 : (int) nStats(h)[1];
        }

        @Override
        int bufferFrames() {
            return rate / 2;
        }

        @Override
        int rate() {
            return rate;
        }

        @Override
        void setVolume(float v) {
            app = v;
        }

        @Override
        synchronized boolean drained() {
            return h == 0 || nStats(h)[0] == 0;
        }

        @Override
        long drainBudgetMs() {
            return 800;
        }
    }
}
