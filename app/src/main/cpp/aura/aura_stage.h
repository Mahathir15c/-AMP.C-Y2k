// AMP.C 15.4 Stage engine: virtual 3D listening room for headphones. Header-only, Oboe-free, host-testable.
//
// The stereo input is split into six sources that the listener can place anywhere in a room:
//   Left / Right  = the side signal (L = M + S, R = M - S), Center = mid without bass and voice band,
//   Vocal = mid band 250 Hz - 4 kHz, Subwoofer = mid below 120 Hz, Ambience = the room reverb return.
// Every source is rendered binaurally: inter-aural time difference (Woodworth), head-shadow level + low-pass on the far ear,
// distance gain, a rear / elevation high-frequency cue. The room is a small Freeverb-style network fed by all sources.
// Real-time rules: no allocation, no locks that can block, no I/O inside process(). Parameters travel through a Mailbox.
#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>
#include "aura_fx.h"

namespace aura {

struct StageParams {
    static constexpr int NSRC = 6;   // Left, Right, Center, Vocal, Ambience, Subwoofer
    static constexpr int FLOATS = 9 + NSRC * 5;
    struct Src { float x = 0, y = 1.2f, z = 2.f, gain = 1.f; bool on = true; };
    bool on = false;
    float room = 0.25f, size = 0.5f, damp = 0.5f, spatial = 1.f;
    float lx = 0, ly = 1.2f, lz = 0, yawDeg = 0;
    Src s[NSRC];
    StageParams() {
        s[0].x = -2.f; s[0].z = 3.f;
        s[1].x = 2.f;  s[1].z = 3.f;
        s[2].z = 3.5f;
        s[3].y = 1.5f; s[3].z = 3.f;
        s[4].y = 2.2f; s[4].z = -2.f;
        s[5].y = 0.3f; s[5].z = 2.5f;
    }
    // Layout of the JNI float array: [on, room, size, damp, spatial, lx, ly, lz, yaw] + 5 floats per source (x, y, z, gain, on).
    static StageParams fromArray(const float* a, int n) {
        StageParams p;
        if (n < FLOATS) return p;
        p.on = a[0] > 0.5f;
        p.room = clamp(a[1], 0.f, 1.f); p.size = clamp(a[2], 0.f, 1.f); p.damp = clamp(a[3], 0.f, 1.f); p.spatial = clamp(a[4], 0.f, 1.f);
        p.lx = clamp(a[5], -4.f, 4.f); p.ly = clamp(a[6], 0.f, 3.f); p.lz = clamp(a[7], -4.f, 4.f); p.yawDeg = a[8];
        for (int i = 0; i < NSRC; i++) {
            const float* q = a + 9 + i * 5;
            p.s[i].x = clamp(q[0], -4.f, 4.f); p.s[i].y = clamp(q[1], 0.f, 3.f); p.s[i].z = clamp(q[2], -4.f, 4.f);
            p.s[i].gain = clamp(q[3], 0.f, 2.f); p.s[i].on = q[4] > 0.5f;
        }
        return p;
    }
    static float clamp(float v, float lo, float hi) { return !(v == v) ? lo : v < lo ? lo : v > hi ? hi : v; }
};

class StageDsp {
public:
    void prepare(int rate) {   // not real-time
        rate_ = rate;
        const float r = (float)rate;
        k120_ = onePole(120.f); k250_ = onePole(250.f); k4k_ = onePole(4000.f); k5k_ = onePole(5000.f);
        dlyMask_ = 511;
        for (int i = 0; i < NS; i++) dl_[i].assign(512, 0.f);
        const float sc = r / 44100.f;
        static const int cl[NC] = {1116, 1188, 1277, 1356}, al[2] = {556, 441};
        for (int i = 0; i < NC; i++) {
            combL_[i].buf.assign((size_t)std::max(8, (int)(cl[i] * sc)), 0.f); combL_[i].pos = 0; combL_[i].lp = 0.f;
            combR_[i].buf.assign((size_t)std::max(8, (int)((cl[i] + 23) * sc)), 0.f); combR_[i].pos = 0; combR_[i].lp = 0.f;
        }
        for (int i = 0; i < 2; i++) {
            apL_[i].buf.assign((size_t)std::max(8, (int)(al[i] * sc)), 0.f); apL_[i].pos = 0;
            apR_[i].buf.assign((size_t)std::max(8, (int)((al[i] + 11) * sc)), 0.f); apR_[i].pos = 0;
        }
        resetState();
        seeded_ = false;
    }
    void resetState() {
        for (int i = 0; i < NS; i++) { std::fill(dl_[i].begin(), dl_[i].end(), 0.f); air_[i] = 0.f; shL_[i] = shR_[i] = 0.f; }
        a1_ = a2_ = p250_ = p4k_ = 0.f; wp_ = 0; flip_ = 1.f;
        for (int i = 0; i < NC; i++) {
            std::fill(combL_[i].buf.begin(), combL_[i].buf.end(), 0.f); combL_[i].pos = 0; combL_[i].lp = 0.f;
            std::fill(combR_[i].buf.begin(), combR_[i].buf.end(), 0.f); combR_[i].pos = 0; combR_[i].lp = 0.f;
        }
        for (int i = 0; i < 2; i++) {
            std::fill(apL_[i].buf.begin(), apL_[i].buf.end(), 0.f); apL_[i].pos = 0;
            std::fill(apR_[i].buf.begin(), apR_[i].buf.end(), 0.f); apR_[i].pos = 0;
        }
        seeded_ = false;
    }
    void set(const StageParams& p) { box_.post(p); }
    void refresh() { box_.fetch(cur_); }
    bool active() const { return cur_.on; }

