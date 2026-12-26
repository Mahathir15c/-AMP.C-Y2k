// AMP.C 9.5 native DSP blocks. Header-only, no Android / Oboe dependency, so everything here is unit-tested on a desktop
// (tools/native-tests/test_dsp.cpp). Real-time rules: process() functions never allocate, lock or block.
// Anything that allocates (prepare / load) must be called from a non-audio thread.
#pragma once
#include <algorithm>
#include <atomic>
#include <cmath>
#include <complex>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace aura {

static constexpr double kPi = 3.14159265358979323846;

// ------------------------------------------------------------------------------------------------
// Radix-2 complex FFT (in place, float). n must be a power of two.
// ------------------------------------------------------------------------------------------------
class Fft {
public:
    void init(int n) {
        n_ = n;
        cs_.resize(n / 2);
        sn_.resize(n / 2);
        for (int i = 0; i < n / 2; i++) {
            cs_[i] = (float)std::cos(2.0 * kPi * i / n);
            sn_[i] = (float)std::sin(2.0 * kPi * i / n);
        }
        rev_.assign(n, 0);
        int bits = 0;
        while ((1 << bits) < n) bits++;
        for (int i = 0; i < n; i++) {
            int r = 0;
            for (int b = 0; b < bits; b++) if (i & (1 << b)) r |= 1 << (bits - 1 - b);
            rev_[i] = r;
        }
    }
    int size() const { return n_; }
    // re/im: n floats each. inverse = true computes the unscaled inverse (caller divides by n).
    void run(float* re, float* im, bool inverse) const {
        for (int i = 0; i < n_; i++) {
            int j = rev_[i];
            if (j > i) { std::swap(re[i], re[j]); std::swap(im[i], im[j]); }
        }
        for (int len = 2; len <= n_; len <<= 1) {
            int half = len >> 1, step = n_ / len;
            for (int i = 0; i < n_; i += len) {
                for (int k = 0; k < half; k++) {
                    float wr = cs_[k * step], wi = inverse ? sn_[k * step] : -sn_[k * step];
                    int a = i + k, b = a + half;
                    float tr = re[b] * wr - im[b] * wi, ti = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - tr; im[b] = im[a] - ti;
                    re[a] += tr; im[a] += ti;
                }
            }
        }
    }
private:
    int n_ = 0;
    std::vector<float> cs_, sn_;
    std::vector<int> rev_;
};

// ------------------------------------------------------------------------------------------------
// Spectrum analyzer: Hann-windowed FFT of the real playback tap -> logarithmic bands, attack / release smoothing and
// peak hold, all time based (independent of the UI frame rate). Output values are 0..1 over [floorDb, ceilDb].
// A full-scale sine reads 0 dBFS in the band that holds it (power summed over the band, divided by the Hann ENBW).
// Runs on the UI thread only; it reads the tap that the audio callback fills. Nothing here is simulated.
// ------------------------------------------------------------------------------------------------
class Spectrum {
public:
    static constexpr int MAXBANDS = 128;

    // Not real-time: call from the UI thread when the stream / settings change.
    void configure(int rate, int fftSize, int bands) {
        fftSize = std::max(256, std::min(16384, fftSize));
        int p = 256;
        while (p < fftSize) p <<= 1;
        fftSize = p;
        bands = std::max(4, std::min(MAXBANDS, bands));
        rate_ = rate; n_ = fftSize; bands_ = bands;
        fft_.init(n_);
        win_.resize(n_);
        for (int i = 0; i < n_; i++) win_[i] = (float)(0.5 - 0.5 * std::cos(2.0 * kPi * i / n_));  // periodic Hann
        re_.assign(n_, 0.f); im_.assign(n_, 0.f); pow_.assign(n_ / 2 + 1, 0.f);
        in_.assign(n_, 0.f);
        fmin_ = 20.0f; fmax_ = std::min(20000.0f, 0.49f * (float)rate);
        // log-spaced band edges
        edges_.resize(bands_ + 1);
        for (int b = 0; b <= bands_; b++) edges_[b] = fmin_ * std::pow(fmax_ / fmin_, (float)b / (float)bands_);
        sm_.assign(bands_, 0.f); pk_.assign(bands_, 0.f); hold_.assign(bands_, 0.f); db_.assign(bands_, floorDb_);
        ready_ = true;
    }
    void setRange(float floorDb, float ceilDb) {
        floorDb_ = floorDb; ceilDb_ = std::max(floorDb + 10.0f, ceilDb);
    }
    void setDynamics(float attackMs, float releaseMs, float peakHoldMs, float peakFallDbPerSec) {
        attackMs_ = std::max(1.0f, attackMs); releaseMs_ = std::max(1.0f, releaseMs);
        holdMs_ = std::max(0.0f, peakHoldMs); fall_ = std::max(1.0f, peakFallDbPerSec);
    }
    // +dB per octave tilt around 1 kHz (4.5 gives the "pink" look many analysers use). 0 = flat / measurement.
    void setTilt(float dbPerOct) { tilt_ = dbPerOct; }
    int fftSize() const { return n_; }
    int bands() const { return bands_; }
    float bandCenter(int b) const { return std::sqrt(edges_[b] * edges_[b + 1]); }
    float bandEdge(int b) const { return edges_[b]; }

    // Latest un-smoothed dBFS of each band (valid after update()).
    const std::vector<float>& rawDb() const { return db_; }

