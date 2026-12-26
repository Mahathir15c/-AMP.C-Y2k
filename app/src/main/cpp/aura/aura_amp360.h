// AMP360: spatial renderer (decode thread, not the audio callback). Host-testable, no Android dependencies.
//   beds / objects -> box panner -> 11 virtual speakers (7.0.4) + LFE -> measured HRTF (KEMAR) -> stereo -> limiter
//   stereo         -> STFT direct / ambience split -> the same 11 speakers -> the same back end
#pragma once
#include <algorithm>
#include <cmath>
#include <complex>
#include <cstdint>
#include <cstring>
#include <vector>
#include "aura_hrir.h"

namespace aura { namespace a360 {

constexpr float PI = 3.14159265358979323846f;
enum Spk { L = 0, R, C, LSS, RSS, LRS, RRS, LTF, RTF, LTR, RTR };
// speaker positions in the room box: x right+, y front+, z up (0 ear level, 1 ceiling)
static const float SPK_POS[SPEAKERS][3] = {
    {-1, 1, 0}, {1, 1, 0}, {0, 1, 0}, {-1, 0, 0}, {1, 0, 0}, {-1, -1, 0}, {1, -1, 0},
    {-0.5f, 0.5f, 1}, {0.5f, 0.5f, 1}, {-0.5f, -0.5f, 1}, {0.5f, -0.5f, 1}};

struct Source { float x = 0, y = 1, z = 0, gain = 1, size = 0; bool lfe = false; };

// sin/cos crossfade between the two neighbours of v in the sorted list p (clamped at the ends)
inline void pair(const float* p, int n, float v, float* g) {
    for (int i = 0; i < n; i++) g[i] = 0;
    if (v <= p[0]) { g[0] = 1; return; }
    if (v >= p[n - 1]) { g[n - 1] = 1; return; }
    int i = 0;
    while (v > p[i + 1]) i++;
    float t = (v - p[i]) / (p[i + 1] - p[i]);
    g[i] = std::cos(t * PI * 0.5f);
    g[i + 1] = std::sin(t * PI * 0.5f);
}

// Energy-preserving room-box panner: height layer first, then front/back row, then left/right inside the row.
inline void panGains(float x, float y, float z, float size, float* g) {
    for (int i = 0; i < SPEAKERS; i++) g[i] = 0;
    z = std::min(1.0f, std::max(0.0f, z));
    const float wLow = std::cos(z * PI * 0.5f), wTop = std::sin(z * PI * 0.5f);
    {
        const float rows[3] = {-1, 0, 1};
        float ry[3], rx[3];
        pair(rows, 3, y, ry);
        const float two[2] = {-1, 1}, three[3] = {-1, 0, 1};
        pair(two, 2, x, rx);   // rear row
        g[LRS] += wLow * ry[0] * rx[0]; g[RRS] += wLow * ry[0] * rx[1];
        g[LSS] += wLow * ry[1] * rx[0]; g[RSS] += wLow * ry[1] * rx[1];
        pair(three, 3, x, rx);
        g[L] += wLow * ry[2] * rx[0]; g[C] += wLow * ry[2] * rx[1]; g[R] += wLow * ry[2] * rx[2];
    }
    if (wTop > 1e-6f) {
        const float two[2] = {-0.5f, 0.5f};
        float ry[2], rx[2];
        pair(two, 2, y, ry);
        pair(two, 2, x, rx);
        g[LTR] += wTop * ry[0] * rx[0]; g[RTR] += wTop * ry[0] * rx[1];
        g[LTF] += wTop * ry[1] * rx[0]; g[RTF] += wTop * ry[1] * rx[1];
    }
    size = std::min(1.0f, std::max(0.0f, size));
    float e = 0;
    for (int i = 0; i < SPEAKERS; i++) {   // object size: spread the energy towards all speakers
        g[i] = std::sqrt((1 - size) * g[i] * g[i] + size / SPEAKERS);
        e += g[i] * g[i];
    }
    if (e > 0) for (int i = 0; i < SPEAKERS; i++) g[i] /= std::sqrt(e);
}

// Box position of a WAVE channel-mask bit. `mask` tells 5.1 (back pair = surrounds) from 7.1.
inline Source bedSource(uint32_t bit, uint32_t mask) {
    Source s;
    const bool hasSide = (mask & 0x600) != 0;
    auto at = [&](float x, float y, float z) { s.x = x; s.y = y; s.z = z; };
    switch (bit) {
        case 0x1: at(-1, 1, 0); break;
        case 0x2: at(1, 1, 0); break;
        case 0x4: at(0, 1, 0); break;
        case 0x8: s.lfe = true; break;
        case 0x10: at(-1, hasSide ? -1.0f : -0.35f, 0); break;
        case 0x20: at(1, hasSide ? -1.0f : -0.35f, 0); break;
        case 0x40: at(-0.5f, 1, 0); break;
        case 0x80: at(0.5f, 1, 0); break;
        case 0x100: at(0, -1, 0); break;
        case 0x200: at(-1, (mask & 0x30) ? 0.0f : -0.35f, 0); break;
        case 0x400: at(1, (mask & 0x30) ? 0.0f : -0.35f, 0); break;
        case 0x800: at(0, 0, 1); break;
        case 0x1000: at(-0.5f, 0.5f, 1); break;
        case 0x2000: at(0, 0.5f, 1); break;
        case 0x4000: at(0.5f, 0.5f, 1); break;
        case 0x8000: at(-0.5f, -0.5f, 1); break;
        case 0x10000: at(0, -0.5f, 1); break;
        case 0x20000: at(0.5f, -0.5f, 1); break;
        default: at(0, 1, 0); s.gain = 0; break;
    }
    return s;
}

inline uint32_t defaultMask(int ch) {
    switch (ch) {
        case 1: return 0x4;
        case 2: return 0x3;
        case 3: return 0x7;
        case 4: return 0x33;
        case 5: return 0x37;
        case 6: return 0x3F;
        case 7: return 0x70F;
        case 8: return 0x63F;
        case 10: return 0x5000 | 0x63F;             // 7.1 + top front pair
        case 12: return 0x2D000 | 0x63F;            // 7.1.4
        default: return ch >= 32 ? 0xFFFFFFFFu : ((1u << ch) - 1);
    }
}

typedef std::complex<float> cf;

class Fft {
public:
    void init(int n) {
        n_ = n; tw_.resize(n / 2); rev_.resize(n);
        for (int i = 0; i < n / 2; i++) tw_[i] = cf((float)std::cos(2.0 * M_PI * i / n), (float)-std::sin(2.0 * M_PI * i / n));
        int bits = 0; while ((1 << bits) < n) bits++;
        for (int i = 0; i < n; i++) { int r = 0; for (int b = 0; b < bits; b++) r |= ((i >> b) & 1) << (bits - 1 - b); rev_[i] = r; }
    }
    void run(cf* a, bool inv) const {
        for (int i = 0; i < n_; i++) if (i < rev_[i]) std::swap(a[i], a[rev_[i]]);
        for (int len = 2; len <= n_; len <<= 1) {
            const int half = len >> 1, step = n_ / len;
            for (int i = 0; i < n_; i += len)
                for (int k = 0; k < half; k++) {
                    const float wr = tw_[k * step].real(), wi = inv ? -tw_[k * step].imag() : tw_[k * step].imag();
                    const cf v = a[i + k + half], u = a[i + k];
                    const cf t(v.real() * wr - v.imag() * wi, v.real() * wi + v.imag() * wr);
                    a[i + k] = u + t; a[i + k + half] = u - t;
                }
        }
        if (inv) { const float s = 1.0f / (float)n_; for (int i = 0; i < n_; i++) a[i] *= s; }
    }
private:
    int n_ = 0;
    std::vector<cf> tw_;
    std::vector<int> rev_;
};

struct Delay {
    std::vector<float> b; size_t p = 0;
    void init(int n) { b.assign((size_t)std::max(1, n), 0); p = 0; }
    void clear() { std::fill(b.begin(), b.end(), 0.0f); }
    float tick(float x) { float y = b[p]; b[p] = x; if (++p == b.size()) p = 0; return y; }
};
struct Allpass {   // Schroeder all-pass: flat magnitude, smeared phase (decorrelator)
    std::vector<float> b; size_t p = 0; float g = 0.55f;
    void init(int n) { b.assign((size_t)std::max(1, n), 0); p = 0; }
    void clear() { std::fill(b.begin(), b.end(), 0.0f); }
    float tick(float x) { float d = b[p], v = x + g * d; b[p] = v; if (++p == b.size()) p = 0; return d - g * v; }
};

struct Params {
    float immersion = 0.7f;   // 0..1  how far stereo ambience / bed surrounds reach around and above
    float room = 0.35f;       // 0..1  early reflections (helps the sound leave the head)
    float bassDb = 0.0f;      // low shelf on the output
};

// 18.8: distance and late reverberation. The defaults (mid distance, no reverb) leave the sound as before.
struct Space {
    int distance = 1;          // 0 near, 1 mid, 2 far
    float reverb = 0.0f;       // 0..1 wet level of the late tail; 0 = off
    float size = 0.5f;         // 0..1 room size (delay lengths and RT60 0.25 .. 1.8 s)
    float absorption = 0.5f;   // 0..1 high-frequency damping of the walls
};

// 8-line feedback delay network (Hadamard mixing, one-pole wall absorption). Mono in, 8 decorrelated outputs.
struct Fdn {
    std::vector<float> line[8];
    size_t pos[8] = {0};
    float fb[8] = {0}, lp[8] = {0}, damp = 0.5f;
    void init(int rate, float size, float absorption) {
        static const float MS[8] = {29.7f, 37.1f, 41.1f, 43.7f, 53.3f, 59.9f, 67.3f, 73.1f};
        const float rt60 = 0.25f + 1.55f * size, scale = 0.5f + size;
        damp = 0.15f + 0.75f * (1 - absorption);
        for (int i = 0; i < 8; i++) {
            const int n = std::max(8, (int)(MS[i] * scale * rate / 1000.0f));
            line[i].assign((size_t)n, 0.0f);
            pos[i] = 0; lp[i] = 0;
            fb[i] = std::pow(10.0f, -3.0f * n / (rt60 * rate));
        }
    }
    void clear() { for (int i = 0; i < 8; i++) { std::fill(line[i].begin(), line[i].end(), 0.0f); lp[i] = 0; } }
    void tick(float x, float* out) {
        float v[8];
        for (int i = 0; i < 8; i++) { lp[i] += damp * (line[i][pos[i]] - lp[i]); v[i] = lp[i]; out[i] = lp[i]; }
        for (int h = 1; h < 8; h <<= 1)
            for (int i = 0; i < 8; i += h * 2)
                for (int k = i; k < i + h; k++) { const float a = v[k], b = v[k + h]; v[k] = a + b; v[k + h] = a - b; }
        for (int i = 0; i < 8; i++) {
            line[i][pos[i]] = x + v[i] * 0.35355339f * fb[i];
            if (++pos[i] == line[i].size()) pos[i] = 0;
        }
    }
};

class Renderer {
public:
    static constexpr int OUT = 2;

