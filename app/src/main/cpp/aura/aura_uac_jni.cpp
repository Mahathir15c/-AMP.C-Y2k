// EXPERIMENTAL: plays a quiet 1 kHz tone to a USB Audio Class DAC with isochronous URBs on the usbfs descriptor Android gave us.
// Not connected to normal playback. No feedback endpoint handling yet (a few seconds of drift are inaudible).
#include <jni.h>
#include <linux/usbdevice_fs.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <cerrno>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <vector>
#include "aura_uac.h"

#ifndef USBDEVFS_GET_SPEED
#define USBDEVFS_GET_SPEED _IO('U', 31)
#endif

namespace {
constexpr int URBS = 8, PACKETS = 8;

struct Xfer {
    usbdevfs_urb* urb = nullptr;
    std::vector<unsigned char> data;
    bool busy = false;
};

void report(char* out, size_t n, const char* what) { std::snprintf(out, n, "%s: %s", what, std::strerror(errno)); }
}  // namespace

extern "C" JNIEXPORT jstring JNICALL Java_com_aura_player_UsbTone_nativeTone(JNIEnv* env, jclass, jint fd, jint ep, jint maxPacket,
        jint interval, jint rate, jint channels, jint subslot, jint seconds) {
    char msg[200] = "";
    const int speed = ioctl(fd, USBDEVFS_GET_SPEED);          // 2 = full, 3 = high, 5+ = super
    if (speed < 0) return env->NewStringUTF("cannot read the USB speed; not sending anything");
    if (interval < 1 || interval > 4 || channels < 1 || channels > 8 || subslot < 2 || subslot > 4)
        return env->NewStringUTF("unsupported endpoint or format; not sending anything");
    const uint32_t pps = (speed >= 3 ? 8000u : 1000u) >> (interval - 1);
    const size_t frameBytes = (size_t)channels * subslot;
    const size_t limit = (size_t)(maxPacket & 0x7ff) * (1 + ((maxPacket >> 11) & 3));
    if (((size_t)rate / pps + 1) * frameBytes > limit) return env->NewStringUTF("packet too large for this endpoint; not sending anything");

    aura::uac::PacketClock clock((uint32_t)rate, pps);
    const uint64_t total = (uint64_t)rate * seconds, fade = rate / 20;
    uint64_t made = 0;
    const double step = 2.0 * 3.14159265358979323846 * 1000.0 / rate, amp = 0.0158;   // about -36 dBFS

    std::vector<Xfer> x(URBS);
    auto fill = [&](Xfer& t) {
        t.data.clear();
        for (int p = 0; p < PACKETS; p++) {
            const uint32_t frames = clock.next();
            for (uint32_t f = 0; f < frames; f++, made++) {
                double g = made >= total ? 0.0 : amp;
                if (made < fade) g *= (double)made / fade;
                else if (made < total && total - made < fade) g *= (double)(total - made) / fade;
                const int32_t v = (int32_t)(std::sin(step * (double)made) * g * 2147483647.0);
                for (int c = 0; c < channels; c++)
                    for (int b = 4 - subslot; b < 4; b++) t.data.push_back((unsigned char)((uint32_t)v >> (8 * b)));
            }
            t.urb->iso_frame_desc[p].length = (unsigned)(frames * frameBytes);
            t.urb->iso_frame_desc[p].actual_length = 0;
            t.urb->iso_frame_desc[p].status = 0;
        }
        t.urb->buffer = t.data.data();
        t.urb->buffer_length = (int)t.data.size();
    };

    int inFlight = 0, badPackets = 0;
    bool failed = false;
    auto submit = [&](Xfer& t) {
        fill(t);
        if (ioctl(fd, USBDEVFS_SUBMITURB, t.urb) != 0) { report(msg, sizeof msg, "sending to the DAC failed"); failed = true; return; }
        t.busy = true;
        inFlight++;
    };
    for (auto& t : x) {
        t.urb = (usbdevfs_urb*)std::calloc(1, sizeof(usbdevfs_urb) + PACKETS * sizeof(usbdevfs_iso_packet_desc));
        if (!t.urb) { failed = true; std::snprintf(msg, sizeof msg, "out of memory"); break; }
        t.data.reserve(PACKETS * limit);
        t.urb->type = USBDEVFS_URB_TYPE_ISO;
        t.urb->endpoint = (unsigned char)ep;
        t.urb->flags = USBDEVFS_URB_ISO_ASAP;
        t.urb->number_of_packets = PACKETS;
        t.urb->usercontext = &t;
    }
    for (auto& t : x) if (!failed) submit(t);

    while (inFlight > 0 && !failed) {
        pollfd pf{fd, POLLOUT, 0};
        const int r = poll(&pf, 1, 1000);
        if (r <= 0) { std::snprintf(msg, sizeof msg, "the DAC stopped answering"); failed = true; break; }
        usbdevfs_urb* done = nullptr;
        if (ioctl(fd, USBDEVFS_REAPURBNDELAY, &done) != 0) {
            if (errno == EAGAIN && !(pf.revents & (POLLERR | POLLHUP))) continue;
            report(msg, sizeof msg, "USB error (unplugged?)");
            failed = true;
            break;
        }
        Xfer& t = *(Xfer*)done->usercontext;
        t.busy = false;
        inFlight--;
        for (int p = 0; p < PACKETS; p++) if (done->iso_frame_desc[p].status != 0) badPackets++;
        if (made < total) submit(t);
    }

    // The kernel may still own buffers: cancel and collect every one before freeing.
    for (auto& t : x) if (t.busy) ioctl(fd, USBDEVFS_DISCARDURB, t.urb);
    while (inFlight > 0) {
        usbdevfs_urb* done = nullptr;
        if (ioctl(fd, USBDEVFS_REAPURBNDELAY, &done) == 0) { inFlight--; continue; }
        pollfd pf{fd, POLLOUT, 0};
        if (errno != EAGAIN || poll(&pf, 1, 1000) <= 0) break;
    }
    if (inFlight == 0) for (auto& t : x) std::free(t.urb);   // otherwise leak rather than free memory the kernel holds
    else for (auto& t : x) new std::vector<unsigned char>(std::move(t.data));

    if (!failed) std::snprintf(msg, sizeof msg, "sent %llu frames at %d Hz, %d-bit slots, %d bad packets (%s speed). Did you hear a quiet tone?",
                               (unsigned long long)made, rate, subslot * 8, badPackets, speed >= 3 ? "high" : "full");
    return env->NewStringUTF(msg);
}

// Hand the interface back to the kernel's audio driver after the test.
extern "C" JNIEXPORT void JNICALL Java_com_aura_player_UsbTone_nativeReattach(JNIEnv*, jclass, jint fd, jint iface) {
    usbdevfs_ioctl c{};
    c.ifno = iface;
    c.ioctl_code = USBDEVFS_CONNECT;
    ioctl(fd, USBDEVFS_IOCTL, &c);
}