    // mono: the latest fftSize() samples. dt: seconds since the previous call. Returns true when outputs were written.
    bool update(const float* mono, float dt, float* bars, float* peaks) {
        if (!ready_) return false;
        for (int i = 0; i < n_; i++) { re_[i] = mono[i] * win_[i]; im_[i] = 0.f; }
        fft_.run(re_.data(), im_.data(), false);
        const float norm = 1.0f / (1.5f * (float)n_ / 4.0f * (float)n_ / 4.0f);  // Hann: ENBW 1.5, coherent amplitude N/4
        for (int k = 0; k <= n_ / 2; k++) pow_[k] = (re_[k] * re_[k] + im_[k] * im_[k]) * norm;
        const float binHz = (float)rate_ / (float)n_;
        const float ak = 1.0f - std::exp(-dt / (attackMs_ * 0.001f)), rk = 1.0f - std::exp(-dt / (releaseMs_ * 0.001f));
        for (int b = 0; b < bands_; b++) {
            float lo = edges_[b] / binHz, hi = edges_[b + 1] / binHz;
            float p;
            if (hi - lo >= 1.0f) {  // band spans whole bins: sum their power (fractional edge bins weighted)
                int k0 = (int)std::floor(lo + 0.5f), k1 = (int)std::ceil(hi + 0.5f);
                p = 0.f;
                for (int k = std::max(1, k0); k < std::min(k1, n_ / 2); k++) {  // bin k covers [k-0.5, k+0.5) in bin units
                    float w = std::min((float)k + 0.5f, hi) - std::max((float)k - 0.5f, lo);
                    if (w > 0) p += pow_[k] * std::min(1.0f, w);
                }
            } else {  // narrower than a bin (low bands): interpolate the spectrum at the band centre
                float c = 0.5f * (lo + hi);
                int k = std::max(1, std::min(n_ / 2 - 1, (int)std::floor(c)));
                float f = c - (float)k;
                p = pow_[k] * (1.0f - f) + pow_[k + 1] * f;  // bin sample (bass bands narrower than one bin)
            }
            float d = 10.0f * std::log10(p + 1e-20f);
            d += tilt_ * std::log2(bandCenter(b) / 1000.0f);
            db_[b] = d;
            float v = (d - floorDb_) / (ceilDb_ - floorDb_);
            v = v < 0.f ? 0.f : v > 1.f ? 1.f : v;
            sm_[b] += (v - sm_[b]) * (v > sm_[b] ? ak : rk);
            // peak hold: rises immediately, holds, then falls at a fixed dB / s
            if (sm_[b] >= pk_[b]) { pk_[b] = sm_[b]; hold_[b] = holdMs_ * 0.001f; }
            else if (hold_[b] > 0.f) hold_[b] -= dt;
            else pk_[b] = std::max(sm_[b], pk_[b] - fall_ * dt / (ceilDb_ - floorDb_));
            bars[b] = sm_[b]; peaks[b] = pk_[b];
        }
        return true;
    }
private:
    int rate_ = 48000, n_ = 4096, bands_ = 48;
    bool ready_ = false;
    float fmin_ = 20, fmax_ = 20000, floorDb_ = -90.f, ceilDb_ = 0.f;
    float attackMs_ = 12.f, releaseMs_ = 160.f, holdMs_ = 450.f, fall_ = 30.f, tilt_ = 0.f;
    Fft fft_;
    std::vector<float> win_, re_, im_, pow_, in_, edges_, sm_, pk_, hold_, db_;
};