    // In-place, interleaved stereo.
    void process(float* d, int frames) {
        if (!cur_.on || frames <= 0 || rate_ <= 0) return;
        const StageParams& p = cur_;
        // ---- per-block targets for the five directional sources (index 4 = Ambience is the reverb return) ----
        Tgt t[NS];
        const float yaw = p.yawDeg * (float)(M_PI / 180.0), cy = std::cos(yaw), sy = std::sin(yaw);
        float sendSum = 0.f;
        for (int i = 0; i < StageParams::NSRC; i++) {
            if (i == 4) continue;
            const StageParams::Src& s = p.s[i];
            float dx = s.x - p.lx, dy = s.y - p.ly, dz = s.z - p.lz;
            // rotate into the listener frame (yaw 0 faces +z, positive yaw turns right)
            float rx = dx * cy - dz * sy, rz = dx * sy + dz * cy;
            float dist = std::sqrt(rx * rx + dy * dy + rz * rz);
            float dd = std::max(dist, 0.35f);
            float hor = std::sqrt(rx * rx + rz * rz);
            float el = std::atan2(dy, std::max(hor, 1e-4f));
            float sinAz = hor > 1e-4f ? rx / hor : 0.f;                 // sin of azimuth, + = right
            float cosAz = hor > 1e-4f ? rz / hor : 1.f;                 // + = in front
            float sinTh = std::max(-1.f, std::min(1.f, sinAz * std::cos(el)));   // lateral angle
            float th = std::asin(sinTh);
            float itdS = (0.0875f / 343.f) * (th + sinTh) * (float)rate_;       // samples, + = right ear first
            float side = std::fabs(sinTh);
            float gDist = std::min(2.5f, 3.0f / dd);
            float g = s.on ? s.gain * gDist : 0.f;
            float farG = std::pow(10.f, -6.f * side / 20.f);
            float fcFar = 1800.f + (20000.f - 1800.f) * (1.f - side) * (1.f - side);
            float rear = std::max(0.f, -cosAz);
            float hp = 1.f + 0.5f * std::sin(el) - 0.6f * rear;
            t[i].hp = std::max(0.2f, std::min(1.6f, hp));
            const bool right = sinTh > 0.f;
            t[i].gL = g * (right ? farG : 1.f); t[i].gR = g * (right ? 1.f : farG);
            t[i].dL = right ? std::fabs(itdS) : 0.f; t[i].dR = right ? 0.f : std::fabs(itdS);
            t[i].kL = right ? kFor(fcFar) : 1.f; t[i].kR = right ? 1.f : kFor(fcFar);
            t[i].send = s.on ? s.gain * (0.35f + 0.65f * dd / (dd + 3.f)) : 0.f;
            sendSum += t[i].send;
        }
        if (!seeded_) { for (int i = 0; i < NS; i++) cur2_[i] = t[i]; seeded_ = true; }
        // ---- reverb parameters ----
        const float fb = 0.70f + 0.27f * p.size;           // comb feedback = decay time
        const float damp = 0.15f + 0.6f * p.damp;
        const StageParams::Src& amb = p.s[4];
        const float wet = p.room * (amb.on ? amb.gain : 0.f) * 0.55f;
        const float wid = std::max(0.f, std::min(1.f, 0.4f + std::fabs(amb.x - p.lx) / 4.f));
        const float sp = p.spatial, trim = 0.9f;
        const float inv = 1.f / (float)frames;
        float dg[NS][6];
        for (int i = 0; i < NS; i++) {
            if (i == 4) continue;
            dg[i][0] = (t[i].gL - cur2_[i].gL) * inv; dg[i][1] = (t[i].gR - cur2_[i].gR) * inv;
            dg[i][2] = (t[i].dL - cur2_[i].dL) * inv; dg[i][3] = (t[i].dR - cur2_[i].dR) * inv;
            dg[i][4] = (t[i].hp - cur2_[i].hp) * inv;  dg[i][5] = (t[i].send - cur2_[i].send) * inv;
        }
        float sig[NS];
        for (int n = 0; n < frames; n++) {
            const float l = d[2 * n], r = d[2 * n + 1];
            const float m = 0.5f * (l + r), s = 0.5f * (l - r);
            a1_ += (m - a1_) * k120_; a2_ += (a1_ - a2_) * k120_;
            const float sub = a2_, rest = m - sub;
            p250_ += (rest - p250_) * k250_; p4k_ += (rest - p4k_) * k4k_;
            const float voc = p4k_ - p250_, ctr = rest - voc;
            sig[0] = s; sig[1] = -s; sig[2] = ctr; sig[3] = voc; sig[5] = sub;
            float outL = 0.f, outR = 0.f, send = 0.f;
            for (int i = 0; i < NS; i++) {
                if (i == 4) continue;
                Tgt& c = cur2_[i];
                c.gL += dg[i][0]; c.gR += dg[i][1]; c.dL += dg[i][2]; c.dR += dg[i][3]; c.hp += dg[i][4]; c.send += dg[i][5];
                float x = sig[i];
                air_[i] += (x - air_[i]) * k5k_;                    // rear / elevation shading: scale everything above 5 kHz
                x = air_[i] + c.hp * (x - air_[i]);
                dl_[i][wp_ & dlyMask_] = x;
                float yl = readFrac(dl_[i], c.dL), yr = readFrac(dl_[i], c.dR);
                const float kl = t[i].kL, kr = t[i].kR;
                shL_[i] += (yl - shL_[i]) * kl; shR_[i] += (yr - shR_[i]) * kr;
                outL += shL_[i] * c.gL; outR += shR_[i] * c.gR;
                send += sig[i] * c.send;
            }
            wp_++;
            // ---- room ----
            float rl = 0.f, rr = 0.f;
            if (wet > 0.0005f && sendSum > 0.f) {
                flip_ = -flip_;
                const float in = (send / std::max(1.f, sendSum * 0.5f)) * 0.25f + flip_ * 1e-20f;
                for (int i = 0; i < NC; i++) { rl += comb(combL_[i], in, fb, damp); rr += comb(combR_[i], in, fb, damp); }
                for (int i = 0; i < 2; i++) { rl = allpass(apL_[i], rl); rr = allpass(apR_[i], rr); }
                const float a = 0.5f + 0.5f * wid;
                float wl = a * rl + (1.f - a) * rr, wr = a * rr + (1.f - a) * rl;
                rl = wl * wet; rr = wr * wet;
            }
            const float dryL = l, dryR = r;
            d[2 * n]     = (dryL * (1.f - sp) + outL * sp * trim) + rl;
            d[2 * n + 1] = (dryR * (1.f - sp) + outR * sp * trim) + rr;
        }
        for (int i = 0; i < NS; i++) {
            if (i == 4) continue;
            cur2_[i].gL = t[i].gL; cur2_[i].gR = t[i].gR; cur2_[i].dL = t[i].dL; cur2_[i].dR = t[i].dR; cur2_[i].hp = t[i].hp; cur2_[i].send = t[i].send;
            air_[i] = fz(air_[i]); shL_[i] = fz(shL_[i]); shR_[i] = fz(shR_[i]);
        }
        a1_ = fz(a1_); a2_ = fz(a2_); p250_ = fz(p250_); p4k_ = fz(p4k_);
    }

private:
    static constexpr int NS = 6, NC = 4;
    struct Tgt { float gL = 0, gR = 0, dL = 0, dR = 0, kL = 1, kR = 1, hp = 1, send = 0; };
    struct Comb { std::vector<float> buf; size_t pos = 0; float lp = 0; };
    struct Ap { std::vector<float> buf; size_t pos = 0; };

