// usage: test_sofa <file.sofa>
// g++ -O2 -std=c++17 test_sofa.cpp <mysofa objects> -lz
#include <cstdio>
#include <cmath>
#include <vector>
#include "../../app/src/main/cpp/aura/aura_sofa.h"
int main(int argc, char** argv) {
    int fails = 0;
    auto check = [&](bool ok, const char* what) { std::printf("%s %s\n", ok ? "PASS" : "FAIL", what); fails += !ok; };
    const int rates[] = {44100, 48000, 96000};
    for (int rate : rates) {
        aura::a360::Renderer r;
        r.init(rate, 12, 0x2D63F);
        check(!aura::a360::loadSofa(r, "/nonexistent.sofa", rate), "missing file is refused");
        check(aura::a360::loadSofa(r, argv[1], rate), "SOFA loads");
        const int n = rate / 2;
        double e[2] = {0, 0}; float peak = 0; bool finite = true;
        std::vector<float> in((size_t)n * 12, 0.0f), out((size_t)n * 2);
        unsigned seed = 1;
        for (int i = 0; i < n; i++) { seed = seed * 1103515245u + 12345u; in[(size_t)i * 12 + 6] = 0.2f * ((int)(seed >> 16 & 0x7fff) - 16384) / 16384.0f; }  // left side speaker
        r.process(in.data(), out.data(), n);
        for (int i = 0; i < n; i++) for (int k = 0; k < 2; k++) { float v = out[2 * i + k]; finite &= std::isfinite(v); e[k] += v * v; peak = std::fmax(peak, std::fabs(v)); }
        const double ild = 10 * std::log10((e[0] + 1e-20) / (e[1] + 1e-20));
        std::printf("  rate %d: left-side ILD %.1f dB, peak %.3f\n", rate, ild, peak);
        check(finite && peak <= 0.945f, "finite and under the ceiling");
        check(ild > 3, "a left source is louder in the left ear");
    }
    std::printf(fails ? "SOFA TESTS FAILED\n" : "ALL SOFA TESTS PASSED\n");
    return fails;
}
