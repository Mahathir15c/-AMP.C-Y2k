// AMP.C 10.0 native effects: graphic-EQ layouts, compressor, dynamic EQ, saturation. Header-only, Oboe-free, host-testable.
// Real-time rules: no allocation, no locks that can block, no Java and no I/O inside process(). Parameters travel through a
// Mailbox (writer takes a short spin lock, the audio thread only ever try-locks and keeps the old parameters if busy).
#pragma once
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <thread>

namespace aura {

template <class T>
class Mailbox {
public:
    void post(const T& v) {
        while (lk_.exchange(true, std::memory_order_acquire)) std::this_thread::yield();
        pend_ = v;
        gen_.fetch_add(1, std::memory_order_release);
        lk_.store(false, std::memory_order_release);
    }
    // Audio thread. True when `cur` was replaced by newer parameters.
    bool fetch(T& cur) {
        uint32_t g = gen_.load(std::memory_order_acquire);
        if (g == seen_) return false;
        if (lk_.exchange(true, std::memory_order_acquire)) return false;
        cur = pend_;
        seen_ = gen_.load(std::memory_order_relaxed);
        lk_.store(false, std::memory_order_release);
        return true;
    }
private:
    T pend_{};
    std::atomic<bool> lk_{false};
    std::atomic<uint32_t> gen_{0};
    uint32_t seen_ = 0;
};

// ------------------------------------------------------------------------------------------------
// Graphic EQ layouts (ISO preferred centres). The bands are processed by the 32-slot Peq as peaking filters.
// ------------------------------------------------------------------------------------------------
struct GraphicLayout {
    static int count(int mode) { return mode == 31 ? 31 : mode == 15 ? 15 : 10; }
    static const float* freqs(int mode) {
        static const float f10[10] = {31.25f, 62.5f, 125.f, 250.f, 500.f, 1000.f, 2000.f, 4000.f, 8000.f, 16000.f};
        static const float f15[15] = {25.f, 40.f, 63.f, 100.f, 160.f, 250.f, 400.f, 630.f, 1000.f, 1600.f, 2500.f, 4000.f, 6300.f, 10000.f, 16000.f};
        static const float f31[31] = {20.f, 25.f, 31.5f, 40.f, 50.f, 63.f, 80.f, 100.f, 125.f, 160.f, 200.f, 250.f, 315.f, 400.f, 500.f, 630.f,
                                      800.f, 1000.f, 1250.f, 1600.f, 2000.f, 2500.f, 3150.f, 4000.f, 5000.f, 6300.f, 8000.f, 10000.f, 12500.f, 16000.f, 20000.f};
        return mode == 31 ? f31 : mode == 15 ? f15 : f10;
    }
    // Q giving the band's nominal bandwidth (octave, 2/3 octave, 1/3 octave).
    static float q(int mode) { return mode == 31 ? 4.318f : mode == 15 ? 2.145f : 1.414f; }
};

// ------------------------------------------------------------------------------------------------
// Compressor: feed-forward, stereo-linked peak detector, soft knee, gain smoothing in the dB domain (Giannoulis et al. 2012).
// ------------------------------------------------------------------------------------------------
struct CompParams {
    bool on = false;
    float thrDb = -18.f, ratio = 3.f, kneeDb = 6.f, attMs = 10.f, relMs = 120.f, makeupDb = 0.f;
    bool autoMakeup = false;
};

class Compressor {
public:
    void prepare(int rate) { rate_ = rate; gr_ = 0.f; minGr_.store(0.f); recompute(); }
    void set(const CompParams& p) { box_.post(p); }
    void refresh() { if (box_.fetch(cur_)) recompute(); }
    bool active() const { return cur_.on; }
    // Largest gain reduction (dB, <= 0) since the last call.
    float takeMaxReductionDb() { return minGr_.exchange(0.f); }