// ------------------------------------------------------------------------------------------------
// ITU-R BS.1770-4 / EBU R128 loudness meter (K-weighting, 400 ms blocks with 75 % overlap, -70 LUFS absolute gate and
// -10 LU relative gate) plus a 4x oversampled true-peak detector. Not for the audio callback (it grows a vector).
// ------------------------------------------------------------------------------------------------
class Loudness {
public:
    void init(int rate, int channels) {
        rate_ = rate; ch_ = std::max(1, std::min(2, channels));
        shelf_ = kShelf(rate); rlb_ = kRlb(rate);
        for (auto& c : st_) std::memset(c, 0, sizeof(c));
        hopN_ = rate / 10; blockN_ = hopN_ * 4;
        ringSq_.assign(blockN_, 0.0);  // per-sample K-weighted power (sum of channels)
        rp_ = 0; fillN_ = 0; sinceHop_ = 0; blocks_.clear(); blocks_.reserve(4096);
        tpMax_ = 0.0; tpInit();
    }
    void push(const float* x, int frames) {
        for (int i = 0; i < frames; i++) {
            double sum = 0.0;
            for (int c = 0; c < ch_; c++) {
                double v = x[i * ch_ + c];
                tpPush(c, (float)v);
                double y = bq(shelf_, st_[c][0], v);
                y = bq(rlb_, st_[c][1], y);
                sum += y * y;
            }
            ringSq_[rp_] = sum; rp_ = (rp_ + 1) % blockN_;
            if (fillN_ < blockN_) fillN_++;
            if (++sinceHop_ >= hopN_) {
                sinceHop_ = 0;
                if (fillN_ >= blockN_) { double s = 0; for (double q : ringSq_) s += q; blocks_.push_back(s / blockN_); }
            }
        }
    }
    static double toLufs(double ms) { return ms > 0 ? -0.691 + 10.0 * std::log10(ms) : -1000.0; }
    double momentary() const { return blocks_.empty() ? -1000.0 : toLufs(blocks_.back()); }
    double shortTerm() const {
        if (blocks_.empty()) return -1000.0;
        size_t n = std::min<size_t>(blocks_.size(), 30);  // 3 s = 30 hops
        double s = 0; for (size_t i = blocks_.size() - n; i < blocks_.size(); i++) s += blocks_[i];
        return toLufs(s / n);
    }
    double integrated() const {
        double s = 0; size_t n = 0;
        for (double b : blocks_) if (toLufs(b) > -70.0) { s += b; n++; }
        if (!n) return -1000.0;
        double rel = toLufs(s / n) - 10.0;
        s = 0; n = 0;
        for (double b : blocks_) if (toLufs(b) > -70.0 && toLufs(b) > rel) { s += b; n++; }
        return n ? toLufs(s / n) : -1000.0;
    }
    // True peak in dBTP (>= sample peak). -1000 for silence.
    double truePeakDb() const { return tpMax_ > 0 ? 20.0 * std::log10(tpMax_) : -1000.0; }
    // Loudness range (LRA, EBU Tech 3342): 10th..95th percentile of gated 3 s short-term values.
    double range() const {
        std::vector<double> st;
        for (size_t i = 29; i < blocks_.size(); i++) { double s = 0; for (size_t j = i - 29; j <= i; j++) s += blocks_[j]; st.push_back(s / 30); }
        std::vector<double> g; double abs = 0; size_t na = 0;
        for (double v : st) if (toLufs(v) > -70.0) { abs += v; na++; }
        if (!na) return 0;
        double rel = toLufs(abs / na) - 20.0;
        for (double v : st) if (toLufs(v) > -70.0 && toLufs(v) > rel) g.push_back(toLufs(v));
        if (g.size() < 2) return 0;
        std::sort(g.begin(), g.end());
        return g[(size_t)(0.95 * (g.size() - 1))] - g[(size_t)(0.10 * (g.size() - 1))];
    }
private:
    struct BQ { double b0, b1, b2, a1, a2; };
    static double bq(const BQ& k, double* z, double x) {  // transposed direct form II
        double y = k.b0 * x + z[0];
        z[0] = k.b1 * x - k.a1 * y + z[1];
        z[1] = k.b2 * x - k.a2 * y;
        return y;
    }
    static BQ kShelf(int fs) {
        const double f0 = 1681.974450955533, G = 3.999843853973347, Q = 0.7071752369554196;
        double K = std::tan(kPi * f0 / fs), Vh = std::pow(10.0, G / 20.0), Vb = std::pow(Vh, 0.4996667741545416);
        double a0 = 1.0 + K / Q + K * K;
        return {(Vh + Vb * K / Q + K * K) / a0, 2.0 * (K * K - Vh) / a0, (Vh - Vb * K / Q + K * K) / a0,
                2.0 * (K * K - 1.0) / a0, (1.0 - K / Q + K * K) / a0};
    }
    static BQ kRlb(int fs) {
        const double f0 = 38.13547087602444, Q = 0.5003270373238773;
        double K = std::tan(kPi * f0 / fs), a0 = 1.0 + K / Q + K * K;
        return {1.0, -2.0, 1.0, 2.0 * (K * K - 1.0) / a0, (1.0 - K / Q + K * K) / a0};
    }
    // 4x polyphase interpolator (48-tap Kaiser-windowed sinc, 12 taps per phase), as in BS.1770 Annex 2.
    void tpInit() {
        for (int p = 0; p < 4; p++)
            for (int t = 0; t < 12; t++) {
                double x = (5.0 + p / 4.0) - t;              // distance from tap t to the interpolated point
                double sinc = std::fabs(x) < 1e-12 ? 1.0 : std::sin(kPi * x) / (kPi * x);
                double w = 0.5 + 0.5 * std::cos(kPi * x / 6.0);  // Hann over +-6 samples
                tp_[p][t] = (float)(sinc * (std::fabs(x) < 6.0 ? w : 0.0));
            }
        std::memset(hist_, 0, sizeof(hist_)); hpos_ = 0;
    }
    void tpPush(int c, float v) {
        // history is a shifting window per channel (12 samples)
        float* h = hist_[c];
        for (int i = 0; i < 11; i++) h[i] = h[i + 1];
        h[11] = v;
        double a = std::fabs(v); if (a > tpMax_) tpMax_ = a;
        for (int p = 1; p < 4; p++) {
            double s = 0; for (int t = 0; t < 12; t++) s += (double)h[t] * tp_[p][t];
            if (std::fabs(s) > tpMax_) tpMax_ = std::fabs(s);
        }
    }
    int rate_ = 48000, ch_ = 2, hopN_ = 4800, blockN_ = 19200, rp_ = 0, fillN_ = 0, sinceHop_ = 0, hpos_ = 0;
    BQ shelf_{}, rlb_{};
    double st_[2][2][2] = {};
    std::vector<double> ringSq_, blocks_;
    float tp_[4][12] = {}, hist_[2][12] = {};
    double tpMax_ = 0.0;
};

// ------------------------------------------------------------------------------------------------
// Normalisation gain: ReplayGain (track / album, reference -18 LUFS) or EBU R128 (-23 LUFS), with optional clip prevention.
// Pure function so it can be unit-tested; the result is applied by Core as a smoothed gain.
// ------------------------------------------------------------------------------------------------
struct NormInput {
    bool haveGain = false;     // a gain value is known (tag or measurement)
    double gainDb = 0.0;       // ReplayGain gain (to -18 LUFS) or, if fromLufs, nothing
    bool haveLoudness = false; // measured integrated loudness
    double lufs = -23.0;
    double targetLufs = -18.0; // -18 ReplayGain 2 / -23 EBU R128 / user value
    double peakLin = 0.0;      // true or sample peak of the track (linear, 0 = unknown)
    double preampDb = 0.0;
    double ceilingDb = -1.0;   // clip prevention ceiling (dBFS / dBTP)
    bool preventClip = true;
    bool allowBoost = true;    // false: never amplify (gain capped at 0 dB)
};
inline double normGainDb(const NormInput& in, bool* clipLimited = nullptr) {
    double g = 0.0;
    if (in.haveLoudness) g = in.targetLufs - in.lufs;
    else if (in.haveGain) g = in.gainDb;
    else { if (clipLimited) *clipLimited = false; return 0.0; }
    g += in.preampDb;
    if (!in.allowBoost && g > 0.0) g = 0.0;
    bool lim = false;
    if (in.preventClip && in.peakLin > 0.0) {
        double room = in.ceilingDb - 20.0 * std::log10(in.peakLin);  // gain that would put the peak exactly at the ceiling
        if (g > room) { g = room; lim = true; }
    }
    if (clipLimited) *clipLimited = lim;
    return g;
}