    static float fz(float v) { return std::fabs(v) < 1e-20f ? 0.f : v; }
    float onePole(float fc) const { return 1.f - std::exp(-2.f * (float)M_PI * fc / (float)rate_); }
    float kFor(float fc) const { return fc >= 0.45f * (float)rate_ ? 1.f : onePole(fc); }
    float readFrac(const std::vector<float>& b, float delay) const {
        int di = (int)delay;
        float fr = delay - (float)di;
        uint32_t i0 = wp_ - (uint32_t)di;
        float a = b[(size_t)(i0 & (uint32_t)dlyMask_)], c = b[(size_t)((i0 - 1u) & (uint32_t)dlyMask_)];
        return a + (c - a) * fr;
    }
    static float comb(Comb& c, float in, float fb, float damp) {
        float o = c.buf[c.pos];
        c.lp += (o - c.lp) * (1.f - damp);
        c.buf[c.pos] = in + c.lp * fb;
        if (++c.pos >= c.buf.size()) c.pos = 0;
        return o;
    }
    static float allpass(Ap& a, float in) {
        float b = a.buf[a.pos];
        float o = -in + b;
        a.buf[a.pos] = in + b * 0.5f;
        if (++a.pos >= a.buf.size()) a.pos = 0;
        return o;
    }

    int rate_ = 0, dlyMask_ = 511;
    uint32_t wp_ = 0;
    float k120_ = 0, k250_ = 0, k4k_ = 0, k5k_ = 0, flip_ = 1.f;
    float a1_ = 0, a2_ = 0, p250_ = 0, p4k_ = 0;
    float air_[NS] = {}, shL_[NS] = {}, shR_[NS] = {};
    std::vector<float> dl_[NS];
    Comb combL_[NC], combR_[NC];
    Ap apL_[2], apR_[2];
    Tgt cur2_[NS];
    bool seeded_ = false;
    StageParams cur_;
    Mailbox<StageParams> box_;
};

}  // namespace aura
