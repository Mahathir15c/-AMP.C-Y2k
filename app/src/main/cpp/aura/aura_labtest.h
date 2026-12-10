// AuraPlayer 10.9: device-free self-tests of the real native render path. Used by the Audio Lab screens (positive AND negative controls,
// so a "pass" cannot come from a probe that always says yes) and by tools/native-tests/test_lab.cpp.
#pragma once
#include "aura_render.h"
#include <vector>

namespace aura {
namespace labtest {

struct Feed {
    Core& c; int rate, ch, fmt; uint32_t seed = 12345; double ph = 0;
    Feed(Core& core, int r, int channels, int f) : c(core), rate(r), ch(channels), fmt(f) {}
    // writes `frames` frames: kind 0 = pseudo-random full-range pattern, 1 = sine 1 kHz at amplitude 0.5
    size_t write(int frames, int kind) {
        const size_t bps = (size_t)bytesPerSample(fmt);
        std::vector<uint8_t> b((size_t)frames * ch * bps);
        for (int i = 0; i < frames; i++) {
            for (int k = 0; k < ch; k++) {
                float x;
                if (kind == 0) { seed = seed * 1664525u + 1013904223u; x = ((int32_t)(seed >> 8) - 8388608) * (0.6f / 8388608.0f); }
                else x = 0.5f * (float)std::sin(ph + k * 0.1);
                uint8_t* p = &b[((size_t)i * ch + k) * bps];
                if (fmt == F32) std::memcpy(p, &x, 4);
                else if (fmt == I16) { int16_t v = (int16_t)std::lrintf(x * 32767.0f); std::memcpy(p, &v, 2); }
                else if (fmt == I24) { int32_t v = (int32_t)std::lrintf(x * 8388607.0f); p[0] = (uint8_t)v; p[1] = (uint8_t)(v >> 8); p[2] = (uint8_t)(v >> 16); }
                else { int32_t v = (int32_t)((double)x * 2147483647.0); std::memcpy(p, &v, 4); }
            }
            ph += 6.283185307179586 * 1000.0 / rate;
        }
        return c.writeFrames(b.data(), (size_t)frames);
    }
};
// Plays `frames` frames through render() in 480-frame callbacks; returns the last output block.
inline void pump(Core& c, Feed& f, int frames, int kind, std::vector<uint8_t>* last = nullptr) {
    const size_t fb = (size_t)bytesPerSample(f.fmt) * f.ch;
    std::vector<uint8_t> out(480 * fb);
    int left = frames;
    while (left > 0) {
        int n = std::min(left, 480);
        size_t w = f.write(n, kind);
        (void)w;
        c.render(out.data(), 480);
        left -= n;
        if (last) *last = out;
    }
}

// Marks end of stream and plays out whatever is still buffered, so producer and consumer totals can be compared.
inline void drain(Core& c, Feed& f) {
    c.setEof(true);
    std::vector<uint8_t> out(480 * (size_t)bytesPerSample(f.fmt) * f.ch);
    for (int i = 0; i < 400 && c.buffered() > 0; i++) c.render(out.data(), 480);
    c.render(out.data(), 480);
}

// Result layout: out[0] allOk, out[1] cases, out[2] passed, out[3..] one code per case (1 pass / 0 fail).
inline void probeSelfTest(int64_t* out, int n) {
    int cases = 0, passed = 0;
    int64_t codes[16] = {0};
    auto rec = [&](bool ok) { codes[cases] = ok ? 1 : 0; cases++; if (ok) passed++; };
    int64_t p[P_COUNT];
    const int rate = 48000;
    const int fmts[3] = {I16, I24, I32};
    for (int k = 0; k < 3; k++) {   // 1-3: raw integer streams must arrive bit-identical (hash in == hash out, hash written == hash read)
        Core c; c.configure(rate, 2, fmts[k], 400); c.setBitPerfect(true); c.setRunning(true, false);
        Feed f(c, rate, 2, fmts[k]);
        pump(c, f, 9600, 0);
        drain(c, f);
        c.probeSnapshot(p);
        rec(p[P_FRAMES] > 4000 && p[P_MODS] == 0 && p[P_HIN] == p[P_HOUT] && p[P_SAME] == p[P_FRAMES] && p[P_HWR] == p[P_HIN] && p[P_FWR] == p[P_FRAMES]);
    }
    {   // 4: float stream in bit-perfect mode: only the 8 ms anti-click fade-in at the very start may touch samples
        Core c; c.configure(rate, 2, F32, 400); c.setBitPerfect(true); c.setRunning(true, false);
        Feed f(c, rate, 2, F32);
        pump(c, f, 9600, 1);
        c.probeSnapshot(p);
        rec(p[P_FRAMES] > 4000 && p[P_MODF] <= rate / 125 + 1 && (p[P_MODF] == 0 || p[P_FIRST] == 0));
    }
    {   // 5: POSITIVE CONTROL: normal float stream with the volume lowered must be reported as modified
        Core c; c.configure(rate, 2, F32, 400); c.setVolume(0.5f); c.setRunning(true, false);
        Feed f(c, rate, 2, F32);
        pump(c, f, 9600, 1);
        c.probeSnapshot(p);
        rec(p[P_MODS] > 1000 && p[P_HIN] != p[P_HOUT]);
    }
    {   // 6: POSITIVE CONTROL: an equaliser band must also be detected
        Core c; c.configure(rate, 2, F32, 400); c.setRunning(true, false);
        int ty[1] = {0}; float fr[1] = {1000.f}, gn[1] = {6.f}, q[1] = {1.f};
        c.peq().set(1, ty, fr, gn, q, 1.0f, true, false, false, rate);
        Feed f(c, rate, 2, F32);
        pump(c, f, 9600, 1);
        c.probeSnapshot(p);
        rec(p[P_MODS] > 1000 && p[P_MAXD] > 0);
    }
    {   // 7: a flush starts a new epoch (counters restart, producer and consumer stay consistent)
        Core c; c.configure(rate, 2, I24, 400); c.setBitPerfect(true); c.setRunning(true, false);
        Feed f(c, rate, 2, I24);
        pump(c, f, 4800, 0);
        c.probeSnapshot(p); int64_t ep0 = p[P_EPOCH];
        c.flush();
        pump(c, f, 4800, 0);
        drain(c, f);
        c.probeSnapshot(p);
        rec(p[P_EPOCH] == ep0 + 1 && p[P_MODS] == 0 && p[P_HWR] == p[P_HIN] && p[P_FWR] == p[P_FRAMES]);
    }
    if (n > 0) out[0] = (passed == cases) ? 1 : 0;
    if (n > 1) out[1] = cases;
    if (n > 2) out[2] = passed;
    for (int i = 0; i < cases && 3 + i < n; i++) out[3 + i] = codes[i];
}

inline void guardSelfTest(int64_t* out, int n) {
    int cases = 0, passed = 0;
    int64_t codes[16] = {0};
    auto rec = [&](bool ok) { codes[cases] = ok ? 1 : 0; cases++; if (ok) passed++; };
    const int rate = 48000;
    int64_t g[G_COUNT];
    auto finite = [](const std::vector<uint8_t>& b) { const float* x = (const float*)b.data(); for (size_t i = 0; i < b.size() / 4; i++) if (!std::isfinite(x[i])) return false; return true; };
    auto setup = [&](Core& c) {
        c.configure(rate, 2, F32, 400); c.setRunning(true, false);
        int ty[1] = {0}; float fr[1] = {1000.f}, gn[1] = {3.f}, q[1] = {1.f};
        c.peq().set(1, ty, fr, gn, q, 1.0f, true, false, false, rate);
    };
    std::vector<uint8_t> last;
    {   // 1-3: NaN in a filter: output stays finite, the event is counted, a reset happened, the sound comes back
        Core c; setup(c); Feed f(c, rate, 2, F32);
        pump(c, f, 4800, 1);
        c.requestPoison(1);
        bool allFinite = true;
        for (int i = 0; i < 12; i++) { pump(c, f, 480, 1, &last); if (!finite(last)) allFinite = false; }
        c.guardSnapshot(g);
        rec(allFinite);
        rec(g[G_NONF] >= 1 && g[G_AUTO_RESETS] >= 1 && g[G_BYPASSED] >= 1);
        float pk = 0; const float* x = (const float*)last.data(); for (size_t i = 0; i < last.size() / 4; i++) pk = std::max(pk, std::fabs(x[i]));
        rec(pk > 0.3f && pk < 1.5f);   // the 1 kHz sine (0.5, +3 dB band) is back
    }
    {   // 4: huge value (runaway) is caught as overflow
        Core c; setup(c); Feed f(c, rate, 2, F32);
        pump(c, f, 4800, 1);
        c.requestPoison(2);
        bool allFinite = true; float pk = 0;
        for (int i = 0; i < 12; i++) { pump(c, f, 480, 1, &last); if (!finite(last)) allFinite = false; const float* x = (const float*)last.data(); for (size_t k = 0; k < last.size() / 4; k++) pk = std::max(pk, std::fabs(x[k])); }
        c.guardSnapshot(g);
        rec(allFinite && g[G_OVER] + g[G_NONF] >= 1 && pk < 4.0f);
    }
    {   // 5-6: three events within 5 s latch the chain into bypass; a manual reset releases it
        Core c; setup(c); Feed f(c, rate, 2, F32);
        pump(c, f, 4800, 1);
        for (int k = 0; k < 4; k++) { c.requestPoison(1); pump(c, f, 960, 1, &last); }
        c.guardSnapshot(g);
        rec(g[G_LATCHED] == 1);
        c.requestDspReset();
        pump(c, f, 960, 1, &last);
        c.guardSnapshot(g);
        rec(g[G_LATCHED] == 0 && g[G_MAN_RESETS] == 1 && g[G_LAST_KIND] == 4);
    }
    {   // 7: negative control: with auto-recovery OFF the fault is only counted (NaN is NOT hidden), proving the guard really changes the output
        Core c; setup(c); c.setAutoRecover(false); Feed f(c, rate, 2, F32);
        pump(c, f, 4800, 1);
        c.requestPoison(1);
        bool sawNaN = false;
        for (int i = 0; i < 4; i++) { pump(c, f, 480, 1, &last); if (!finite(last)) sawNaN = true; }
        c.guardSnapshot(g);
        rec(sawNaN && g[G_NONF] >= 1 && g[G_AUTO_RESETS] == 0);
    }
    if (n > 0) out[0] = (passed == cases) ? 1 : 0;
    if (n > 1) out[1] = cases;
    if (n > 2) out[2] = passed;
    for (int i = 0; i < cases && 3 + i < n; i++) out[3 + i] = codes[i];
}

}  // namespace labtest
}  // namespace aura