    // In-place, interleaved, ch = 1 or 2.
    void process(float* d, int frames, int ch) {
        if (!cur_.on || ch < 1 || ch > 2) return;
        const float thr = cur_.thrDb, ratio = std::max(1.f, cur_.ratio), knee = std::max(0.f, cur_.kneeDb);
        const float slope = 1.f / ratio - 1.f;
        float worst = 0.f;
        for (int i = 0; i < frames; i++) {
            float a = std::fabs(d[i * ch]);
            if (ch == 2) a = std::max(a, std::fabs(d[i * ch + 1]));
            const float lv = 20.f * std::log10(std::max(a, 1e-9f));
            const float over = lv - thr;
            float target;  // wanted gain change in dB (<= 0)
            if (2.f * over < -knee) target = 0.f;
            else if (knee > 0.f && 2.f * std::fabs(over) <= knee) { const float x = over + knee * 0.5f; target = slope * x * x / (2.f * knee); }
            else target = slope * over;
            gr_ += (target - gr_) * (target < gr_ ? attK_ : relK_);   // more reduction -> attack, less -> release
            if (gr_ < worst) worst = gr_;
            const float g = std::exp((gr_ + mk_) * 0.11512925f);
            d[i * ch] *= g;
            if (ch == 2) d[i * ch + 1] *= g;
        }
        if (worst < minGr_.load(std::memory_order_relaxed)) minGr_.store(worst, std::memory_order_relaxed);
        if (std::fabs(gr_) < 1e-20f) gr_ = 0.f;
    }
    void reset() { gr_ = 0.f; }

private:
    void recompute() {
        attK_ = 1.f - std::exp(-1.f / (std::max(0.05f, cur_.attMs) * 0.001f * (float)rate_));
        relK_ = 1.f - std::exp(-1.f / (std::max(1.f, cur_.relMs) * 0.001f * (float)rate_));
        mk_ = cur_.makeupDb + (cur_.autoMakeup ? -cur_.thrDb * (1.f - 1.f / std::max(1.f, cur_.ratio)) : 0.f);
    }
    Mailbox<CompParams> box_;
    CompParams cur_;
    int rate_ = 48000;
    float attK_ = 0.01f, relK_ = 0.001f, mk_ = 0.f, gr_ = 0.f;
    std::atomic<float> minGr_{0.f};
};

// ------------------------------------------------------------------------------------------------
// Saturation: level-preserving tanh soft clipper with dry/wet mix. NOT oversampled: at high drive it can alias, so it is optional and off by default.
// ------------------------------------------------------------------------------------------------
struct SatParams { bool on = false; float driveDb = 6.f, mix = 0.5f; };

class Saturator {
public:
    void set(const SatParams& p) { box_.post(p); }
    void refresh() { box_.fetch(cur_); }
    bool active() const { return cur_.on && cur_.mix > 0.f; }
    void process(float* d, int n) {   // n = samples (frames * channels)
        if (!active()) return;
        const float g = std::pow(10.f, cur_.driveDb / 20.f), mix = std::min(1.f, std::max(0.f, cur_.mix)), ig = 1.f / g;
        for (int i = 0; i < n; i++) { const float x = d[i]; d[i] = (1.f - mix) * x + mix * std::tanh(g * x) * ig; }
    }
private:
    Mailbox<SatParams> box_;
    SatParams cur_;
};

// ------------------------------------------------------------------------------------------------
// Dynamic EQ: up to 4 bands. Each band has a band-pass detector (sidechain) and a peaking filter whose gain follows the detected level.
// ------------------------------------------------------------------------------------------------
struct DynBand {
    bool on = false;
    float f = 1000.f, q = 1.f, thrDb = -30.f, ratio = 2.f, rangeDb = -6.f, attMs = 10.f, relMs = 120.f;
    int mode = 0;   // 0: cut while above threshold, 1: boost while above threshold, 2: boost while below threshold (range sign is ignored, |range| is used)
};
struct DynEqParams { bool on = false; int n = 0; DynBand b[4]; };

class DynEq {
public:
    static constexpr int MAXB = 4;
    void prepare(int rate) {
        rate_ = rate;
        std::memset(st_, 0, sizeof(st_));
        for (int i = 0; i < MAXB; i++) { st_[i].gdb = 0.f; st_[i].env = 0.f; setPeak(st_[i], 0.f, 1000.f, 1.f); }
        minG_.store(0.f); maxG_.store(0.f);
    }
    void set(const DynEqParams& p) { box_.post(p); }
    // 10.9: clears detector / filter memory and the gain state (parameters are kept)
    void resetState() { for (int i = 0; i < MAXB; i++) { st_[i].gdb = 0.f; st_[i].env = 0.f; std::memset(st_[i].dz, 0, sizeof(st_[i].dz)); std::memset(st_[i].pz, 0, sizeof(st_[i].pz)); } }
    void refresh() {
        DynEqParams old = cur_;
        if (box_.fetch(cur_)) {
            for (int i = 0; i < MAXB; i++) {
                if (i >= cur_.n || !cur_.b[i].on) { st_[i].gdb = 0.f; st_[i].env = 0.f; }
                if (i < old.n && (old.b[i].f != cur_.b[i].f || old.b[i].q != cur_.b[i].q)) std::memset(st_[i].dz, 0, sizeof(st_[i].dz));
                setDet(st_[i], cur_.b[i].f, cur_.b[i].q);
            }
        }
    }
    bool active() const { if (!cur_.on) return false; for (int i = 0; i < cur_.n && i < MAXB; i++) if (cur_.b[i].on) return true; return false; }
    float takeMinGainDb() { return minG_.exchange(0.f); }
    float takeMaxGainDb() { return maxG_.exchange(0.f); }

