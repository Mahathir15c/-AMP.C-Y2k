package com.aura.player;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbInterface;

/** EXPERIMENTAL first stage of Aura's own USB Audio Class output: a quiet 3 s test tone. Normal playback does not use it. */
final class UsbTone {
    private UsbTone() {
    }

    private static native String nativeTone(int fd, int ep, int maxPacket, int interval, int rate, int channels, int subslot, int seconds);

    private static native void nativeReattach(int fd, int iface);

    static void reattach(int fd, int iface) {
        nativeReattach(fd, iface);
    }

    /** One playable setting of an AudioStreaming interface, read from the raw descriptors. */
    static final class Alt {
        int iface, alt, ep, maxPacket, interval, channels, subslot, bits, uac = 1, clock = -1, control;
        boolean has48k, pcm;
    }

    private static int u8(byte[] b, int i) {
        return b[i] & 0xFF;
    }

    /** First stereo PCM isochronous OUT setting that can run at 48 kHz (UAC2 rates are asked from the clock later); else null. */
    static Alt pick(byte[] d) {
        int cls = 0, sub = 0, iface = 0, alt = 0, control = 0, uac = 1, clock = -1;
        Alt cur = null;
        java.util.List<Alt> all = new java.util.ArrayList<>();
        for (int i = 0; i + 2 <= d.length; ) {
            int len = u8(d, i), type = u8(d, i + 1);
            if (len < 2 || i + len > d.length) {
                break;
            }
            if (type == 4 && len >= 9) {                               // interface
                iface = u8(d, i + 2);
                alt = u8(d, i + 3);
                cls = u8(d, i + 5);
                sub = u8(d, i + 6);
                cur = null;
                if (cls == 1 && sub == 1) {
                    control = iface;
                    uac = u8(d, i + 7) == 0x20 ? 2 : 1;
                } else if (cls == 1 && sub == 2 && alt > 0) {
                    cur = new Alt();
                    cur.iface = iface;
                    cur.alt = alt;
                    all.add(cur);
                }
            } else if (type == 0x24 && cls == 1 && sub == 1 && len >= 8 && u8(d, i + 2) == 0x0A && clock < 0) {
                clock = u8(d, i + 3);                                  // UAC2 clock source
            } else if (type == 0x24 && cur != null && len >= 3) {
                int st = u8(d, i + 2);
                if (st == 1 && uac == 1 && len >= 7) {
                    cur.pcm = u8(d, i + 5) == 1 && u8(d, i + 6) == 0;
                } else if (st == 1 && uac == 2 && len >= 16) {
                    cur.pcm = (u8(d, i + 6) & 1) != 0;
                    cur.channels = u8(d, i + 10);
                } else if (st == 2 && uac == 2 && len >= 6 && u8(d, i + 3) == 1) {
                    cur.subslot = u8(d, i + 4);
                    cur.bits = u8(d, i + 5);
                    cur.has48k = true;
                } else if (st == 2 && uac == 1 && len >= 8 && u8(d, i + 3) == 1) {
                    cur.channels = u8(d, i + 4);
                    cur.subslot = u8(d, i + 5);
                    cur.bits = u8(d, i + 6);
                    int n = u8(d, i + 7);
                    if (n == 0 && len >= 14) {                         // continuous range
                        cur.has48k = rate(d, i + 8) <= 48000 && rate(d, i + 11) >= 48000;
                    }
                    for (int k = 0; k < n && 8 + 3 * k + 3 <= len; k++) {
                        cur.has48k |= rate(d, i + 8 + 3 * k) == 48000;
                    }
                }
            } else if (type == 5 && cur != null && len >= 7) {         // endpoint
                int address = u8(d, i + 2), attributes = u8(d, i + 3);
                if ((attributes & 3) == 1 && (address & 0x80) == 0) {
                    cur.ep = address;
                    cur.maxPacket = u8(d, i + 4) | u8(d, i + 5) << 8;
                    cur.interval = u8(d, i + 6);
                }
            }
            i += len;
        }
        for (Alt a : all) {
            a.uac = uac;
            a.clock = clock;
            a.control = control;
            if (a.pcm && a.has48k && a.ep != 0 && a.channels == 2 && a.subslot >= 2 && a.subslot <= 4) {
                return a;
            }
        }
        return null;
    }

    private static int rate(byte[] d, int i) {
        return u8(d, i) | u8(d, i + 1) << 8 | u8(d, i + 2) << 16;
    }

    /** Blocking (about 3 s): call off the main thread, with USB permission already granted. */
    static String run(UsbDevice dev, UsbDeviceConnection con) {
        Alt a = pick(con.getRawDescriptors());
        if (a == null) {
            return "No stereo 48 kHz PCM output found in this DAC's descriptors. Copy the DAC report and send it.";
        }
        UsbInterface setting = null, control = null;
        for (int i = 0; i < dev.getInterfaceCount(); i++) {
            UsbInterface x = dev.getInterface(i);
            if (x.getId() == a.iface && x.getAlternateSetting() == a.alt) {
                setting = x;
            }
            if (x.getId() == a.control && x.getInterfaceClass() == UsbConstants.USB_CLASS_AUDIO) {
                control = x;
            }
        }
        if (setting == null || control == null) {
            return "Android does not list the DAC's audio interfaces.";
        }
        System.loadLibrary("aura_native");
        boolean haveControl = false, haveStream = false;
        try {
            haveControl = con.claimInterface(control, true);
            haveStream = con.claimInterface(setting, true);
            if (!haveControl || !haveStream) {
                return "Android did not release the DAC's audio interface.";
            }
            byte[] hz = {(byte) 0x80, (byte) 0xBB, 0, 0};              // 48000, little endian
            if (!con.setInterface(setting)) {
                return "The DAC refused the streaming setting.";
            }
            if (a.uac == 2) {
                int index = a.clock << 8 | a.control;
                int set = con.controlTransfer(0x21, 0x01, 0x0100, index, hz, 4, 1000);
                byte[] now = new byte[4];
                int got = con.controlTransfer(0xA1, 0x01, 0x0100, index, now, 4, 1000);
                if (got != 4 || !java.util.Arrays.equals(now, hz)) {
                    return "The DAC clock did not confirm 48 kHz (set " + set + ", read " + got + "). Nothing was played.";
                }
            } else {
                con.controlTransfer(0x22, 0x01, 0x0100, a.ep, hz, 3, 1000);   // fixed-rate DACs may refuse this
            }
            return "UAC" + a.uac + ", " + a.bits + "-bit: "
                    + nativeTone(con.getFileDescriptor(), a.ep, a.maxPacket, a.interval, 48000, a.channels, a.subslot, 3);
        } finally {
            if (haveStream) {
                for (int i = 0; i < dev.getInterfaceCount(); i++) {
                    UsbInterface x = dev.getInterface(i);
                    if (x.getId() == a.iface && x.getAlternateSetting() == 0) {
                        con.setInterface(x);                             // stop the stream
                    }
                }
                con.releaseInterface(setting);
                nativeReattach(con.getFileDescriptor(), a.iface);
            }
            if (haveControl) {
                con.releaseInterface(control);
                nativeReattach(con.getFileDescriptor(), a.control);
            }
        }
    }
}