    void init(int rate, int inCh, uint32_t mask) {
        rate_ = rate; inCh_ = inCh;
        upmix_ = inCh == 2;
        int k = rate <= 50000 ? 0 : rate <= 100000 ? 1 : rate <= 200000 ? 2 : 3;
        B_ = 256 << k;
        M_ = 2 * B_;
        fft_.init(M_);
        buildHrtf();
        src_.assign((size_t)inCh, Source());
        mask_ = mask ? mask : defaultMask(inCh);
        heights_ = (mask_ & 0x3F800) != 0;
        uint32_t m = mask_;
        for (int c = 0; c < inCh; c++) {
            uint32_t bit = m & (0u - m);
            m &= m - 1;
            src_[c] = bedSource(bit, mask_);
        }
        gain_.assign((size_t)inCh * SPEAKERS, 0); gainT_ = gain_;
        for (int c = 0; c < inCh; c++) target(c);
        gain_ = gainT_;
        N_ = 8 * B_;
        sfft_.init(N_);
        win_.resize(N_);
        for (int i = 0; i < N_; i++) win_[i] = std::sqrt(0.5f - 0.5f * std::cos(2 * PI * i / N_));
        const float ms = rate / 1000.0f;
        const float ap[8] = {4.7f, 6.1f, 8.3f, 9.7f, 3.1f, 5.3f, 7.1f, 10.9f};
        const float dl[8] = {9, 11, 15, 17, 7, 8, 13, 14};
        for (int i = 0; i < 8; i++) { ap_[i].init((int)(ap[i] * ms)); pre_[i].init((int)(dl[i] * ms)); }
        const float er[4] = {11.3f, 16.9f, 23.7f, 29.3f};
        for (int i = 0; i < 4; i++) er_[i].init((int)(er[i] * ms));
        la_ = std::max(8, (int)(1.5f * ms));
        for (int e = 0; e < 2; e++) lim_[e].init(la_);
        erK_ = 1 - std::exp(-2 * PI * 4500 / rate);
        rel_ = 1 - std::exp(-1.0f / (0.12f * rate));
        fdn_.init(rate, space_.size, space_.absorption);
        setLowpass(120);
        setShelf(params_.bassDb);
        reset();
    }