    void process(float* d, int frames, int ch) {
        if (!active() || ch < 1 || ch > 2) return;
        float lo = 0.f, hi = 0.f;
        for (int bi = 0; bi < cur_.n && bi < MAXB; bi++) {
            const DynBand& B = cur_.b[bi];
            if (!B.on || B.f >= 0.45f * (float)rate_) continue;
            St& s = st_[bi];
            const float aK = 1.f - std::exp(-1.f / (std::max(0.05f, B.attMs) * 0.001f * (float)rate_));
            const float rK = 1.f - std::exp(-1.f / (std::max(1.f, B.relMs) * 0.001f * (float)rate_));
            const float ratio = std::max(1.f, B.ratio), rng = std::fabs(B.rangeDb);
            for (int i = 0; i < frames; i++) {
                float m = d[i * ch];
                if (ch == 2) m = 0.5f * (m + d[i * ch + 1]);
                const float y = s.dc[0] * m + s.dz[0];          // detector band-pass (RBJ, constant 0 dB peak gain)
                s.dz[0] = s.dc[1] * m - s.dc[3] * y + s.dz[1];
                s.dz[1] = s.dc[2] * m - s.dc[4] * y;
                const float a = std::fabs(y);
                s.env += (a - s.env) * (a > s.env ? aK : rK);
                const float lv = 20.f * std::log10(std::max(s.env, 1e-9f));
                const float over = lv - B.thrDb;
                float tgt;
                if (B.mode == 0) tgt = -std::min(rng, std::max(0.f, over) * (1.f - 1.f / ratio));
                else if (B.mode == 1) tgt = std::min(rng, std::max(0.f, over) * (1.f - 1.f / ratio));
                else tgt = std::min(rng, std::max(0.f, -over) * (1.f - 1.f / ratio));
                s.gdb += (tgt - s.gdb) * (std::fabs(tgt) > std::fabs(s.gdb) ? aK : rK);
                if ((i & 15) == 0) setPeak(s, s.gdb, B.f, B.q);   // coefficients follow the gain every 16 frames
                for (int c = 0; c < ch; c++) {
                    const float x = d[i * ch + c];
                    const float o = s.pc[0] * x + s.pz[c][0];
                    s.pz[c][0] = s.pc[1] * x - s.pc[3] * o + s.pz[c][1];
                    s.pz[c][1] = s.pc[2] * x - s.pc[4] * o;
                    d[i * ch + c] = o;
                }
                lo = std::min(lo, s.gdb); hi = std::max(hi, s.gdb);
            }
            for (int k = 0; k < 2; k++) {
                if (std::fabs(s.dz[k]) < 1e-30f) s.dz[k] = 0.f;
                for (int c = 0; c < 2; c++) if (std::fabs(s.pz[c][k]) < 1e-30f) s.pz[c][k] = 0.f;
            }
        }
        if (lo < minG_.load(std::memory_order_relaxed)) minG_.store(lo, std::memory_order_relaxed);
        if (hi > maxG_.load(std::memory_order_relaxed)) maxG_.store(hi, std::memory_order_relaxed);
    }

private:
    struct St {
        float dc[5], dz[2];       // detector coefficients / state
        float pc[5], pz[2][2];    // peaking coefficients / state per channel
        float env, gdb;
    };
    void setDet(St& s, float f, float q) {
        const double w = 6.283185307179586 * std::min((double)f, 0.45 * rate_) / rate_, cs = std::cos(w), al = std::sin(w) / (2.0 * std::max(0.1, (double)q));
        const double a0 = 1.0 + al;
        s.dc[0] = (float)(al / a0); s.dc[1] = 0.f; s.dc[2] = (float)(-al / a0); s.dc[3] = (float)(-2.0 * cs / a0); s.dc[4] = (float)((1.0 - al) / a0);
    }
    void setPeak(St& s, float gainDb, float f, float q) {
        const double A = std::pow(10.0, gainDb / 40.0), w = 6.283185307179586 * std::min((double)f, 0.45 * rate_) / rate_;
        const double cs = std::cos(w), al = std::sin(w) / (2.0 * std::max(0.1, (double)q)), a0 = 1.0 + al / A;
        s.pc[0] = (float)((1.0 + al * A) / a0); s.pc[1] = (float)(-2.0 * cs / a0); s.pc[2] = (float)((1.0 - al * A) / a0);
        s.pc[3] = (float)(-2.0 * cs / a0); s.pc[4] = (float)((1.0 - al / A) / a0);
    }
    Mailbox<DynEqParams> box_;
    DynEqParams cur_;
    St st_[MAXB];
    int rate_ = 48000;
    std::atomic<float> minG_{0.f}, maxG_{0.f};
};

}  // namespace aura
