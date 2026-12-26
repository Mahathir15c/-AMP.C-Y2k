// AMP.C 15.8 (og63): wet level is now normalised against decay / size / damping (it used to grow 5x with long decays and clip the
// output = the crackle in Hall / Cathedral), tank reads use 4-point Hermite interpolation, pre-delay is fractional and smoothed.
// AMP.C 15.6 Reverb: 8-line feedback delay network (Jot style) with a Householder feedback matrix, two-band decay control
// (bass / mid / treble RT60), modulated delay lines, input diffusion, pre-delay, early reflections, wet low-cut / high-cut and
// stereo width. Header-only, Oboe-free, host-testable. Works at any sample rate (44.1 kHz ... 768 kHz): all times are in seconds.
// Real-time rules: no allocation, no locks that can block, no I/O inside process(). Parameters travel through a Mailbox.
#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>
#include "aura_fx.h"

namespace aura {

struct ReverbParams {
    static constexpr int FLOATS = 13;
    bool on = false;
    float mix = 0.25f;      // 0..1, equal-power dry / wet
    float preMs = 20.f;     // 0..250
    float decay = 2.0f;     // mid RT60 in seconds, 0.2..15
    float size = 1.0f;      // 0.5..2: scales every delay line
    float damp = 0.5f;      // 0..1: treble decays faster
    float lowRt = 1.0f;     // 0.3..2: bass decay multiplier
    float diff = 0.7f;      // 0..1 input diffusion
    float mod = 0.3f;       // 0..1 delay modulation (removes metallic ringing)
    float early = 0.5f;     // 0..1 early reflections level
    float width = 1.0f;     // 0..1.5 wet stereo width
    float lowCut = 80.f, highCut = 12000.f;
    static float clamp(float v, float lo, float hi) { return !(v == v) ? lo : v < lo ? lo : v > hi ? hi : v; }
    // [on, mix, preMs, decay, size, damp, lowRt, diff, mod, early, width, lowCut, highCut]
    static ReverbParams fromArray(const float* a, int n) {
        ReverbParams p;
        if (n < FLOATS) return p;
        p.on = a[0] > 0.5f;
        p.mix = clamp(a[1], 0.f, 1.f); p.preMs = clamp(a[2], 0.f, 250.f); p.decay = clamp(a[3], 0.2f, 15.f);
        p.size = clamp(a[4], 0.5f, 2.f); p.damp = clamp(a[5], 0.f, 1.f); p.lowRt = clamp(a[6], 0.3f, 2.f);
        p.diff = clamp(a[7], 0.f, 1.f); p.mod = clamp(a[8], 0.f, 1.f); p.early = clamp(a[9], 0.f, 1.f);
        p.width = clamp(a[10], 0.f, 1.5f); p.lowCut = clamp(a[11], 20.f, 600.f); p.highCut = clamp(a[12], 2000.f, 20000.f);
        return p;
    }
};

class ReverbDsp {
public:
    void prepare(int rate) {   // not real-time
        rate_ = rate;
        const double r = (double)rate;
        preCap_ = (int)(0.26 * r) + 4;
        preL_.assign((size_t)preCap_, 0.f); preR_.assign((size_t)preCap_, 0.f);
        erCap_ = (int)(0.30 * r) + 8;
        er_.assign((size_t)erCap_, 0.f);
        static const double baseMs[N] = {31.7, 37.3, 41.9, 47.1, 53.3, 59.9, 67.1, 73.7};
        for (int i = 0; i < N; i++) {
            base_[i] = (float)(baseMs[i] * 0.001 * r);
            cap_[i] = (int)(baseMs[i] * 0.001 * r * 2.05) + (int)(0.002 * r) + 16;
            line_[i].assign((size_t)cap_[i], 0.f);
        }
        static const double apL[4] = {4.2, 6.9, 10.4, 14.7}, apR[4] = {4.9, 7.7, 11.3, 15.9};
        for (int i = 0; i < 4; i++) {
            apBL_[i].assign((size_t)std::max(4, (int)(apL[i] * 0.001 * r)), 0.f);
            apBR_[i].assign((size_t)std::max(4, (int)(apR[i] * 0.001 * r)), 0.f);
        }
        kX_ = 1.f - std::exp(-2.f * (float)M_PI * 1200.f / (float)rate);
        static const float lf[N] = {0.11f, 0.17f, 0.23f, 0.31f, 0.13f, 0.19f, 0.29f, 0.37f};
        for (int i = 0; i < N; i++) lfoInc_[i] = lf[i] / (float)rate;
        resetState();
    }
    void resetState() {
        std::fill(preL_.begin(), preL_.end(), 0.f); std::fill(preR_.begin(), preR_.end(), 0.f); preW_ = 0;
        std::fill(er_.begin(), er_.end(), 0.f); erW_ = 0;
        for (int i = 0; i < N; i++) { std::fill(line_[i].begin(), line_[i].end(), 0.f); w_[i] = 0; lp_[i] = 0.f; lfo_[i] = (float)i / (float)N; lenCur_[i] = 0.f; }
        for (int i = 0; i < 4; i++) {
            std::fill(apBL_[i].begin(), apBL_[i].end(), 0.f); std::fill(apBR_[i].begin(), apBR_[i].end(), 0.f); apPL_[i] = apPR_[i] = 0;
        }
        hpL_[0] = hpL_[1] = hpR_[0] = hpR_[1] = lpL_[0] = lpL_[1] = lpR_[0] = lpR_[1] = 0.f;
        hpIL_[0] = hpIL_[1] = hpIR_[0] = hpIR_[1] = 0.f;
        flip_ = 1.f; mixCur_ = 0.f; started_ = false; wnCur_ = 0.f; preCur_ = -1.f;
    }
    void set(const ReverbParams& p) { box_.post(p); }
    void refresh() { box_.fetch(cur_); }
    bool active() const { return cur_.on || mixCur_ > 0.0008f; }

