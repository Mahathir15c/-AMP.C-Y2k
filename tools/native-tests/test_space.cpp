// 18.8: distance, late reverb, head rotation and meters. g++ -O2 -std=c++17 -I app/src/main/cpp/aura test_space.cpp
#include <cstdio>
#include <cmath>
#include <vector>
#include "aura_amp360.h"
using namespace aura::a360;
static int fails = 0;
static void check(bool ok, const char* what) { std::printf("%s %s\n", ok ? "PASS" : "FAIL", what); fails += !ok; }
struct Res { double e[2] = {0, 0}, tail = 0; float peak = 0; bool finite = true; float lv[12]; };
// 6-channel 5.1 input, noise in one channel for the first half, silence after
static Res run(int ch, int src, const Space& sp, float yaw, int rate = 48000) {
    Renderer r; r.init(rate, 6, 0x60F); Params p; p.room = 0; r.setParams(p); r.setSpace(sp); r.setYaw(yaw);
    const int n = rate * 2;
    std::vector<float> in((size_t)n * 6, 0), out((size_t)n * 2);
    unsigned s = 7;
    for (int i = 0; i < n / 2; i++) { s = s * 1103515245u + 12345u; in[(size_t)i * 6 + src] = 0.2f * ((int)(s >> 16 & 0x7fff) - 16384) / 16384.0f; }
    Res res;
    for (int at = 0; at < n; at += 1000) {
        const int k = std::min(1000, n - at);
        r.process(&in[(size_t)at * 6], &out[(size_t)at * 2], k);
        if (at == 20000) r.levels(res.lv);
    }
    for (int i = 0; i < n; i++) for (int e = 0; e < 2; e++) {
        const float v = out[2 * i + e];
        res.finite &= std::isfinite(v); res.peak = std::fmax(res.peak, std::fabs(v));
        if (i < n / 2) res.e[e] += (double)v * v; else if (i > n / 2 + rate / 10) res.tail += (double)v * v;
    }
    (void)ch;
    return res;
}
static double db(double v) { return 10 * std::log10(v + 1e-20); }
int main() {
    Space mid, near, far, studio, hall;
    near.distance = 0; far.distance = 2;
    studio.reverb = 0.25f; studio.size = 0.2f; hall.reverb = 0.4f; hall.size = 0.85f; hall.absorption = 0.35f;
    const int C = 2;   // FL FR FC LFE SL SR
    const Res m = run(6, C, mid, 0), nr = run(6, C, near, 0), fr = run(6, C, far, 0), st = run(6, C, studio, 0), hl = run(6, C, hall, 0);
    std::printf("  level near %.1f mid %.1f far %.1f dB\n", db(nr.e[0] + nr.e[1]), db(m.e[0] + m.e[1]), db(fr.e[0] + fr.e[1]));
    check(nr.e[0] + nr.e[1] > m.e[0] + m.e[1] && m.e[0] + m.e[1] > fr.e[0] + fr.e[1], "near louder than mid louder than far");
    std::printf("  tail none %.1f studio %.1f hall %.1f dB\n", db(m.tail), db(st.tail), db(hl.tail));
    check(db(hl.tail) > db(st.tail) + 6 && db(st.tail) > db(m.tail) + 10, "late tail grows with room size");
    check(hl.finite && hl.peak <= 0.945f, "hall output finite and under the ceiling");
    check(std::fabs(db(m.e[0]) - db(m.e[1])) < 1.5, "centre is centred");
    const Res right = run(6, C, mid, 1.5708f), left = run(6, C, mid, -1.5708f);
    check(db(right.e[0]) - db(right.e[1]) > 6, "head turned right: the front source moves to the left ear");
    check(db(left.e[1]) - db(left.e[0]) > 6, "head turned left: the front source moves to the right ear");
    check(m.lv[2] > 0.05f && m.lv[0] < 1e-4f, "meter shows the centre speaker only");
    check(right.lv[3] > 0.05f && right.lv[2] < 0.01f, "meter follows the head rotation");
    const Res tiny = run(6, C, mid, 0.01f);
    check(std::fabs(db(tiny.e[0] + tiny.e[1]) - db(m.e[0] + m.e[1])) < 0.3, "no jump for a small head movement");
    for (int rate : {44100, 96000, 192000}) check(run(6, 0, hall, 0.7f, rate).finite, "other sample rates");
    std::printf(fails ? "SPACE TESTS FAILED\n" : "ALL SPACE TESTS PASSED\n");
    return fails;
}