// ------------------------------------------------------------------------------------------------
// Look-ahead true-peak limiter. 4x oversampled peak detection, sliding-minimum + moving-average gain smoothing (the
// ceiling is honoured without hard clipping), release smoothing. Delay = latency() frames. Bit-exact (gain 1.0) when the
// signal never exceeds the ceiling. ch is 1 or 2 (or more, linked).
// ------------------------------------------------------------------------------------------------
class TruePeakLimiter {
public:
    static constexpr int MAXCH = 2, TAPS = 48, T = TAPS / 2;
    void prepare(int rate, int ch, double ceilingDb, double releaseMs) {  // not real-time
        ch_ = std::max(1, std::min(MAXCH, ch));
        L_ = std::max(8, (int)std::ceil(0.0015 * rate));
        DL_ = L_ + T - 1;   // audio delay: ramp length plus the position of the interpolated inter-sample peaks
        W_ = DL_ + 1;       // sliding-minimum window, wide enough to cover a sample and its inter-sample peaks
        rate_ = rate;
        setCeilingDb(ceilingDb); setReleaseMs(releaseMs);
        ceil_ = ceilA_.load(); rel_ = relA_.load();
        // Oversampling factor of the peak detector: 8x up to 64 kHz, 4x up to 128 kHz, 2x above (inter-sample error shrinks with rate).
        ovs_ = rate <= 64000 ? 8 : rate <= 128000 ? 4 : 2;
        // polyphase interpolator: Kaiser (beta 6, 48 taps) windowed sinc, point at history index (T-1) + p/ovs
        auto i0 = [](double x) { double s = 1, t = 1; for (int k = 1; k < 30; k++) { t *= (x / (2.0 * k)) * (x / (2.0 * k)); s += t; } return s; };
        const double beta = 6.0, i0b = i0(beta);
        for (int p = 0; p < ovs_; p++)
            for (int t = 0; t < TAPS; t++) {
                double x = (T - 1.0 + (double)p / ovs_) - t, r = x / T;
                double sinc = std::fabs(x) < 1e-12 ? 1.0 : std::sin(kPi * x) / (kPi * x);
                double w = std::fabs(r) < 1.0 ? i0(beta * std::sqrt(1.0 - r * r)) / i0b : 0.0;
                tp_[p][t] = (float)(sinc * w);
            }
        bound_ = 1.f;
        for (int p = 1; p < ovs_; p++) { float a = 0.f; for (int t = 0; t < TAPS; t++) a += std::fabs(tp_[p][t]); bound_ = std::max(bound_, a); }
        delay_.assign((size_t)DL_ * ch_, 0.f);
        hist_.assign((size_t)2 * TAPS * ch_, 0.f);
        avg_.assign(L_, 1.f);
        dq_.assign(W_ + 1, 0); dqI_.assign(W_ + 1, 0);  // monotonic deque (values / indexes), ring
        reset();
    }
    void reset() {
        std::fill(delay_.begin(), delay_.end(), 0.f); std::fill(hist_.begin(), hist_.end(), 0.f);
        std::fill(avg_.begin(), avg_.end(), 1.f);
        dh_ = dt_ = 0; n_ = 0; dpos_ = 0; hpos_ = 0; avgSum_ = (double)L_; avgPos_ = 0; gOut_ = 1.f; minGain_ = 1.f;
    }
    /** og63: reset() and fill the delay line with the first frame of the incoming block, so switching the limiter on in the middle of a
     *  running stream repeats one sample for ~2 ms instead of inserting silence (no click). */
    void prime(const float* firstFrame) {
        reset();
        for (int i = 0; i < DL_; i++) for (int c = 0; c < ch_; c++) delay_[(size_t)i * ch_ + c] = firstFrame[c];
    }
    // Safe from any thread while the stream runs; picked up at the start of the next process() call.
    void setCeilingDb(double db) { ceilA_.store((float)std::pow(10.0, std::min(0.0, db) / 20.0)); }
    void setReleaseMs(double ms) { relA_.store(1.0f - std::exp(-1.0f / (float)(std::max(1.0, ms) * 0.001 * rate_))); }
    int latency() const { return DL_; }
    float minGain() const { return minGain_; }   // lowest gain applied since last reading (1 = untouched)
    float takeMinGain() { float g = minGain_; minGain_ = 1.f; return g; }

