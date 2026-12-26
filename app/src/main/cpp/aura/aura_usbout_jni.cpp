// OG69: continuous isochronous PCM output to a USB Audio Class DAC over the usbfs descriptor Android handed us.
#include <jni.h>
#include <linux/usbdevice_fs.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <atomic>
#include <cerrno>
#include <cstdlib>
#include <thread>
#include <vector>
#include "aura_uac.h"
#include "aura_usb_core.h"

#ifndef USBDEVFS_GET_SPEED
#define USBDEVFS_GET_SPEED _IO('U', 31)
#endif

namespace {
using aura::uac::PcmRing;
constexpr int URBS = 16;

struct Xfer {
    usbdevfs_urb* urb = nullptr;
    std::vector<uint8_t> data;
    uint32_t real = 0;
    bool busy = false;
};

struct Stream {
    int fd, ep, fbEp, packets, shift;
    size_t frameBytes, limit;
    uint32_t rate, pps;
    PcmRing ring;
    std::thread th;
    std::atomic<bool> quit{false}, dead{false}, paused{true};
    std::atomic<uint64_t> played{0};
    std::atomic<uint32_t> underruns{0}, bad{0}, fbValue{0};

    Stream(int fd_, int ep_, int fbEp_, int packets_, int shift_, size_t fb, size_t lim, uint32_t r, uint32_t p)
        : fd(fd_), ep(ep_), fbEp(fbEp_), packets(packets_), shift(shift_), frameBytes(fb), limit(lim), rate(r), pps(p),
          ring(fb, r / 2) {}

    void run() {
        setpriority(PRIO_PROCESS, 0, -16);
        aura::uac::PacketClock clock(rate, pps);
        std::vector<Xfer> x(URBS + 1);   // the last one reads the feedback endpoint
        int inFlight = 0;
        bool starving = false;
        auto make = [&](Xfer& t, int n, int endpoint, size_t bytes) {
            t.urb = (usbdevfs_urb*)std::calloc(1, sizeof(usbdevfs_urb) + n * sizeof(usbdevfs_iso_packet_desc));
            if (!t.urb) { dead = true; return; }
            t.data.assign(bytes, 0);
            t.urb->type = USBDEVFS_URB_TYPE_ISO;
            t.urb->endpoint = (unsigned char)endpoint;
            t.urb->flags = USBDEVFS_URB_ISO_ASAP;
            t.urb->number_of_packets = n;
            t.urb->buffer = t.data.data();
            t.urb->usercontext = &t;
        };
        auto send = [&](Xfer& t) {
            if (ioctl(fd, USBDEVFS_SUBMITURB, t.urb) != 0) { dead = true; return; }
            t.busy = true;
            inFlight++;
        };
        auto audio = [&](Xfer& t) {
            size_t off = 0;
            t.real = 0;
            for (int p = 0; p < packets; p++) {
                size_t frames = clock.next();
                if (frames * frameBytes > limit) frames = limit / frameBytes;
                size_t got = 0;
                if (paused) std::memset(t.data.data() + off, 0, frames * frameBytes);
                else {
                    got = ring.read(t.data.data() + off, frames);
                    if (got < frames && !starving) underruns++;
                    starving = got < frames;
                }
                t.real += (uint32_t)got;
                t.urb->iso_frame_desc[p] = {(unsigned)(frames * frameBytes), 0, 0};
                off += frames * frameBytes;
            }
            t.urb->buffer_length = (int)off;
            send(t);
        };
        Xfer& f = x[URBS];
        auto feedback = [&] {
            f.urb->iso_frame_desc[0] = {4, 0, 0};
            f.urb->buffer_length = 4;
            send(f);
        };
        for (int i = 0; i < URBS; i++) make(x[i], packets, ep, (size_t)packets * limit);
        if (fbEp) make(f, 1, fbEp, 4);
        if (!dead && fbEp) feedback();
        for (int i = 0; i < URBS && !dead; i++) audio(x[i]);

        while (!quit && !dead) {
            pollfd pf{fd, POLLOUT, 0};
            if (poll(&pf, 1, 1000) <= 0) { dead = true; break; }
            usbdevfs_urb* done = nullptr;
            if (ioctl(fd, USBDEVFS_REAPURBNDELAY, &done) != 0) {
                if (errno == EAGAIN && !(pf.revents & (POLLERR | POLLHUP))) continue;
                dead = true;
                break;
            }
            Xfer& t = *(Xfer*)done->usercontext;
            t.busy = false;
            inFlight--;
            if (&t == &f) {
                const uint32_t q = aura::uac::feedbackQ16(t.data.data(), done->iso_frame_desc[0].actual_length);
                if (q && done->iso_frame_desc[0].status == 0) {
                    const uint32_t perPacket = q << shift;   // feedback is per (micro)frame
                    clock.feedback(perPacket);
                    fbValue = perPacket;
                }
                feedback();
            } else {
                for (int p = 0; p < packets; p++) if (done->iso_frame_desc[p].status != 0) bad++;
                played += t.real;
                audio(t);
            }
        }
        for (auto& t : x) if (t.busy) ioctl(fd, USBDEVFS_DISCARDURB, t.urb);
        while (inFlight > 0) {
            usbdevfs_urb* done = nullptr;
            if (ioctl(fd, USBDEVFS_REAPURBNDELAY, &done) == 0) { inFlight--; continue; }
            pollfd pf{fd, POLLOUT, 0};
            if (errno != EAGAIN || poll(&pf, 1, 500) <= 0) break;
        }
        if (inFlight == 0) for (auto& t : x) std::free(t.urb);
        else for (auto& t : x) new std::vector<uint8_t>(std::move(t.data));   // kernel may still own it: leak, do not free
    }
};

Stream* S(jlong h) { return reinterpret_cast<Stream*>(h); }
}  // namespace

