#pragma once
// OG69: ring buffer between the decoder and the USB thread, with a running FNV-1a check that the bytes placed into
// USB packets are exactly the bytes the decoder side wrote. Software check only: it says nothing about the wire or the DAC.
#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <vector>

namespace aura {
namespace uac {

class PcmRing {
public:
    static constexpr size_t BLOCK = 4096, MARKS = 1024;

    PcmRing(size_t frameBytes, size_t frames)
        : fb_(frameBytes), buf_(std::min(frameBytes * frames, BLOCK * (MARKS - 2))) {
        buf_.resize(buf_.size() - buf_.size() % fb_);
    }

    size_t write(const uint8_t* p, size_t n) {
        std::lock_guard<std::mutex> l(m_);
        n = std::min(n, buf_.size() - fill_);
        for (size_t i = 0; i < n; i++) {
            buf_[(rd_ + fill_ + i) % buf_.size()] = p[i];
            hin_ = (hin_ ^ p[i]) * PRIME;
            if (++in_ % BLOCK == 0) mark_[(in_ / BLOCK) % MARKS] = hin_;
        }
        fill_ += n;
        return n;
    }

    // Fills dst with up to `frames` whole frames, the rest with silence; returns the number of real frames.
    size_t read(uint8_t* dst, size_t frames) {
        std::lock_guard<std::mutex> l(m_);
        const size_t got = std::min(frames, fill_ / fb_), n = got * fb_;
        for (size_t i = 0; i < n; i++) {
            dst[i] = buf_[(rd_ + i) % buf_.size()];
            hout_ = (hout_ ^ dst[i]) * PRIME;
            if (++out_ % BLOCK == 0) {
                checks_++;
                if (hout_ != mark_[(out_ / BLOCK) % MARKS]) fails_++;
            }
        }
        std::memset(dst + n, 0, frames * fb_ - n);
        rd_ = (rd_ + n) % buf_.size();
        fill_ -= n;
        return got;
    }

    // Drops queued audio (seek / track change); returns the frames dropped.
    size_t flush() {
        std::lock_guard<std::mutex> l(m_);
        const size_t dropped = fill_ / fb_;
        rd_ = fill_ = 0;
        in_ = out_ = 0;
        hin_ = hout_ = SEED;
        return dropped;
    }

    size_t bufferedFrames() { std::lock_guard<std::mutex> l(m_); return fill_ / fb_; }
    uint64_t checks() { std::lock_guard<std::mutex> l(m_); return checks_; }
    uint64_t fails() { std::lock_guard<std::mutex> l(m_); return fails_; }

private:
    static constexpr uint64_t SEED = 1469598103934665603ULL, PRIME = 1099511628211ULL;
    std::mutex m_;
    size_t fb_;
    std::vector<uint8_t> buf_;
    size_t rd_ = 0, fill_ = 0;
    uint64_t in_ = 0, out_ = 0, hin_ = SEED, hout_ = SEED, checks_ = 0, fails_ = 0;
    uint64_t mark_[MARKS] = {};
};

}  // namespace uac
}  // namespace aura