    void reset() {
        fdl_.assign((size_t)SPEAKERS * P_ * M_, cf());
        fdlPos_ = 0;
        prev_.assign((size_t)SPEAKERS * B_, 0);
        inFifo_.clear(); inFifo_.reserve((size_t)B_ * inCh_);
        outFifo_.assign((size_t)B_ * OUT, 0); outRead_ = 0;
        hist_.assign((size_t)2 * N_, 0);
        ola_.assign((size_t)SPEAKERS * N_, 0);
        sll_.assign(N_ / 2 + 1, 0); srr_ = sll_; slr_.assign(N_ / 2 + 1, cf());
        for (auto& a : ap_) a.clear();
        for (auto& d : pre_) d.clear();
        for (auto& d : er_) d.clear();
        for (auto& d : lim_) d.clear();
        erLp_[0] = erLp_[1] = 0;
        fdn_.clear();
        airLp_.assign(SPEAKERS, 0);
        rot_.clear();
        std::fill_n(levels_, SPEAKERS + 1, 0.0f);
        lp_[0][0] = lp_[0][1] = lp_[1][0] = lp_[1][1] = 0;
        std::memset(sh_, 0, sizeof sh_);
        g_ = 1; hold_ = 0; need_ = 1;
        gain_ = gainT_;
    }

