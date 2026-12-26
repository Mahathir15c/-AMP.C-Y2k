// Loads a user's SOFA HRTF (libmysofa, BSD-3) for AMP360's 11 virtual speakers. Host-testable.
#pragma once
#include <cmath>
#include <vector>
#include "../mysofa/hrtf/mysofa.h"
#include "aura_amp360.h"

namespace aura { namespace a360 {

// false (renderer unchanged) when the file is missing, not a SimpleFreeFieldHRIR SOFA set, or silent in some direction.
inline bool loadSofa(Renderer& r, const char* path, int rate) {
    static const float DIR[SPEAKERS][2] = {{30,0},{-30,0},{0,0},{90,0},{-90,0},{140,0},{-140,0},{45,40},{-45,40},{135,40},{-135,40}};
    int len = 0, err = 0;
    MYSOFA_EASY* sofa = mysofa_open(path, (float)rate, &len, &err);
    if (!sofa || err != MYSOFA_OK || len < 16 || len > rate / 4) { if (sofa) mysofa_close(sofa); return false; }
    std::vector<float> l(len), rr(len), ir;
    std::vector<std::vector<float>> all;
    size_t longest = 0;
    for (int s = 0; s < SPEAKERS; s++) {
        const float az = DIR[s][0] * (float)M_PI / 180, el = DIR[s][1] * (float)M_PI / 180;
        float dl = 0, dr = 0;
        mysofa_getfilter_float(sofa, std::cos(el) * std::cos(az), std::cos(el) * std::sin(az), std::sin(el), l.data(), rr.data(), &dl, &dr);
        const std::vector<float>* ear[2] = {&l, &rr};
        const float del[2] = {dl, dr};
        for (int e = 0; e < 2; e++) {
            const int d = (int)std::lround(std::fmax(0.0f, std::fmin(del[e], 0.01f)) * rate);
            std::vector<float> h((size_t)d, 0.0f);
            h.insert(h.end(), ear[e]->begin(), ear[e]->end());
            longest = std::max(longest, h.size());
            all.push_back(std::move(h));
        }
    }
    mysofa_close(sofa);
    // same loudness from every direction, matched to the built-in front-centre response
    double ref = 0;
    for (int e = 0; e < 2; e++) for (int i = 0; i < HRIR_TAPS; i++) ref += (double)HRIR[2][e][i] * HRIR[2][e][i];
    ref *= (double)HRIR_RATE / rate;
    ir.assign((size_t)SPEAKERS * 2 * longest, 0.0f);
    for (int s = 0; s < SPEAKERS; s++) {
        double en = 0;
        for (int e = 0; e < 2; e++) for (float v : all[(size_t)s * 2 + e]) en += (double)v * v;
        if (!(en > 1e-12) || !std::isfinite(en)) return false;
        const float g = (float)std::sqrt(ref / en);
        for (int e = 0; e < 2; e++) {
            const auto& h = all[(size_t)s * 2 + e];
            for (size_t i = 0; i < h.size(); i++) ir[((size_t)s * 2 + e) * longest + i] = h[i] * g;
        }
    }
    r.setHrir(ir, (int)longest);
    return true;
}
}}
