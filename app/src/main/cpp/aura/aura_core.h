// AuraPlayer native core: lock-free PCM ring, 16-band parametric EQ + soft limiter, render path.
// No Android or Oboe dependency, so it can be unit-tested on a desktop (see tools/native-tests).
#pragma once
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <thread>
#include <vector>

namespace aura {

enum Fmt { F32 = 0, I16 = 1, I24 = 2, I32 = 3 };

inline int bytesPerSample(int fmt) { return fmt == F32 ? 4 : fmt == I16 ? 2 : fmt == I24 ? 3 : 4; }

// ------------------------------------------------------------------------------------------------
// Single-producer / single-consumer ring of whole frames. Positions are monotonic 64-bit frame counts.
// The producer is the Java decode thread (via JNI), the consumer is the audio callback.
// ------------------------------------------------------------------------------------------------
class ByteRing {
public:
    void init(size_t minFrames, size_t frameBytes) {
        size_t cap = 256;
        while (cap < minFrames) cap <<= 1;
        cap_ = cap;
        fb_ = frameBytes;
        buf_.assign(cap_ * fb_, 0);
        rd_.store(0);
        wr_.store(0);
    }
    size_t capacityFrames() const { return cap_; }
    size_t frameBytes() const { return fb_; }
    uint64_t rdPos() const { return rd_.load(std::memory_order_acquire); }
    uint64_t wrPos() const { return wr_.load(std::memory_order_acquire); }
    size_t availRead() const { return (size_t)(wrPos() - rdPos()); }
    size_t availWrite() const { return cap_ - availRead(); }

    // producer
    size_t write(const uint8_t* src, size_t frames) {
        size_t n = std::min(frames, availWrite());
        uint64_t w = wr_.load(std::memory_order_relaxed);
        size_t first = std::min(n, cap_ - (size_t)(w & (cap_ - 1)));
        std::memcpy(&buf_[(size_t)(w & (cap_ - 1)) * fb_], src, first * fb_);
        if (n > first) std::memcpy(&buf_[0], src + first * fb_, (n - first) * fb_);
        wr_.store(w + n, std::memory_order_release);
        return n;
    }
    // consumer
    size_t read(uint8_t* dst, size_t frames) {
        size_t n = std::min(frames, availRead());
        uint64_t r = rd_.load(std::memory_order_relaxed);
        size_t first = std::min(n, cap_ - (size_t)(r & (cap_ - 1)));
        std::memcpy(dst, &buf_[(size_t)(r & (cap_ - 1)) * fb_], first * fb_);
        if (n > first) std::memcpy(dst + first * fb_, &buf_[0], (n - first) * fb_);
        rd_.store(r + n, std::memory_order_release);
        return n;
    }
    // consumer: drop everything older than position t (never beyond what was written)
    void skipTo(uint64_t t) {
        uint64_t r = rd_.load(std::memory_order_relaxed);
        uint64_t w = wr_.load(std::memory_order_acquire);
        if (t > w) t = w;
        if (t > r) rd_.store(t, std::memory_order_release);
    }

private:
    std::vector<uint8_t> buf_;
    size_t cap_ = 0, fb_ = 0;
    std::atomic<uint64_t> rd_{0}, wr_{0};
};

// ------------------------------------------------------------------------------------------------
// Parametric EQ: up to 32 RBJ biquads (0 peaking, 1 low shelf, 2 high shelf, 3 low-pass, 4 high-pass, 5 notch, 6 all-pass) + tanh soft limiter.
// Coefficients follow the Java Px class (AuraPlayer 6.5+) exactly; the arithmetic runs in double.
// ------------------------------------------------------------------------------------------------
class Peq {
public:
    static constexpr int MAXB = 32;
    static constexpr int MAXCH = 2;

    // Writer side (any non-audio thread).
    void set(int n, const int* ty, const float* fr, const float* gn, const float* qq,
             float preLinear, bool on, bool lim, bool reset, int rate) {
        Params p;
        p.on = on;
        p.lim = lim;
        p.reset = reset;
        n = std::max(0, std::min(MAXB, n));
        p.n = 0;
        p.pre = (on && n > 0) ? (double)preLinear : 1.0;
        for (int i = 0; i < n; i++) {
            double f = fr[i];
            if (!(f < 0.45 * (double)rate)) continue;  // above 0.45 * fs: band bypassed (same rule as Java)
            double q = qq[i];
            if (q <= 0.01) q = 0.70710677;
            coefs(ty[i], (double)rate, f, (double)gn[i], q, p.c[p.n]);
            p.n++;
        }
        lock();
        pending_ = p;
        gen_.fetch_add(1, std::memory_order_release);
        unlock();
    }

    // Audio thread: pick up new parameters (never blocks).
    void refresh() {
        uint32_t g = gen_.load(std::memory_order_acquire);
        if (g == seen_) return;
        if (!tryLock()) return;  // writer is busy: keep the old parameters for this block
        cur_ = pending_;
        seen_ = gen_.load(std::memory_order_relaxed);
        unlock();
        if (cur_.reset) std::memset(z_, 0, sizeof(z_));
    }

    void resetState() { std::memset(z_, 0, sizeof(z_)); }
    // 10.9 test hook (recovery self-test): fills the filter memory with v (NaN / a huge value) so the guard has something real to catch.
    void poison(double v) { for (auto& a : z_) for (auto& b : a) for (double& x : b) x = v; }