    void setSpace(const Space& s) {
        const bool room = s.size != space_.size || s.absorption != space_.absorption;
        const bool dist = s.distance != space_.distance;
        space_ = s;
        if (rate_ && room) fdn_.init(rate_, s.size, s.absorption);
        if (dist) { airLp_.assign(SPEAKERS, 0); for (int c = 0; c < inCh_; c++) target(c); }
    }
    // Head yaw in radians, positive = the listener turned to the right. The sound stage stays put.
    void setYaw(float yaw) { if (std::isfinite(yaw)) yaw_ = yaw; }
    // RMS of the last block: L R C Lss Rss Lrs Rrs Ltf Rtf Ltr Rtr LFE
    void levels(float* out) const { std::copy_n(levels_, SPEAKERS + 1, out); }

    void setParams(const Params& p) {
        const bool shelf = p.bassDb != params_.bassDb;
        params_ = p;
        if (shelf && rate_) setShelf(p.bassDb);
    }

    // Object position for input channel c (ADM). Gains ramp over the next block.
    void setSource(int c, const Source& s) {
        if (c < 0 || c >= inCh_) return;
        src_[c] = s;
        target(c);
    }
    // Replace the built-in HRTF. ir = [speaker][ear][len] at the renderer's own sample rate.
    void setHrir(const std::vector<float>& ir, int len) {
        custom_ = ir; customLen_ = len;
        buildHrtf();
        reset();
    }
    void setUpmix(bool u) { upmix_ = u && inCh_ == 2; }
    void setHeights(bool h) { heights_ = h; }

    int latency() const { return B_ + (upmix_ ? N_ - B_ : 0); }

    // in: frames * inCh, out: frames * 2. Same number of frames in and out (the delay is latency()).
    void process(const float* in, float* out, int frames) {
        for (int i = 0; i < frames; i++) {
            for (int c = 0; c < inCh_; c++) {
                float v = in[(size_t)i * inCh_ + c];
                inFifo_.push_back(std::isfinite(v) ? v : 0.0f);
            }
            if ((int)inFifo_.size() == B_ * inCh_) { block(); inFifo_.clear(); }
            out[2 * i] = outFifo_[outRead_];
            out[2 * i + 1] = outFifo_[outRead_ + 1];
            outRead_ += 2;
        }
    }

private:
    void target(int c) {
        float g[SPEAKERS];
        panGains(src_[c].x, src_[c].y, src_[c].z, src_[c].size, g);
        const float r = std::sqrt(src_[c].x * src_[c].x + src_[c].y * src_[c].y + src_[c].z * src_[c].z);
        const float near = r < 1.0f ? std::min(1.4f, 1.0f / (0.65f + 0.35f * r)) : 1.0f;   // inside the room walls
        for (int s = 0; s < SPEAKERS; s++) gainT_[(size_t)c * SPEAKERS + s] = src_[c].lfe ? 0.0f : g[s] * src_[c].gain * near;
    }

    void buildHrtf() {
        const bool own = customLen_ > 0;
        const double ratio = (double)rate_ / HRIR_RATE;
        const int len = own ? customLen_ : (int)std::ceil(HRIR_TAPS * ratio);
        P_ = (len + B_ - 1) / B_;
        H_.assign((size_t)SPEAKERS * 2 * P_ * M_, cf());
        const double cut = std::min(1.0, ratio);
        std::vector<float> h(len);
        for (int s = 0; s < SPEAKERS; s++)
            for (int e = 0; e < 2; e++) {
                if (own) std::copy_n(&custom_[((size_t)s * 2 + e) * len], len, h.begin());
                else for (int i = 0; i < len; i++) {   // Hann-windowed sinc resampling of the measured response
                    const double t = i / ratio;
                    const int t0 = (int)std::floor(t);
                    double acc = 0;
                    for (int k = t0 - 15; k <= t0 + 16; k++) {
                        if (k < 0 || k >= HRIR_TAPS) continue;
                        const double d = t - k, x = M_PI * d * cut;
                        const double snc = std::fabs(x) < 1e-9 ? 1.0 : std::sin(x) / x;
                        acc += HRIR[s][e][k] * snc * cut * (0.5 + 0.5 * std::cos(M_PI * d / 16.5));
                    }
                    h[i] = (float)(acc / ratio);
                }
                for (int p = 0; p < P_; p++) {
                    cf* d = &H_[(((size_t)s * 2 + e) * P_ + p) * M_];
                    for (int i = 0; i < B_; i++) d[i] = (p * B_ + i) < len ? cf(h[p * B_ + i], 0) : cf();
                    fft_.run(d, false);
                }
            }
    }