    void process(float* d, int frames) {
        ceil_ = ceilA_.load(std::memory_order_relaxed); rel_ = relA_.load(std::memory_order_relaxed);
        for (int i = 0; i < frames; i++) {
            float* in = d + i * ch_;
            // 1) oversampled peak of the newest history window (history stored twice so every window is contiguous)
            float pk = 0.f;
            hpos_ = (hpos_ + 1) % TAPS;
            for (int c = 0; c < ch_; c++) {
                float* h = &hist_[(size_t)c * 2 * TAPS];
                h[hpos_] = in[c]; h[hpos_ + TAPS] = in[c];
                const float* w = h + hpos_ + 1;  // oldest .. newest
                pk = std::max(pk, std::fabs(in[c]));
                // cheap exit: if even the worst-case interpolation gain cannot reach the ceiling, skip the filters
                float hm = 0.f; for (int t = 0; t < TAPS; t++) hm = std::max(hm, std::fabs(w[t]));
                if (hm * bound_ <= ceil_) continue;
                for (int p = 1; p < ovs_; p++) {
                    float s = 0.f; const float* k = tp_[p];
                    for (int t = 0; t < TAPS; t++) s += w[t] * k[t];
                    pk = std::max(pk, std::fabs(s));
                }
            }
            float req = pk > ceil_ ? ceil_ / pk : 1.f;
            // 2) sliding minimum over the last W requirements (monotonic deque)
            const int cap = W_ + 1;
            while (dh_ != dt_ && dq_[(dt_ + cap - 1) % cap] >= req) dt_ = (dt_ + cap - 1) % cap;
            dq_[dt_] = req; dqI_[dt_] = n_; dt_ = (dt_ + 1) % cap;
            while (dqI_[dh_] <= n_ - W_) dh_ = (dh_ + 1) % cap;
            float mn = dq_[dh_];
            // 3) moving average of the minimum over L samples (linear gain ramps)
            avgSum_ += (double)mn - (double)avg_[avgPos_];
            avg_[avgPos_] = mn; avgPos_ = (avgPos_ + 1) % L_;
            float g = (float)(avgSum_ / L_);
            if (g > 1.f) g = 1.f;
            // 4) release: gain may fall instantly (g is already smooth) but returns slowly
            if (g < gOut_) gOut_ = g; else gOut_ += (g - gOut_) * rel_;
            if (gOut_ > 1.f - 1e-7f) gOut_ = 1.f;
            // 5) delayed audio * gain
            for (int c = 0; c < ch_; c++) {
                float* slot = &delay_[(size_t)dpos_ * ch_ + c];
                float x = *slot;
                *slot = in[c];
                in[c] = gOut_ == 1.f ? x : x * gOut_;
            }
            dpos_ = (dpos_ + 1) % DL_;
            if (gOut_ < minGain_) minGain_ = gOut_;
            n_++;
        }
    }
private:
    std::atomic<float> ceilA_{0.891f}, relA_{0.001f};
    int rate_ = 48000;
    int ch_ = 2, L_ = 72, W_ = 88, DL_ = 87, dh_ = 0, dt_ = 0, dpos_ = 0, hpos_ = 0, avgPos_ = 0;
    long long n_ = 0;
    float ceil_ = 0.891f, rel_ = 0.001f, gOut_ = 1.f, minGain_ = 1.f;
    double avgSum_ = 72.0;
    float tp_[8][TAPS] = {};
    float bound_ = 3.f;   // worst-case |interpolated| / max|history| of the filters above
    int ovs_ = 4;
    std::vector<float> delay_, hist_, avg_, dq_;
    std::vector<long long> dqI_;
};

// ------------------------------------------------------------------------------------------------
// Stereo DSP: pre-gain, balance, width (mid/side), mono, channel swap, polarity, crossfeed. All neutral by default;
// active() is false for neutral settings so the signal is then not touched at all.
// ------------------------------------------------------------------------------------------------
struct StereoParams {
    float preDb = 0.f, balance = 0.f /* -1 left .. +1 right */, width = 1.f /* 0 mono .. 2 wide */, crossfeed = 0.f /* 0..1 */;
    bool mono = false, swap = false, invL = false, invR = false;
    bool active() const {
        return preDb != 0.f || balance != 0.f || width != 1.f || crossfeed > 0.f || mono || swap || invL || invR;
    }
};
class StereoDsp {
public:
    void prepare(int rate) {  // not real-time
        rate_ = rate;
        lpK_ = 1.0f - std::exp(-2.0f * (float)kPi * 700.0f / (float)rate);  // 700 Hz one-pole low-pass on the crossed signal
        dN_ = std::max(1, (int)std::lround(0.00027 * rate));               // ~0.27 ms inter-aural delay
        dl_.assign(dN_, 0.f); dr_.assign(dN_, 0.f); dp_ = 0; lpL_ = lpR_ = 0.f;
    }
    // 10.9: clears the cross-feed delay lines and filters (parameters are kept)
    void resetState() { std::fill(dl_.begin(), dl_.end(), 0.f); std::fill(dr_.begin(), dr_.end(), 0.f); dp_ = 0; lpL_ = lpR_ = 0.f; }
    void set(const StereoParams& p) {
        lock(); pend_ = p; gen_.fetch_add(1, std::memory_order_release); unlock();
    }
    void refresh() {
        uint32_t g = gen_.load(std::memory_order_acquire);
        if (g == seen_ || !tryLock()) return;
        cur_ = pend_; seen_ = gen_.load(std::memory_order_relaxed); unlock();
    }
    bool active() const { return cur_.active(); }
    void process(float* d, int frames) {  // stereo interleaved
        const StereoParams& p = cur_;
        if (!p.active()) return;
        const float pre = std::pow(10.0f, p.preDb / 20.0f);
        const float gl = p.balance > 0 ? 1.f - p.balance : 1.f, gr = p.balance < 0 ? 1.f + p.balance : 1.f;
        const float cf = 0.5f * p.crossfeed, direct = 1.0f / (1.0f + cf);
        for (int i = 0; i < frames; i++) {
            float l = d[2 * i], r = d[2 * i + 1];
            if (p.swap) std::swap(l, r);
            if (p.invL) l = -l;
            if (p.invR) r = -r;
            if (p.mono) { l = r = 0.5f * (l + r); }
            else if (p.width != 1.f) { float m = 0.5f * (l + r), s = 0.5f * (l - r) * p.width; l = m + s; r = m - s; }
            if (p.crossfeed > 0.f) {
                float xl = dl_[dp_], xr = dr_[dp_];              // delayed copies
                dl_[dp_] = l; dr_[dp_] = r; dp_ = (dp_ + 1) % dN_;
                lpL_ += (xr - lpL_) * lpK_;                      // right ear signal reaching the left ear
                lpR_ += (xl - lpR_) * lpK_;
                float nl = (l + cf * lpL_) * direct, nr = (r + cf * lpR_) * direct;
                l = nl; r = nr;
            }
            d[2 * i] = l * pre * gl;
            d[2 * i + 1] = r * pre * gr;
        }
    }
private:
    void lock() { while (lk_.exchange(true, std::memory_order_acquire)) std::this_thread::yield(); }
    bool tryLock() { return !lk_.exchange(true, std::memory_order_acquire); }
    void unlock() { lk_.store(false, std::memory_order_release); }
    int rate_ = 48000, dN_ = 13, dp_ = 0;
    float lpK_ = 0.08f, lpL_ = 0.f, lpR_ = 0.f;
    std::vector<float> dl_, dr_;
    StereoParams cur_, pend_;
    std::atomic<bool> lk_{false};
    std::atomic<uint32_t> gen_{0};
    uint32_t seen_ = 0;
};

