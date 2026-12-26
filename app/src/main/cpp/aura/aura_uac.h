#pragma once
// First piece of the planned USB Audio Class driver: how many frames each isochronous packet carries. Pure arithmetic,
// NOT yet connected to any USB device or to the app's output.
#include <cstddef>
#include <cstdint>

namespace aura {
namespace uac {

// Feedback endpoint value -> frames per (micro)frame in Q16.16. Full speed sends 10.14 in 3 bytes, high speed 16.16 in 4.
inline uint32_t feedbackQ16(const uint8_t* p, size_t n) {
    if (n == 3) return ((uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16)) << 2;
    if (n == 4) return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
    return 0;
}

class PacketClock {
public:
    // packetsPerSecond: 1000 (full speed) or 8000 (high speed, every microframe)
    PacketClock(uint32_t rate, uint32_t packetsPerSecond)
        : rate_(rate), pps_(packetsPerSecond), nominal_((uint32_t)(((uint64_t)rate << 16) / packetsPerSecond)) {}

    // A DAC's feedback is used only within 1/16 of nominal; anything else is treated as noise and ignored.
    void feedback(uint32_t q16) {
        if (q16 > nominal_ - nominal_ / 16 && q16 < nominal_ + nominal_ / 16) fb_ = q16;
    }

    uint32_t next() {
        if (fb_) {
            frac_ += fb_;
            const uint32_t n = frac_ >> 16;
            frac_ &= 0xFFFF;
            return n;
        }
        acc_ += rate_;           // exact integer accumulation: no drift without feedback
        const uint32_t n = acc_ / pps_;
        acc_ %= pps_;
        return n;
    }

private:
    uint32_t rate_, pps_, nominal_, fb_ = 0, frac_ = 0, acc_ = 0;
};

}  // namespace uac
}  // namespace aura