    // In-place, interleaved stereo.
    void process(float* d, int frames) {
        if (rate_ <= 0 || frames <= 0) return;
        const ReverbParams& p = cur_;
        const float r = (float)rate_;
        const float mixT = p.on ? p.mix : 0.f;
        if (!started_) { for (int i = 0; i < N; i++) lenCur_[i] = base_[i] * p.size; started_ = true; }
        const float preT = std::min((float)(preCap_ - 3), p.preMs * 0.001f * r);
        if (preCur_ < 0.f) preCur_ = preT;
        const float wnT = wetNorm(p);
        if (wnCur_ <= 0.f) wnCur_ = wnT;
        const float aG = 0.30f + 0.42f * p.diff;
        const float kLo = 1.f - std::exp(-2.f * (float)M_PI * p.lowCut / r), kHi = 1.f - std::exp(-2.f * (float)M_PI * std::min(p.highCut, 0.45f * r) / r);
        const float rtLo = std::max(0.1f, p.decay * p.lowRt), rtMid = p.decay, rtHi = std::max(0.08f, p.decay * (1.f - 0.92f * p.damp));
        (void)rtMid;
        const float modD = p.mod * 0.0005f * r;       // peak delay modulation in samples
        const float cw = std::cos(p.mix * (float)M_PI * 0.5f), sw = std::sin(p.mix * (float)M_PI * 0.5f);
        (void)cw; (void)sw;
        // early reflection taps (seconds scaled by size)
        static const float tL[NT] = {5.3f, 8.9f, 13.7f, 17.9f, 23.1f, 29.3f, 36.7f, 44.9f};
        static const float tR[NT] = {6.7f, 10.3f, 15.1f, 20.9f, 26.3f, 33.1f, 40.3f, 49.7f};
        static const float tg[NT] = {0.90f, -0.80f, 0.70f, -0.62f, 0.55f, -0.48f, 0.40f, -0.33f};
        int eL[NT], eR[NT];
        for (int i = 0; i < NT; i++) {
            eL[i] = std::min(erCap_ - 2, (int)(tL[i] * 0.001f * r * p.size));
            eR[i] = std::min(erCap_ - 2, (int)(tR[i] * 0.001f * r * p.size));
        }
        static const float sL[N] = {1, 1, -1, -1, 1, 1, -1, -1}, sR[N] = {1, -1, 1, -1, -1, 1, -1, 1};
        const float mixK = 1.f - std::exp(-1.f / (0.04f * r));   // ~40 ms mix smoothing (no click when switching on / off)
        // loop filter gains per line, refreshed every BLK samples
        constexpr int BLK = 64;
        float gLo[N], gHi[N], lenT[N];
        for (int i = 0; i < N; i++) lenT[i] = base_[i] * p.size;
        const float hiMid = 1.f - kX_;
        (void)hiMid;
        for (int n = 0; n < frames; n++) {
            if ((n & (BLK - 1)) == 0) {
                for (int i = 0; i < N; i++) {
                    gLo[i] = std::pow(10.f, -3.f * lenCur_[i] / (r * rtLo));
                    gHi[i] = std::pow(10.f, -3.f * lenCur_[i] / (r * rtHi));
                }
            }
            mixCur_ += (mixT - mixCur_) * mixK;
            const float wetG = std::sin(mixCur_ * (float)M_PI * 0.5f), dryG = std::cos(mixCur_ * (float)M_PI * 0.5f);
            flip_ = -flip_;
            const float inL = d[2 * n], inR = d[2 * n + 1];
            // input high-pass (keeps rumble out of the tank)
            hpIL_[0] += (inL - hpIL_[0]) * kLo; hpIR_[0] += (inR - hpIR_[0]) * kLo;
            const float xL = inL - hpIL_[0], xR = inR - hpIR_[0];
            // pre-delay
            preL_[(size_t)preW_] = xL + flip_ * 1e-20f; preR_[(size_t)preW_] = xR - flip_ * 1e-20f;
            float pl, pr;
            {
                preCur_ += (preT - preCur_) * 0.0008f;   // fractional, smoothed: moving the slider no longer clicks
                const int di = (int)preCur_; const float df = preCur_ - (float)di;
                int i0 = preW_ - di; if (i0 < 0) i0 += preCap_;
                int i1 = i0 - 1; if (i1 < 0) i1 += preCap_;
                pl = preL_[(size_t)i0] * (1.f - df) + preL_[(size_t)i1] * df;
                pr = preR_[(size_t)i0] * (1.f - df) + preR_[(size_t)i1] * df;
            }
            if (++preW_ >= preCap_) preW_ = 0;
            // early reflections from the pre-delayed mono sum
            er_[(size_t)erW_] = 0.5f * (pl + pr);
            float eLo = 0.f, eRo = 0.f;
            for (int i = 0; i < NT; i++) {
                int a = erW_ - eL[i]; if (a < 0) a += erCap_;
                int b = erW_ - eR[i]; if (b < 0) b += erCap_;
                eLo += er_[(size_t)a] * tg[i]; eRo += er_[(size_t)b] * -tg[i];
            }
            if (++erW_ >= erCap_) erW_ = 0;
            eLo *= 0.35f * p.early; eRo *= 0.35f * p.early;
            // input diffusion
            float dl = pl, dr = pr;
            for (int i = 0; i < 4; i++) { dl = allpass(apBL_[i], apPL_[i], dl, aG); dr = allpass(apBR_[i], apPR_[i], dr, aG); }
            // tank
            float v[N], sum = 0.f;
            for (int i = 0; i < N; i++) {
                lenCur_[i] += (lenT[i] - lenCur_[i]) * 0.0004f;
                lfo_[i] += lfoInc_[i]; if (lfo_[i] >= 1.f) lfo_[i] -= 1.f;
                float m = modD * std::sin(6.2831853f * lfo_[i]);
                float rd = lenCur_[i] + m;
                if (rd < 2.f) rd = 2.f;
                float rp = (float)w_[i] - rd;
                int i0 = (int)std::floor(rp); float fr = rp - (float)i0;
                int c = cap_[i];
                int a = i0 % c; if (a < 0) a += c;
                int b = (i0 + 1) % c; if (b < 0) b += c;
                int am1 = a - 1; if (am1 < 0) am1 += c;
                int b1x = b + 1; if (b1x >= c) b1x -= c;
                float y = hermite(line_[i][(size_t)am1], line_[i][(size_t)a], line_[i][(size_t)b], line_[i][(size_t)b1x], fr);
                lp_[i] += (y - lp_[i]) * kX_;
                float f = gLo[i] * lp_[i] + gHi[i] * (y - lp_[i]);   // two-band absorption
                v[i] = f; sum += f;
            }
            const float k2 = sum * 0.25f;   // Householder: v - (2/N) * sum
            float oL = 0.f, oR = 0.f;
            for (int i = 0; i < N; i++) {
                float fb = v[i] - k2;
                float in = 0.30f * (sL[i] * dl + sR[i] * dr);
                line_[i][(size_t)w_[i]] = fb + in;
                if (++w_[i] >= cap_[i]) w_[i] = 0;
                oL += sL[i] * v[i]; oR += sR[i] * v[i];
            }
            oL = oL * 0.42f + eLo; oR = oR * 0.42f + eRo;
            // wet filters: 12 dB/oct low cut and high cut
            hpL_[0] += (oL - hpL_[0]) * kLo; float a1 = oL - hpL_[0]; hpL_[1] += (a1 - hpL_[1]) * kLo; oL = a1 - hpL_[1];
            hpR_[0] += (oR - hpR_[0]) * kLo; float b1 = oR - hpR_[0]; hpR_[1] += (b1 - hpR_[1]) * kLo; oR = b1 - hpR_[1];
            lpL_[0] += (oL - lpL_[0]) * kHi; lpL_[1] += (lpL_[0] - lpL_[1]) * kHi; oL = lpL_[1];
            lpR_[0] += (oR - lpR_[0]) * kHi; lpR_[1] += (lpR_[0] - lpR_[1]) * kHi; oR = lpR_[1];
            // width
            const float m = 0.5f * (oL + oR), s = 0.5f * (oL - oR) * p.width;
            oL = m + s; oR = m - s;
            wnCur_ += (wnT - wnCur_) * mixK;
            const float wg = wetG * wnCur_;
            d[2 * n] = inL * dryG + oL * wg;
            d[2 * n + 1] = inR * dryG + oR * wg;
        }
        // flush denormals
        for (int i = 0; i < N; i++) lp_[i] = fz(lp_[i]);
        hpIL_[0] = fz(hpIL_[0]); hpIR_[0] = fz(hpIR_[0]);
        for (int k = 0; k < 2; k++) { hpL_[k] = fz(hpL_[k]); hpR_[k] = fz(hpR_[k]); lpL_[k] = fz(lpL_[k]); lpR_[k] = fz(lpR_[k]); }
    }

