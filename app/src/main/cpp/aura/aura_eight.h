// AMP.C 15.6 8D audio: the music orbits around your head. Header-only, Oboe-free, host-testable.
// The mid signal (without bass) is rendered as ONE binaural point source that travels along an orbit; the side signal is rendered as two
// softly swaying ambience sources, so the stereo image does not collapse. Bass below ~140 Hz stays centred (orbiting bass sounds wrong
// and costs headroom). Each source uses: inter-aural time difference (Woodworth), head shadow (level + low-pass on the far ear),
// distance gain, rear / elevation high-frequency cue. Control values are computed every 32 frames and interpolated per sample,
// so it is clean at any rate (44.1 kHz ... 768 kHz) and there is no zipper noise.
#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>
#include "aura_fx.h"

namespace aura {

struct EightParams {
    static constexpr int FLOATS = 9;
    enum Mode { CIRCLE = 0, PENDULUM = 1, PINGPONG = 2, WOBBLE = 3, HELIX = 4 };
    bool on = false;
    int mode = CIRCLE;
    float period = 8.f;     // seconds per turn (or per sweep), 1..40
    float radius = 1.6f;    // metres, 0.5..4
    float elev = 0.f;       // degrees, -30..60
    float amount = 1.f;     // 0..1 blend between the original stereo and the 8D render
    float spread = 0.5f;    // 0..1 side (ambience) level
    float dir = 1.f;        // +1 clockwise, -1 counter-clockwise
    float bassKeep = 0.7f;  // 0..1 how much of the bass stays centred
    static float clamp(float v, float lo, float hi) { return !(v == v) ? lo : v < lo ? lo : v > hi ? hi : v; }
    // [on, mode, period, radius, elev, amount, spread, dir, bassKeep]
    static EightParams fromArray(const float* a, int n) {
        EightParams p;
        if (n < FLOATS) return p;
        p.on = a[0] > 0.5f; p.mode = (int)clamp(a[1] + 0.5f, 0.f, 4.f); p.period = clamp(a[2], 1.f, 40.f); p.radius = clamp(a[3], 0.5f, 4.f);
        p.elev = clamp(a[4], -30.f, 60.f); p.amount = clamp(a[5], 0.f, 1.f); p.spread = clamp(a[6], 0.f, 1.f);
        p.dir = a[7] < 0.f ? -1.f : 1.f; p.bassKeep = clamp(a[8], 0.f, 1.f);
        return p;
    }
};

class EightDsp {
public:
    void prepare(int rate) {   // not real-time
        rate_ = rate;
        int cap = 512;
        while (cap < (int)(0.0016 * rate) + 8) cap <<= 1;
        for (int i = 0; i < NV; i++) { v_[i].dl.assign((size_t)cap, 0.f); v_[i].mask = (uint32_t)cap - 1u; }
        kBass_ = 1.f - std::exp(-2.f * (float)M_PI * 140.f / (float)rate);
        k5k_ = 1.f - std::exp(-2.f * (float)M_PI * 5000.f / (float)rate);
        resetState();
    }
    void resetState() {
        for (int i = 0; i < NV; i++) { std::fill(v_[i].dl.begin(), v_[i].dl.end(), 0.f); v_[i].wp = 0; v_[i].air = v_[i].shL = v_[i].shR = 0.f; v_[i].init = false; }
        b1_ = b2_ = 0.f; phase_ = 0.0; swayPh_ = 0.0; amtCur_ = 0.f;
    }
    void set(const EightParams& p) { box_.post(p); }
    void refresh() { box_.fetch(cur_); }
    bool active() const { return cur_.on || amtCur_ > 0.0008f; }

    // In-place, interleaved stereo.
    void process(float* d, int frames) {
        if (rate_ <= 0 || frames <= 0) return;
        const EightParams& p = cur_;
        const double inc = (double)p.dir / ((double)p.period * (double)rate_);
        const float amtT = p.on ? p.amount : 0.f;
        int done = 0;
        while (done < frames) {
            const int n = std::min(SB, frames - done);
            // ---- control: position of the orbit at the middle of this sub-block ----
            const double ph = phase_ + inc * (double)n * 0.5;
            float az, dist, el;
            orbit(p, (float)(ph - std::floor(ph)), az, dist, el);
            Tgt tm = target(az, el, dist, 1.0f);
            const double sw = swayPh_ + (double)n * 0.5 / ((double)p.period * 1.7 * (double)rate_);
            const float sway = 25.f * (float)M_PI / 180.f * std::sin(6.2831853f * (float)(sw - std::floor(sw)));
            const float sd = p.radius * 1.3f, sg = p.spread * 0.9f;
            Tgt tl = target(-55.f * (float)M_PI / 180.f + sway, 0.f, sd, sg);
            Tgt tr = target(55.f * (float)M_PI / 180.f - sway, 0.f, sd, sg);
            // ---- audio ----
            float lo[SB], hi[SB], sd1[SB], sd2[SB];
            for (int i = 0; i < n; i++) {
                const float l = d[2 * (done + i)], r = d[2 * (done + i) + 1];
                const float m = 0.5f * (l + r), s = 0.5f * (l - r);
                b1_ += (m - b1_) * kBass_; b2_ += (b1_ - b2_) * kBass_;
                lo[i] = b2_; hi[i] = m - b2_ + (1.f - p.bassKeep) * b2_;
                sd1[i] = s; sd2[i] = -s;
            }
            float oL[SB], oR[SB];
            for (int i = 0; i < n; i++) { oL[i] = 0.f; oR[i] = 0.f; }
            run(v_[0], hi, oL, oR, n, tm);
            run(v_[1], sd1, oL, oR, n, tl);
            run(v_[2], sd2, oL, oR, n, tr);
            for (int i = 0; i < n; i++) {
                amtCur_ += (amtT - amtCur_) * 0.002f;
                const float a = amtCur_;
                const float keep = lo[i] * p.bassKeep;
                const float rl = (oL[i] + keep) * 0.9f, rr = (oR[i] + keep) * 0.9f;
                const int k = 2 * (done + i);
                d[k] = d[k] * (1.f - a) + rl * a;
                d[k + 1] = d[k + 1] * (1.f - a) + rr * a;
            }
            phase_ += inc * (double)n;
            phase_ -= std::floor(phase_);
            swayPh_ += (double)n / ((double)p.period * 1.7 * (double)rate_);
            swayPh_ -= std::floor(swayPh_);
            done += n;
        }
        b1_ = fz(b1_); b2_ = fz(b2_);
        for (int i = 0; i < NV; i++) { v_[i].air = fz(v_[i].air); v_[i].shL = fz(v_[i].shL); v_[i].shR = fz(v_[i].shR); }
    }

private:
    static constexpr int NV = 3, SB = 32;
    struct Tgt { float gL = 0, gR = 0, dL = 0, dR = 0, kL = 1, kR = 1, hp = 1; };
    struct Voice {
        std::vector<float> dl; uint32_t mask = 511, wp = 0;
        float air = 0, shL = 0, shR = 0; Tgt cur; bool init = false;
    };
    static float fz(float v) { return std::fabs(v) < 1e-20f ? 0.f : v; }