    Space space_;
    Fdn fdn_;
    float yaw_ = 0, levels_[SPEAKERS + 1] = {0};
    std::vector<float> airLp_, rot_;
    std::vector<float> custom_;
    int customLen_ = 0;

    void setLowpass(float f) {
        const float w = 2 * PI * f / rate_, c = std::cos(w), a = std::sin(w) / (2 * 0.7071f), a0 = 1 + a;
        lb_[0] = (1 - c) / 2 / a0; lb_[1] = (1 - c) / a0; lb_[2] = lb_[0]; la1_ = -2 * c / a0; la2_ = (1 - a) / a0;
    }
    void setShelf(float db) {
        const float A = std::pow(10.0f, db / 40), w = 2 * PI * 110 / rate_, c = std::cos(w), al = std::sin(w) / 2 * std::sqrt(2.0f), q = 2 * std::sqrt(A) * al;
        const float a0 = (A + 1) + (A - 1) * c + q;
        sb_[0] = A * ((A + 1) - (A - 1) * c + q) / a0;
        sb_[1] = 2 * A * ((A - 1) - (A + 1) * c) / a0;
        sb_[2] = A * ((A + 1) - (A - 1) * c - q) / a0;
        sa1_ = -2 * ((A - 1) + (A + 1) * c) / a0;
        sa2_ = ((A + 1) + (A - 1) * c - q) / a0;
    }

    // stereo -> 11 speaker signals (overlap-add STFT, hop B)
    void upmix(const float* x, float* spk) {
        std::memmove(hist_.data(), hist_.data() + B_, sizeof(float) * (N_ - B_));
        std::memmove(hist_.data() + N_, hist_.data() + N_ + B_, sizeof(float) * (N_ - B_));
        for (int i = 0; i < B_; i++) { hist_[N_ - B_ + i] = x[2 * i]; hist_[2 * N_ - B_ + i] = x[2 * i + 1]; }
        std::vector<cf>& z = work_;
        z.assign(N_, cf());
        for (int i = 0; i < N_; i++) z[i] = cf(hist_[i] * win_[i], hist_[N_ + i] * win_[i]);
        sfft_.run(z.data(), false);
        const int H = N_ / 2;
        enum { DC, DL, DR, AL, AR, BL, BR, NS };
        spec_.assign((size_t)NS * N_, cf());
        const float a = 1 - std::exp(-(float)B_ / (0.045f * rate_));   // 45 ms statistics
        const float im = params_.immersion;
        for (int k = 0; k <= H; k++) {
            const cf zk = z[k], zn = std::conj(z[(N_ - k) % N_]);
            const cf Lf = 0.5f * (zk + zn), Rf = cf(0, -0.5f) * (zk - zn);
            sll_[k] += a * (std::norm(Lf) - sll_[k]);
            srr_[k] += a * (std::norm(Rf) - srr_[k]);
            slr_[k] += a * (Lf * std::conj(Rf) - slr_[k]);
            const float den = std::sqrt(sll_[k] * srr_[k]) + 1e-12f;
            const float coh = std::min(1.0f, std::abs(slr_[k]) / den);
            const float f = (float)k * rate_ / N_;
            float amb = std::sqrt(std::max(0.0f, 1 - coh * coh));
            amb = std::max(amb, 0.22f);                                  // a little space even on dry, narrow material
            amb *= std::min(1.0f, std::max(0.0f, (f - 120) / 180));      // bass stays direct
            const float dir = std::sqrt(1 - amb * amb);
            const float th = std::atan2(std::sqrt(srr_[k]), std::sqrt(sll_[k]));
            const float bal = std::max(0.0f, 1 - std::fabs(th - PI / 4) / (PI / 8));
            const float cw = coh * coh * std::min(1.0f, bal * 1.5f);   // centred material -> C speaker only: splitting it with L/R combs at 4 kHz
            const float side = std::sqrt(1 - cw * cw);
            // deep bass bypasses the HRTF: it has no useful direction and must keep its punch and level
            const float hp = std::min(1.0f, std::max(0.0f, (f - 110) / 90));
            spec_[BL * N_ + k] = (1 - hp) * Lf;
            spec_[BR * N_ + k] = (1 - hp) * Rf;
            const cf PL = (dir * hp) * Lf, PR = (dir * hp) * Rf;
            spec_[DC * N_ + k] = (cw * 0.70710678f) * (PL + PR);
            spec_[DL * N_ + k] = side * PL;
            spec_[DR * N_ + k] = side * PR;
            spec_[AL * N_ + k] = (amb * hp) * Lf;
            spec_[AR * N_ + k] = (amb * hp) * Rf;
        }
        // share of the ambience that stays in front / goes to sides, rears, heights (energy sums to 1)
        const float eS = 0.30f * im, eR = 0.20f * im, eT = 0.28f * im, eF = 1 - eS - eR - eT;
        hop_.assign((size_t)NS * B_, 0);
        for (int s = 0; s < NS; s++) {
            cf* sp = &spec_[(size_t)s * N_];
            for (int k = 1; k < H; k++) sp[N_ - k] = std::conj(sp[k]);
            sfft_.run(sp, true);
            float* o = &ola_[(size_t)s * N_];
            for (int i = 0; i < N_; i++) o[i] += sp[i].real() * win_[i] * 0.25f;   // Hann at 8x overlap sums to 4
            std::memcpy(&hop_[(size_t)s * B_], o, sizeof(float) * B_);
            std::memmove(o, o + B_, sizeof(float) * (N_ - B_));
            std::memset(o + N_ - B_, 0, sizeof(float) * B_);
        }
        const float f = std::sqrt(eF), ss = std::sqrt(eS), rs = std::sqrt(eR), ts = std::sqrt(eT * 0.5f);
        for (int i = 0; i < B_; i++) {
            const float c = hop_[DC * B_ + i], l = hop_[DL * B_ + i], r = hop_[DR * B_ + i];
            const float al = hop_[AL * B_ + i], ar = hop_[AR * B_ + i];
            bass_[2 * i] = hop_[BL * B_ + i];
            bass_[2 * i + 1] = hop_[BR * B_ + i];
            spk[C * B_ + i] = c;
            spk[L * B_ + i] = l + f * al;
            spk[R * B_ + i] = r + f * ar;
            spk[LSS * B_ + i] = ss * ap_[0].tick(pre_[0].tick(al));
            spk[RSS * B_ + i] = ss * ap_[1].tick(pre_[1].tick(ar));
            spk[LRS * B_ + i] = rs * ap_[2].tick(pre_[2].tick(al));
            spk[RRS * B_ + i] = rs * ap_[3].tick(pre_[3].tick(ar));
            const float tl = ap_[4].tick(pre_[4].tick(al)), tr = ap_[5].tick(pre_[5].tick(ar));
            spk[LTF * B_ + i] = ts * tl;
            spk[RTF * B_ + i] = ts * tr;
            spk[LTR * B_ + i] = ts * ap_[6].tick(pre_[6].tick(al));
            spk[RTR * B_ + i] = ts * ap_[7].tick(pre_[7].tick(ar));
        }
    }