// ------------------------------------------------------------------------------------------------
// WAV impulse-response parser (PCM 8/16/24/32, float32/64, WAVE_FORMAT_EXTENSIBLE) and a windowed-sinc resampler.
// ------------------------------------------------------------------------------------------------
struct IrData {
    int rate = 0;
    std::vector<std::vector<float>> ch;  // per channel samples
    std::string error;
};
inline IrData parseWavIr(const uint8_t* p, size_t n) {
    IrData ir;
    auto u16 = [&](size_t o) { return (uint32_t)p[o] | ((uint32_t)p[o + 1] << 8); };
    auto u32 = [&](size_t o) { return u16(o) | (u16(o + 2) << 16); };
    if (n < 44 || std::memcmp(p, "RIFF", 4) || std::memcmp(p + 8, "WAVE", 4)) { ir.error = "not a RIFF/WAVE file"; return ir; }
    size_t pos = 12; uint32_t fmt = 0, chn = 0, rate = 0, bits = 0; bool haveFmt = false;
    const uint8_t* data = nullptr; size_t dlen = 0;
    while (pos + 8 <= n) {
        uint32_t sz = u32(pos + 4);
        if (!std::memcmp(p + pos, "fmt ", 4) && pos + 8 + 16 <= n) {
            fmt = u16(pos + 8); chn = u16(pos + 10); rate = u32(pos + 12); bits = u16(pos + 22); haveFmt = true;
            if (fmt == 0xFFFE && sz >= 40 && pos + 8 + 26 <= n) fmt = u16(pos + 8 + 24);  // sub-format GUID first word
        } else if (!std::memcmp(p + pos, "data", 4)) {
            data = p + pos + 8; dlen = std::min<size_t>(sz, n - pos - 8); break;
        }
        pos += 8 + (size_t)sz + (sz & 1);
    }
    if (!haveFmt || !data) { ir.error = "missing fmt or data chunk"; return ir; }
    if (chn < 1 || chn > 2) { ir.error = "only mono or stereo impulse responses are supported"; return ir; }
    if (rate < 8000 || rate > 768000) { ir.error = "unsupported sample rate"; return ir; }
    bool isFloat = fmt == 3;
    if (!((fmt == 1 && (bits == 8 || bits == 16 || bits == 24 || bits == 32)) || (isFloat && (bits == 32 || bits == 64)))) {
        ir.error = "unsupported sample format"; return ir;
    }
    size_t bps = bits / 8, frames = dlen / (bps * chn);
    if (frames < 1) { ir.error = "empty impulse response"; return ir; }
    ir.rate = (int)rate; ir.ch.assign(chn, std::vector<float>(frames));
    for (size_t f = 0; f < frames; f++)
        for (uint32_t c = 0; c < chn; c++) {
            const uint8_t* s = data + (f * chn + c) * bps; float v;
            if (isFloat && bits == 32) { float x; std::memcpy(&x, s, 4); v = x; }
            else if (isFloat) { double x; std::memcpy(&x, s, 8); v = (float)x; }
            else if (bits == 8) v = ((int)s[0] - 128) / 128.0f;
            else if (bits == 16) v = (int16_t)(s[0] | (s[1] << 8)) / 32768.0f;
            else if (bits == 24) { int32_t x = (s[0] << 8) | (s[1] << 16) | ((uint32_t)s[2] << 24); v = (x >> 8) / 8388608.0f; }
            else { int32_t x = (int32_t)((uint32_t)s[0] | ((uint32_t)s[1] << 8) | ((uint32_t)s[2] << 16) | ((uint32_t)s[3] << 24)); v = (float)(x / 2147483648.0); }
            ir.ch[c][f] = std::isfinite(v) ? v : 0.0f;   // checked after conversion: a huge float64 becomes inf as float
        }
    return ir;
}
// dcPreserve: keep the sum of the samples (frequency response) as needed for impulse responses; false keeps the sample amplitude.
inline std::vector<float> resampleSinc(const std::vector<float>& in, int from, int to, bool dcPreserve = false) {
    if (from == to || in.empty()) return in;
    const double ratio = (double)to / from, cutoff = std::min(1.0, ratio), half = 24.0;  // 24 zero crossings each side
    const double scale = dcPreserve ? 1.0 / ratio : 1.0;
    size_t outN = (size_t)std::ceil(in.size() * ratio);
    std::vector<float> out(outN);
    for (size_t o = 0; o < outN; o++) {
        double t = o / ratio; long c = (long)std::floor(t); double s = 0;
        for (long k = c - (long)half + 1; k <= c + (long)half; k++) {
            if (k < 0 || k >= (long)in.size()) continue;
            double x = (t - k) * cutoff;
            double sinc = std::fabs(x) < 1e-12 ? 1.0 : std::sin(kPi * x) / (kPi * x);
            double w = 0.5 + 0.5 * std::cos(kPi * (t - k) / half);
            s += in[k] * sinc * w * cutoff * scale;
        }
        out[o] = (float)s;
    }
    return out;
}