#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_aura_player_UsbOut_##name

JNI(jint, nSpeed)(JNIEnv*, jclass, jint fd) { return ioctl(fd, USBDEVFS_GET_SPEED); }

JNI(jlong, nStart)(JNIEnv*, jclass, jint fd, jint ep, jint fbEp, jint maxPacket, jint interval, jint rate, jint frameBytes) {
    const int speed = ioctl(fd, USBDEVFS_GET_SPEED);
    if (speed < 0 || interval < 1 || interval > 4 || frameBytes < 2 || rate < 8000) return 0;
    const uint32_t pps = (speed >= 3 ? 8000u : 1000u) >> (interval - 1);
    const size_t limit = (size_t)(maxPacket & 0x7ff) * (1 + ((maxPacket >> 11) & 3));
    if (pps == 0 || ((size_t)rate / pps + 1) * frameBytes > limit) return 0;
    int packets = (int)(pps / 500);   // about 2 ms per URB, 32 ms queued
    if (packets < 2) packets = 2;
    Stream* s = new Stream(fd, ep, fbEp, packets, interval - 1, (size_t)frameBytes, limit, (uint32_t)rate, pps);
    s->th = std::thread([s] { s->run(); });
    return reinterpret_cast<jlong>(s);
}
JNI(jint, nWrite)(JNIEnv* e, jclass, jlong h, jbyteArray a, jint off, jint len) {
    if (S(h)->dead) return -1;
    if (off < 0 || len < 0 || off + len > e->GetArrayLength(a)) return -1;
    jbyte* p = e->GetByteArrayElements(a, nullptr);
    if (!p) return -1;
    const size_t n = S(h)->ring.write((const uint8_t*)p + off, (size_t)len);
    e->ReleaseByteArrayElements(a, p, JNI_ABORT);
    return (jint)n;
}
JNI(void, nPause)(JNIEnv*, jclass, jlong h, jboolean p) { S(h)->paused = p; }
JNI(void, nFlush)(JNIEnv*, jclass, jlong h) { S(h)->played += S(h)->ring.flush(); }
JNI(jlong, nPlayed)(JNIEnv*, jclass, jlong h) { return (jlong)S(h)->played.load(); }
// {buffered frames, underruns, bad packets, feedback Q16, dead, verified blocks, mismatched blocks}
JNI(jlongArray, nStats)(JNIEnv* e, jclass, jlong h) {
    Stream* s = S(h);
    const jlong v[7] = {(jlong)s->ring.bufferedFrames(), s->underruns.load(), s->bad.load(), s->fbValue.load(), s->dead ? 1 : 0,
                        (jlong)s->ring.checks(), (jlong)s->ring.fails()};
    jlongArray r = e->NewLongArray(7);
    if (r) e->SetLongArrayRegion(r, 0, 7, v);
    return r;
}
JNI(void, nStop)(JNIEnv*, jclass, jlong h) {
    S(h)->quit = true;
    if (S(h)->th.joinable()) S(h)->th.join();
    delete S(h);
}