    void block() {
        spk_.assign((size_t)SPEAKERS * B_, 0);
        lfe_.assign(B_, 0);
        bass_.assign((size_t)B_ * 2, 0);
        const float* in = inFifo_.data();
        if (upmix_) {
            upmix(in, spk_.data());
        } else {
            for (int c = 0; c < inCh_; c++) {
                if (src_[c].lfe) {
                    for (int i = 0; i < B_; i++) lfe_[i] += in[(size_t)i * inCh_ + c] * src_[c].gain;
                    continue;
                }
                for (int s = 0; s < SPEAKERS; s++) {
                    const float g0 = gain_[(size_t)c * SPEAKERS + s], g1 = gainT_[(size_t)c * SPEAKERS + s];
                    if (g0 == 0 && g1 == 0) continue;
                    float g = g0; const float d = (g1 - g0) / B_;
                    float* o = &spk_[(size_t)s * B_];
                    for (int i = 0; i < B_; i++) { g += d; o[i] += g * in[(size_t)i * inCh_ + c]; }
                }
            }
            gain_ = gainT_;
            if (!heights_) {   // 5.1 / 7.1 material: lift a quiet, decorrelated copy of the surrounds overhead
                const float lift = 0.35f * params_.immersion;
                for (int i = 0; i < B_; i++) {
                    const float l = spk_[LSS * B_ + i] + spk_[LRS * B_ + i], r = spk_[RSS * B_ + i] + spk_[RRS * B_ + i];
                    spk_[LTR * B_ + i] += lift * ap_[4].tick(pre_[4].tick(l));
                    spk_[RTR * B_ + i] += lift * ap_[5].tick(pre_[5].tick(r));
                }
            }
        }
        // early reflections: each front speaker bounces back from the opposite side / the rear
        const float er = 0.26f * params_.room;
        for (int i = 0; i < B_; i++) {
            const float l = spk_[L * B_ + i] + 0.7f * spk_[C * B_ + i], r = spk_[R * B_ + i] + 0.7f * spk_[C * B_ + i];
            erLp_[0] += erK_ * (l - erLp_[0]); erLp_[1] += erK_ * (r - erLp_[1]);
            spk_[RSS * B_ + i] += er * er_[0].tick(erLp_[0]);
            spk_[LSS * B_ + i] += er * er_[1].tick(erLp_[1]);
            spk_[RRS * B_ + i] += er * 0.7f * er_[2].tick(erLp_[0]);
            spk_[LRS * B_ + i] += er * 0.7f * er_[3].tick(erLp_[1]);
        }
        rotate();
        distanceAndRoom();
        for (int s = 0; s < SPEAKERS; s++) {
            double e = 0;
            for (int i = 0; i < B_; i++) e += (double)spk_[(size_t)s * B_ + i] * spk_[(size_t)s * B_ + i];
            levels_[s] = (float)std::sqrt(e / B_);
        }
        double e = 0;
        for (int i = 0; i < B_; i++) e += (double)lfe_[i] * lfe_[i];
        levels_[SPEAKERS] = (float)std::sqrt(e / B_);
        convolve();
    }