// ------------------------------------------------------------------------------------------------
// Uniform-partition FFT convolver (overlap-save), stereo. Fixed latency = block() frames. load() is not real-time and
// publishes a fully built state that the audio thread picks up between blocks; process() never allocates.
// ------------------------------------------------------------------------------------------------
class Convolver {
public:
    static constexpr int BLOCK = 256;
    static constexpr size_t MAXIR = 1u << 18;  // 262144 frames per channel

    struct Info { bool ok = false; std::string text; int irRate = 0, irFrames = 0, usedFrames = 0, partitions = 0; double gainDb = 0; bool truncated = false, resampled = false; };

    // Non-real-time. irChannels: 1 or 2 channels at irRate. normalize: scale so the peak of |H(f)| is at most 0 dB.
    Info load(const IrData& ir, int streamRate, bool normalize, float extraGainDb) {
        Info info;
        if (!ir.error.empty() || ir.ch.empty()) { info.text = ir.error.empty() ? "no data" : ir.error; return info; }
        info.irRate = ir.rate; info.irFrames = (int)ir.ch[0].size();
        auto st = std::make_shared<State>();
        std::vector<std::vector<float>> chans;
        for (size_t c = 0; c < ir.ch.size(); c++) {
            std::vector<float> v;
            if (ir.rate == streamRate) {
                v = ir.ch[c];
            } else {
                // Only the first MAXIR output frames are kept, so resample only the input they can see. The sinc reaches
                // 24 input samples ahead; the margin keeps those outputs identical and the result still longer than MAXIR.
                const size_t need = (size_t)std::ceil((double)(MAXIR + 1) * ir.rate / streamRate) + 32;
                v = ir.ch[c].size() > need
                    ? resampleSinc(std::vector<float>(ir.ch[c].begin(), ir.ch[c].begin() + need), ir.rate, streamRate, true)
                    : resampleSinc(ir.ch[c], ir.rate, streamRate, true);
            }
            if (ir.rate != streamRate) info.resampled = true;
            if (v.size() > MAXIR) {
                info.truncated = true;
                size_t fade = MAXIR / 20;
                for (size_t i = 0; i < fade; i++) v[MAXIR - fade + i] *= (float)(0.5 + 0.5 * std::cos(kPi * i / fade));
                v.resize(MAXIR);
            }
            chans.push_back(std::move(v));
        }
        if (chans.size() == 1) chans.push_back(chans[0]);
        size_t len = std::max(chans[0].size(), chans[1].size());
        info.usedFrames = (int)len;
        st->parts = (int)((len + BLOCK - 1) / BLOCK);
        info.partitions = st->parts;
        st->fft.init(2 * BLOCK);
        // Input and IR are real, so bins above N/2 mirror the lower ones: only 0..N/2 are stored and multiplied.
        const int N = 2 * BLOCK, bins = BLOCK + 1;
        double maxMag = 0.0;
        for (int c = 0; c < 2; c++) {
            st->hre[c].assign((size_t)st->parts * bins, 0.f); st->him[c].assign((size_t)st->parts * bins, 0.f);
            for (int p = 0; p < st->parts; p++) {
                std::vector<float> re(N, 0.f), im(N, 0.f);
                for (int i = 0; i < BLOCK; i++) { size_t k = (size_t)p * BLOCK + i; if (k < chans[c].size()) re[i] = chans[c][k]; }
                st->fft.run(re.data(), im.data(), false);
                std::copy(re.begin(), re.begin() + bins, st->hre[c].begin() + (size_t)p * bins);
                std::copy(im.begin(), im.begin() + bins, st->him[c].begin() + (size_t)p * bins);
            }
        }
        // peak of |H(f)| over the whole IR (zero padded FFT of the full response)
        {
            int M = 1; while ((size_t)M < len * 2) M <<= 1; M = std::max(M, 1024);
            Fft big; big.init(M);
            for (int c = 0; c < 2; c++) {
                std::vector<float> re(M, 0.f), im(M, 0.f);
                for (size_t i = 0; i < chans[c].size(); i++) re[i] = chans[c][i];
                big.run(re.data(), im.data(), false);
                for (int k = 0; k <= M / 2; k++) maxMag = std::max(maxMag, std::sqrt((double)re[k] * re[k] + (double)im[k] * im[k]));
            }
        }
        double scale = std::pow(10.0, extraGainDb / 20.0);
        if (normalize && maxMag > 1.0) scale /= maxMag;
        st->scale = (float)scale;
        info.gainDb = 20.0 * std::log10(scale);
        for (int c = 0; c < 2; c++) {
            for (auto& v : st->hre[c]) v *= st->scale;
            for (auto& v : st->him[c]) v *= st->scale;
            st->fdlRe[c].assign((size_t)st->parts * bins, 0.f); st->fdlIm[c].assign((size_t)st->parts * bins, 0.f);
            st->in[c].assign(BLOCK, 0.f); st->prev[c].assign(BLOCK, 0.f); st->out[c].assign(BLOCK, 0.f);
        }
        st->accRe.assign(N, 0.f); st->accIm.assign(N, 0.f); st->tre.assign(N, 0.f); st->tim.assign(N, 0.f);   // FFT work buffers: full size
        info.ok = true;
        info.text = "ok";
        lock();
        retired_.push_back(std::move(pending_));  // freed here, on the loading thread, never on the audio thread
        if (retired_.size() > 4) retired_.erase(retired_.begin());
        pending_ = st; enabledReq_ = true;
        gen_.fetch_add(1, std::memory_order_release);
        unlock();
        return info;
    }
    void clear() {
        lock(); retired_.push_back(std::move(pending_)); pending_.reset(); gen_.fetch_add(1, std::memory_order_release); unlock();
    }
    void refresh() {
        uint32_t g = gen_.load(std::memory_order_acquire);
        if (g == seen_ || !tryLock()) return;
        std::swap(cur_, pending_);          // old state travels back into pending_ -> retired_ on the next load (non-RT)
        seen_ = gen_.load(std::memory_order_relaxed);
        unlock();
    }
    bool active() const { return cur_ != nullptr && enabled_.load(std::memory_order_relaxed); }
    void setEnabled(bool e) { enabled_.store(e); }
    int latency() const { return BLOCK; }
    // 10.9: clears the input / output / frequency-delay-line history of the loaded impulse response (the IR itself is kept)
    void resetState() {
        State* s = cur_.get();
        if (!s) return;
        s->fill = 0; s->fdlPos = 0;
        for (int c = 0; c < 2; c++) {
            std::fill(s->in[c].begin(), s->in[c].end(), 0.f); std::fill(s->prev[c].begin(), s->prev[c].end(), 0.f); std::fill(s->out[c].begin(), s->out[c].end(), 0.f);
            std::fill(s->fdlRe[c].begin(), s->fdlRe[c].end(), 0.f); std::fill(s->fdlIm[c].begin(), s->fdlIm[c].end(), 0.f);
        }
    }
    void process(float* d, int frames) {  // stereo interleaved, in place
        State* s = cur_.get();
        if (!s || !enabled_.load(std::memory_order_relaxed)) return;
        for (int i = 0; i < frames; i++) {
            for (int c = 0; c < 2; c++) { float x = d[2 * i + c]; d[2 * i + c] = s->out[c][s->fill]; s->in[c][s->fill] = x; }
            if (++s->fill == BLOCK) { block(*s); s->fill = 0; }
        }
    }
private:
    struct State {
        Fft fft;
        int parts = 0, fill = 0, fdlPos = 0;
        float scale = 1.f;
        std::vector<float> hre[2], him[2], fdlRe[2], fdlIm[2], in[2], prev[2], out[2], accRe, accIm, tre, tim;
    };
    static void mulAdd(float* __restrict ar, float* __restrict ai, const float* __restrict xr, const float* __restrict xi,
                       const float* __restrict hr, const float* __restrict hi, int n) {
        for (int k = 0; k < n; k++) { ar[k] += xr[k] * hr[k] - xi[k] * hi[k]; ai[k] += xr[k] * hi[k] + xi[k] * hr[k]; }
    }
    void block(State& s) {
        const int N = 2 * BLOCK, bins = BLOCK + 1;
        s.fdlPos = (s.fdlPos + s.parts - 1) % s.parts;  // newest spectrum goes to slot fdlPos, older ones follow
        for (int c = 0; c < 2; c++) {
            for (int i = 0; i < BLOCK; i++) { s.tre[i] = s.prev[c][i]; s.tre[BLOCK + i] = s.in[c][i]; s.tim[i] = s.tim[BLOCK + i] = 0.f; }
            std::copy(s.in[c].begin(), s.in[c].end(), s.prev[c].begin());
            s.fft.run(s.tre.data(), s.tim.data(), false);
            std::copy(s.tre.begin(), s.tre.begin() + bins, s.fdlRe[c].begin() + (size_t)s.fdlPos * bins);
            std::copy(s.tim.begin(), s.tim.begin() + bins, s.fdlIm[c].begin() + (size_t)s.fdlPos * bins);
            std::fill(s.accRe.begin(), s.accRe.end(), 0.f); std::fill(s.accIm.begin(), s.accIm.end(), 0.f);
            for (int p = 0; p < s.parts; p++) {
                const size_t x = (size_t)((s.fdlPos + p) % s.parts) * bins, h = (size_t)p * bins;
                mulAdd(s.accRe.data(), s.accIm.data(), &s.fdlRe[c][x], &s.fdlIm[c][x], &s.hre[c][h], &s.him[c][h], bins);
            }
            for (int k = bins; k < N; k++) { s.accRe[k] = s.accRe[N - k]; s.accIm[k] = -s.accIm[N - k]; }
            s.fft.run(s.accRe.data(), s.accIm.data(), true);
            const float inv = 1.0f / (float)N;
            for (int i = 0; i < BLOCK; i++) s.out[c][i] = s.accRe[BLOCK + i] * inv;  // overlap-save: keep the last BLOCK samples
        }
    }
    void lock() { while (lk_.exchange(true, std::memory_order_acquire)) std::this_thread::yield(); }
    bool tryLock() { return !lk_.exchange(true, std::memory_order_acquire); }
    void unlock() { lk_.store(false, std::memory_order_release); }
    std::shared_ptr<State> cur_, pending_;
    std::vector<std::shared_ptr<State>> retired_;
    std::atomic<bool> lk_{false}, enabled_{true};
    std::atomic<uint32_t> gen_{0};
    uint32_t seen_ = 0;
    bool enabledReq_ = false;
};

}  // namespace aura