    // az: radians, 0 = straight ahead, + = right; el: radians
    static void orbit(const EightParams& p, float u, float& az, float& dist, float& el) {
        const float tau = 6.2831853f, deg = (float)M_PI / 180.f;
        dist = p.radius; el = p.elev * deg;
        switch (p.mode) {
            case EightParams::PENDULUM: az = 100.f * deg * std::sin(tau * u); break;
            case EightParams::PINGPONG: az = 75.f * deg * std::tanh(4.f * std::sin(tau * u)); break;
            case EightParams::WOBBLE: az = tau * u; dist = std::max(0.5f, p.radius * (1.f + 0.45f * std::sin(2.f * az))); break;
            case EightParams::HELIX: az = tau * u; el = p.elev * deg + 28.f * deg * std::sin(tau * u * 0.5f); break;
            default: az = tau * u; break;
        }
    }
    Tgt target(float az, float el, float dist, float level) const {
        Tgt t;
        const float dd = std::max(dist, 0.35f);
        const float sinTh = std::max(-1.f, std::min(1.f, std::sin(az) * std::cos(el)));
        const float th = std::asin(sinTh);
        const float itd = std::fabs((0.0875f / 343.f) * (th + sinTh) * (float)rate_);   // samples
        const float side = std::fabs(sinTh);
        const float g = level * std::min(2.5f, 1.5f / dd);
        const float farG = std::pow(10.f, -7.f * side / 20.f);
        const float fcFar = 1800.f + (20000.f - 1800.f) * (1.f - side) * (1.f - side);
        const float rear = std::max(0.f, -std::cos(az));
        t.hp = std::max(0.2f, std::min(1.6f, 1.f + 0.5f * std::sin(el) - 0.6f * rear));
        const bool right = sinTh > 0.f;
        t.gL = g * (right ? farG : 1.f); t.gR = g * (right ? 1.f : farG);
        t.dL = right ? itd : 0.f; t.dR = right ? 0.f : itd;
        const float kf = fcFar >= 0.45f * (float)rate_ ? 1.f : 1.f - std::exp(-2.f * (float)M_PI * fcFar / (float)rate_);
        t.kL = right ? kf : 1.f; t.kR = right ? 1.f : kf;
        return t;
    }
    void run(Voice& v, const float* x, float* oL, float* oR, int n, const Tgt& t) {
        if (!v.init) { v.cur = t; v.init = true; }
        const float inv = 1.f / (float)n;
        float gL = v.cur.gL, gR = v.cur.gR, dL = v.cur.dL, dR = v.cur.dR, hp = v.cur.hp;
        const float dgL = (t.gL - gL) * inv, dgR = (t.gR - gR) * inv, ddL = (t.dL - dL) * inv, ddR = (t.dR - dR) * inv, dhp = (t.hp - hp) * inv;
        for (int i = 0; i < n; i++) {
            gL += dgL; gR += dgR; dL += ddL; dR += ddR; hp += dhp;
            float s = x[i];
            v.air += (s - v.air) * k5k_;
            s = v.air + hp * (s - v.air);
            v.dl[v.wp & v.mask] = s;
            const float yl = frac(v, dL), yr = frac(v, dR);
            v.shL += (yl - v.shL) * t.kL; v.shR += (yr - v.shR) * t.kR;
            oL[i] += v.shL * gL; oR[i] += v.shR * gR;
            v.wp++;
        }
        v.cur = t;
    }
    static float frac(const Voice& v, float delay) {
        const int di = (int)delay;
        const float fr = delay - (float)di;
        const uint32_t i0 = v.wp - (uint32_t)di;
        const float a = v.dl[i0 & v.mask], c = v.dl[(i0 - 1u) & v.mask];
        return a + (c - a) * fr;
    }

    int rate_ = 0;
    float kBass_ = 0.f, k5k_ = 0.f, b1_ = 0.f, b2_ = 0.f, amtCur_ = 0.f;
    double phase_ = 0.0, swayPh_ = 0.0;
    Voice v_[NV];
    EightParams cur_;
    Mailbox<EightParams> box_;
};

}  // namespace aura