    /**
     * og63: gain that makes the wet signal roughly the same loudness (about 1.2x the dry RMS at mix 1) for every decay / size / damping.
     * Fitted on measured data (residual about +1.7 / -0.9 dB); without it a 6 s decay was 5x louder than the dry signal.
     */
    static float wetNorm(const ReverbParams& p) {
        const float ld = std::log(std::max(0.2f, p.decay)), ls = std::log(std::max(0.5f, p.size));
        const float lw = 0.1415f + 0.7725f * ld - 0.8152f * ls - 0.4236f * p.damp - 0.0807f * ld * ld + 0.1662f * ld * ls;
        return 1.2f / std::exp(lw);
    }

private:
    static constexpr int N = 8, NT = 8;
    // 4-point, 3rd-order Hermite (Catmull-Rom) read between samples: much less treble loss / modulation noise than linear
    static float hermite(float ym1, float y0, float y1, float y2, float x) {
        const float c0 = y0, c1 = 0.5f * (y1 - ym1), c2 = ym1 - 2.5f * y0 + 2.f * y1 - 0.5f * y2, c3 = 0.5f * (y2 - ym1) + 1.5f * (y0 - y1);
        return ((c3 * x + c2) * x + c1) * x + c0;
    }
    static float fz(float v) { return std::fabs(v) < 1e-20f ? 0.f : v; }
    static float allpass(std::vector<float>& b, int& pos, float in, float g) {
        float bo = b[(size_t)pos];
        float o = -g * in + bo;
        b[(size_t)pos] = in + g * bo;
        if (++pos >= (int)b.size()) pos = 0;
        return o;
    }
    int rate_ = 0, preCap_ = 0, erCap_ = 0, preW_ = 0, erW_ = 0;
    int cap_[N] = {}, w_[N] = {};
    float base_[N] = {}, lenCur_[N] = {}, lp_[N] = {}, lfo_[N] = {}, lfoInc_[N] = {};
    float kX_ = 0.f, flip_ = 1.f, mixCur_ = 0.f, wnCur_ = 0.f, preCur_ = -1.f;
    bool started_ = false;
    float hpL_[2] = {}, hpR_[2] = {}, lpL_[2] = {}, lpR_[2] = {}, hpIL_[2] = {}, hpIR_[2] = {};
    std::vector<float> preL_, preR_, er_, line_[N], apBL_[4], apBR_[4];
    int apPL_[4] = {}, apPR_[4] = {};
    ReverbParams cur_;
    Mailbox<ReverbParams> box_;
};

}  // namespace aura