    bool active() const { return cur_.on || cur_.lim; }

    // In-place on interleaved float frames (ch = 1 or 2).
    void process(float* d, int frames, int ch) {
        if (!(cur_.on || cur_.lim) || ch < 1 || ch > MAXCH) return;
        const int nb = cur_.on ? cur_.n : 0;
        const double pre = nb ? cur_.pre : 1.0;
        const bool lim = cur_.lim;
        for (int i = 0; i < frames; i++) {
            for (int c = 0; c < ch; c++) {
                double x = (double)d[i * ch + c] * pre;
                for (int b = 0; b < nb; b++) {
                    const double* k = cur_.c[b];
                    double* z = z_[b][c];
                    double y = k[0] * x + z[0];
                    z[0] = k[1] * x - k[3] * y + z[1];
                    z[1] = k[2] * x - k[4] * y;
                    x = y;
                }
                float o = (float)x;
                if (lim) o = soft(o);
                d[i * ch + c] = o;
            }
        }
        // flush denormals out of the filter state (cheap, once per block)
        for (int b = 0; b < nb; b++)
            for (int c = 0; c < ch; c++)
                for (int s = 0; s < 2; s++)
                    if (std::fabs(z_[b][c][s]) < 1e-30) z_[b][c][s] = 0.0;
    }

    static float soft(float f) {
        float a = std::fabs(f);
        if (a <= 0.9f) return f;
        float t = std::tanh((a - 0.9f) / 0.1f) * 0.1f + 0.9f;
        return f < 0.0f ? -t : t;
    }

    // out = {b0, b1, b2, a1, a2} (normalised by a0), RBJ cookbook.
    static void coefs(int type, double fs, double fc, double gainDb, double q, double out[5]) {
        double A = std::pow(10.0, gainDb / 40.0);
        double w = 6.283185307179586 * fc / fs;
        double cs = std::cos(w);
        double al = std::sin(w) / (2.0 * q);
        double K[6];
        if (type == 0) {  // peaking
            double a4 = al * A, a5 = al / A;
            K[0] = 1.0 + a4; K[1] = -2.0 * cs; K[2] = 1.0 - a4;
            K[3] = 1.0 + a5; K[4] = -2.0 * cs; K[5] = 1.0 - a5;
        } else if (type == 1) {  // low shelf
            double s = 2.0 * std::sqrt(A) * al;
            double p = A + 1.0, m = A - 1.0, mc = m * cs, pc = p * cs;
            K[0] = A * ((p - mc) + s);
            K[1] = (m - pc) * A * 2.0;
            K[2] = A * ((p - mc) - s);
            K[3] = p + mc + s;
            K[4] = (m + pc) * -2.0;
            K[5] = (p + mc) - s;
        } else if (type == 3) {  // low-pass (gain ignored)
            K[0] = (1.0 - cs) * 0.5; K[1] = 1.0 - cs; K[2] = K[0];
            K[3] = 1.0 + al; K[4] = -2.0 * cs; K[5] = 1.0 - al;
        } else if (type == 4) {  // high-pass (gain ignored)
            K[0] = (1.0 + cs) * 0.5; K[1] = -(1.0 + cs); K[2] = K[0];
            K[3] = 1.0 + al; K[4] = -2.0 * cs; K[5] = 1.0 - al;
        } else if (type == 5) {  // notch (gain ignored)
            K[0] = 1.0; K[1] = -2.0 * cs; K[2] = 1.0;
            K[3] = 1.0 + al; K[4] = -2.0 * cs; K[5] = 1.0 - al;
        } else if (type == 6) {  // all-pass (gain ignored): unity magnitude, phase only
            K[0] = 1.0 - al; K[1] = -2.0 * cs; K[2] = 1.0 + al;
            K[3] = 1.0 + al; K[4] = -2.0 * cs; K[5] = 1.0 - al;
        } else {  // high shelf
            double s = 2.0 * std::sqrt(A) * al;
            double p = A + 1.0, m = A - 1.0, mc = m * cs, pc = p * cs;
            K[0] = A * (p + mc + s);
            K[1] = (m + pc) * A * -2.0;
            K[2] = A * ((p + mc) - s);
            K[3] = (p - mc) + s;
            K[4] = (m - pc) * 2.0;
            K[5] = (p - mc) - s;
        }
        out[0] = K[0] / K[3]; out[1] = K[1] / K[3]; out[2] = K[2] / K[3];
        out[3] = K[4] / K[3]; out[4] = K[5] / K[3];
    }

private:
    struct Params {
        int n = 0;
        double c[MAXB][5];
        double pre = 1.0;
        bool on = false, lim = false, reset = false;
    };
    void lock() { while (lk_.exchange(true, std::memory_order_acquire)) std::this_thread::yield(); }
    bool tryLock() { return !lk_.exchange(true, std::memory_order_acquire); }
    void unlock() { lk_.store(false, std::memory_order_release); }
    Params pending_, cur_;
    std::atomic<bool> lk_{false};
    std::atomic<uint32_t> gen_{0};
    uint32_t seen_ = 0;
    double z_[MAXB][MAXCH][2] = {};
};

}  // namespace aura