    // Box position of azimuth (degrees, left positive) on the ear-level ring.
    static void ring(float az, float& x, float& y) {
        while (az > 180) az -= 360;
        while (az < -180) az += 360;
        static const float ang[5] = {0, 30, 90, 135, 180}, px[5] = {0, 1, 1, 1, 0}, py[5] = {1, 1, 0, -1, -1};
        const float a = std::fabs(az);
        int i = 0;
        while (i < 3 && a > ang[i + 1]) i++;
        const float t = (a - ang[i]) / (ang[i + 1] - ang[i]);
        x = px[i] + (px[i + 1] - px[i]) * t;
        y = py[i] + (py[i + 1] - py[i]) * t;
        if (az > 0) x = -x;
    }

    // Head tracking: every virtual speaker feed is re-panned to where it now is relative to the head.
    void rotate() {
        if (std::fabs(yaw_) < 0.005f && rot_.empty()) return;
        const float deg = yaw_ * 180.0f / PI;
        std::vector<float> m((size_t)SPEAKERS * SPEAKERS, 0.0f);
        static const float AZ[SPEAKERS] = {30, -30, 0, 90, -90, 135, -135, 45, -45, 135, -135};
        for (int s = 0; s < SPEAKERS; s++) {
            const bool top = s >= LTF;
            const float az = AZ[s] + deg;
            float x, y;
            if (top) { x = -0.70710678f * std::sin(az * PI / 180); y = 0.70710678f * std::cos(az * PI / 180); }
            else ring(az, x, y);
            panGains(x, y, top ? 1.0f : 0.0f, 0, &m[(size_t)s * SPEAKERS]);
        }
        if (rot_.empty()) {
            rot_.assign(m.size(), 0.0f);
            for (int s = 0; s < SPEAKERS; s++) rot_[(size_t)s * SPEAKERS + s] = 1;
        }
        std::vector<float> in = spk_;
        std::fill(spk_.begin(), spk_.end(), 0.0f);
        for (int s = 0; s < SPEAKERS; s++)
            for (int t = 0; t < SPEAKERS; t++) {
                const float g0 = rot_[(size_t)s * SPEAKERS + t], g1 = m[(size_t)s * SPEAKERS + t];
                if (g0 == 0 && g1 == 0) continue;
                for (int i = 0; i < B_; i++) spk_[(size_t)t * B_ + i] += (g0 + (g1 - g0) * (i + 1) / B_) * in[(size_t)s * B_ + i];
            }
        if (std::fabs(yaw_) < 0.005f) rot_.clear(); else rot_ = m;
    }

    // Near / mid / far (level, air absorption, direct-to-reverb ratio) and the late tail.
    void distanceAndRoom() {
        const int d = space_.distance;
        const float wet = space_.reverb * (d == 0 ? 0.5f : d == 2 ? 1.7f : 1.0f);
        const float dry = d == 0 ? 1.12f : d == 2 ? 0.72f : 1.0f;
        const float air = d == 2 ? 1 - std::exp(-2 * PI * 7000 / rate_) : 0;
        if (wet <= 0 && d == 1) return;
        for (int i = 0; i < B_; i++) {
            float send = 0;
            for (int s = 0; s < SPEAKERS; s++) send += spk_[(size_t)s * B_ + i];
            for (int s = 0; s < SPEAKERS; s++) {
                float v = spk_[(size_t)s * B_ + i];
                if (air > 0) v = airLp_[s] += air * (v - airLp_[s]);
                spk_[(size_t)s * B_ + i] = v * dry;
            }
            if (wet > 0) {
                float t[8];
                fdn_.tick(send * 0.25f, t);
                static const int TO[8] = {L, R, LSS, RSS, LRS, RRS, LTR, RTR};
                for (int k = 0; k < 8; k++) spk_[(size_t)TO[k] * B_ + i] += wet * 0.45f * t[k];
            }
        }
    }

    void convolve() {
        std::vector<cf>& w = work_;
        for (int s = 0; s < SPEAKERS; s++) {
            w.assign(M_, cf());
            for (int i = 0; i < B_; i++) {
                w[i] = cf(prev_[(size_t)s * B_ + i], 0);
                w[B_ + i] = cf(spk_[(size_t)s * B_ + i], 0);
                prev_[(size_t)s * B_ + i] = spk_[(size_t)s * B_ + i];
            }
            fft_.run(w.data(), false);
            std::memcpy(&fdl_[((size_t)s * P_ + fdlPos_) * M_], w.data(), sizeof(cf) * M_);
        }
        // both ears in one inverse transform: Y = YL + j*YR
        acc_.assign(M_, cf());
        for (int s = 0; s < SPEAKERS; s++)
            for (int p = 0; p < P_; p++) {
                const cf* X = &fdl_[((size_t)s * P_ + (size_t)((fdlPos_ - p + P_) % P_)) * M_];
                const cf* hl = &H_[(((size_t)s * 2) * P_ + p) * M_];
                const cf* hr = &H_[(((size_t)s * 2 + 1) * P_ + p) * M_];
                for (int k = 0; k < M_; k++) {
                    const float hre = hl[k].real() - hr[k].imag(), him = hl[k].imag() + hr[k].real();
                    acc_[k] += cf(X[k].real() * hre - X[k].imag() * him, X[k].real() * him + X[k].imag() * hre);
                }
            }
        fft_.run(acc_.data(), true);
        fdlPos_ = (fdlPos_ + 1) % P_;
        outFifo_.resize((size_t)B_ * OUT);
        outRead_ = 0;
        for (int i = 0; i < B_; i++) {
            float l = acc_[B_ + i].real(), r = acc_[B_ + i].imag();
            // LFE: low-passed, equal in both ears
            const float x = lfe_[i];
            float y = lb_[0] * x + lp_[0][0]; lp_[0][0] = lb_[1] * x - la1_ * y + lp_[0][1]; lp_[0][1] = lb_[2] * x - la2_ * y;
            float y2 = lb_[0] * y + lp_[1][0]; lp_[1][0] = lb_[1] * y - la1_ * y2 + lp_[1][1]; lp_[1][1] = lb_[2] * y - la2_ * y2;
            l = shelf(0, l * makeup_ + 0.7f * y2 + bass_[2 * i]);
            r = shelf(1, r * makeup_ + 0.7f * y2 + bass_[2 * i + 1]);
            limit(l, r, outFifo_[2 * i], outFifo_[2 * i + 1]);
        }
    }

    float shelf(int e, float x) {
        const float y = sb_[0] * x + sh_[e][0];
        sh_[e][0] = sb_[1] * x - sa1_ * y + sh_[e][1];
        sh_[e][1] = sb_[2] * x - sa2_ * y;
        return y;
    }

    // look-ahead peak limiter, ceiling -0.5 dBFS; does nothing below it
    void limit(float l, float r, float& ol, float& orr) {
        const float ceil = 0.944f, pk = std::max(std::fabs(l), std::fabs(r));
        const float want = pk > ceil ? ceil / pk : 1.0f;
        if (want <= need_) { need_ = want; hold_ = la_ + 1; }
        else if (hold_ > 0) hold_--;
        else need_ = want;
        if (need_ < g_) g_ += (need_ - g_) * std::min(1.0f, 6.0f / la_);
        else g_ += (need_ - g_) * rel_;
        const float dl = lim_[0].tick(l), dr = lim_[1].tick(r);
        ol = std::max(-ceil, std::min(ceil, dl * g_));
        orr = std::max(-ceil, std::min(ceil, dr * g_));
    }

    int rate_ = 0, inCh_ = 0, B_ = 256, M_ = 512, N_ = 2048, P_ = 1, fdlPos_ = 0, la_ = 64, hold_ = 0;
    bool upmix_ = false, heights_ = false;
    uint32_t mask_ = 0;
    Params params_;
    Fft fft_, sfft_;
    std::vector<Source> src_;
    std::vector<float> gain_, gainT_, win_, hist_, ola_, sll_, srr_, inFifo_, outFifo_, spk_, lfe_, prev_, hop_, bass_;
    std::vector<cf> H_, fdl_, work_, acc_, spec_, slr_;
    size_t outRead_ = 0;
    Allpass ap_[8];
    Delay pre_[8], er_[4], lim_[2];
    float erLp_[2] = {0, 0}, erK_ = 0.4f, rel_ = 0.0002f, g_ = 1, need_ = 1, makeup_ = 0.62f;
    float lb_[3] = {0, 0, 0}, la1_ = 0, la2_ = 0, lp_[2][2] = {{0, 0}, {0, 0}};
    float sb_[3] = {1, 0, 0}, sa1_ = 0, sa2_ = 0, sh_[2][2] = {{0, 0}, {0, 0}};

public:
    void setMakeup(float g) { makeup_ = g; }   // tests / calibration
};

}}  // namespace aura::a360
