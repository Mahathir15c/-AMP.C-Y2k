// Desktop tests for the AuraPlayer native core (ring, PEQ, limiter, render path, fades).
// Build:  g++ -std=c++17 -O2 -I ../../app/src/main/cpp/aura test_core.cpp -o test_core -pthread
// Run:    ./test_core            (self tests)      ./test_core peq in.f32 out.f32 rate ch bands.txt   (cross-check helper)
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <random>
#include <sstream>
#include "aura_render.h"

using namespace aura;
static int fails = 0;
#define CHECK(c, ...) do { if (!(c)) { fails++; printf("FAIL  %s:%d  %s  ", __FILE__, __LINE__, #c); printf(__VA_ARGS__); printf("\n"); } } while (0)

static double measureGainDb(int type, double fc, double gain, double q, double f, int rate) {
    Core c; c.configure(rate, 1, F32, 500); c.setRunning(true, false);
    int ty[1] = {type}; float fr[1] = {(float)fc}, gn[1] = {(float)gain}, qq[1] = {(float)q};
    c.peq().set(1, ty, fr, gn, qq, 1.0f, true, false, true, rate);
    std::vector<float> in(rate), out(rate);
    for (int i = 0; i < rate; i++) in[i] = 0.1f * (float)std::sin(2 * M_PI * f * i / rate);
    // feed through ring + render in chunks of 240
    size_t wp = 0, rp = 0;
    while (rp < (size_t)rate) {
        if (wp < (size_t)rate) wp += c.writeFrames((const uint8_t*)&in[wp], std::min<size_t>(1024, rate - wp));
        size_t n = std::min<size_t>(240, rate - rp);
        std::vector<float> blk(n);
        int got = c.render(blk.data(), (int)n);
        if (got == 0) { if (wp >= (size_t)rate && c.buffered() == 0) break; continue; }
        for (int i = 0; i < got; i++) out[rp + i] = blk[i];
        rp += got;
    }
    double si = 0, so = 0;
    for (int i = rate / 2; i < (int)rp; i++) { si += in[i] * in[i]; so += out[i] * out[i]; }
    return 10 * std::log10(so / si);
}

static void selfTests() {
    // 1. PEQ frequency response against the analytic RBJ values
    double g;
    g = measureGainDb(0, 1000, 6, 1.0, 1000, 48000);  CHECK(std::fabs(g - 6.0) < 0.1, "peak centre %.3f dB", g);
    g = measureGainDb(0, 1000, 6, 1.0, 100, 48000);   CHECK(std::fabs(g) < 0.3, "peak far %.3f dB", g);
    g = measureGainDb(0, 1000, -9, 2.0, 1000, 96000); CHECK(std::fabs(g + 9.0) < 0.1, "cut centre %.3f dB", g);
    g = measureGainDb(1, 200, 5, 0.7071, 30, 44100);  CHECK(std::fabs(g - 5.0) < 0.15, "low shelf dc %.3f dB", g);
    g = measureGainDb(1, 200, 5, 0.7071, 8000, 44100);CHECK(std::fabs(g) < 0.15, "low shelf high %.3f dB", g);
    g = measureGainDb(2, 8000, 4, 0.7071, 18000, 48000); CHECK(std::fabs(g - 4.0) < 0.2, "high shelf top %.3f dB", g);
    g = measureGainDb(2, 8000, 4, 0.7071, 200, 48000);CHECK(std::fabs(g) < 0.1, "high shelf low %.3f dB", g);
    // band above 0.45 fs must be bypassed (same rule as Java)
    g = measureGainDb(0, 21000, 12, 1.0, 21000, 44100); CHECK(std::fabs(g) < 0.05, "bypassed band %.3f dB", g);

    // 2. raw I32 (DoP-like) path is bit exact and ignores EQ / volume
    {
        Core c; c.configure(176400, 2, I32, 200); c.setRunning(true, false); c.setVolume(0.5f);
        int ty[1] = {0}; float fr[1] = {1000}, gn[1] = {12}, qq[1] = {1};
        c.peq().set(1, ty, fr, gn, qq, 0.5f, true, true, true, 176400);
        std::vector<int32_t> in(2 * 20000);
        for (size_t i = 0; i < in.size(); i++) in[i] = (int32_t)((((i / 2) & 1) ? 0xFA : 0x05) << 24) | (int32_t)((i * 2654435761u) & 0x00FFFF00);
        std::vector<int32_t> out; size_t wp = 0;
        std::vector<int32_t> blk(2 * 512);
        for (int guard = 0; guard < 100000 && out.size() < in.size(); guard++) {
            if (wp < 20000) wp += c.writeFrames((const uint8_t*)&in[wp * 2], std::min<size_t>(777, 20000 - wp));
            int got = c.render(blk.data(), 512);
            out.insert(out.end(), blk.begin(), blk.begin() + got * 2);
        }
        CHECK(out.size() == in.size() && std::memcmp(out.data(), in.data(), in.size() * 4) == 0, "I32 stream not bit-exact (%zu vs %zu)", out.size(), in.size());
    }
    // 3. I24 packed bit exact
    {
        Core c; c.configure(96000, 2, I24, 200); c.setRunning(true, false);
        std::vector<uint8_t> in(3 * 2 * 9000); for (size_t i = 0; i < in.size(); i++) in[i] = (uint8_t)(i * 31 + 7);
        std::vector<uint8_t> out, blk(3 * 2 * 300); size_t wp = 0;
        for (int guard = 0; guard < 100000 && out.size() < in.size(); guard++) {
            if (wp < 9000) wp += c.writeFrames(&in[wp * 6], std::min<size_t>(500, 9000 - wp));
            int got = c.render(blk.data(), 300);
            out.insert(out.end(), blk.begin(), blk.begin() + got * 6);
        }
        CHECK(out == in, "I24 stream not bit-exact");
    }
    // 4. float path with everything off is transparent (gain 1)
    {
        Core c; c.configure(48000, 2, F32, 200); c.setRunning(true, false);
        std::vector<float> in(2 * 30000), out, blk(2 * 480); std::mt19937 r(1);
        for (auto& v : in) v = ((int)(r() % 2000) - 1000) / 1000.0f;
        size_t wp = 0;
        for (int guard = 0; guard < 100000 && out.size() < in.size(); guard++) {
            if (wp < 30000) wp += c.writeFrames((const uint8_t*)&in[wp * 2], std::min<size_t>(900, 30000 - wp));
            int got = c.render(blk.data(), 480);
            out.insert(out.end(), blk.begin(), blk.begin() + got * 2);
        }
        // only the 8 ms fade-in at the very start may differ
        size_t skip = 2 * 400; bool same = out.size() == in.size();
        for (size_t i = skip; same && i < in.size(); i++) if (out[i] != in[i]) same = false;
        CHECK(same, "float passthrough not transparent");
    }
    // 5. underflow accounting: no count before the first prime, count after the stream runs dry, none after EOF
    {
        Core c; c.configure(48000, 2, F32, 200); c.setRunning(true, false);
        std::vector<float> blk(2 * 480);
        for (int i = 0; i < 10; i++) c.render(blk.data(), 480);
        CHECK(c.underflows() == 0, "underflow counted before prime");
        std::vector<float> in(2 * 16000, 0.1f); size_t acc = c.writeFrames((const uint8_t*)in.data(), 16000);
        int got_total = 0; for (int i = 0; i < 80; i++) got_total += c.render(blk.data(), 480);
        CHECK((size_t)got_total == acc, "expected %zu frames got %d", acc, got_total);
        CHECK(c.underflows() >= 1, "underflow not counted");
        uint32_t u = c.underflows(); c.setEof(true);
        for (int i = 0; i < 10; i++) c.render(blk.data(), 480);
        CHECK(c.underflows() == u, "underflow counted after EOF");
    }
    // 6. flush drops queued audio (and only that)
    {
        Core c; c.configure(48000, 2, F32, 400); c.setRunning(true, false);
        std::vector<float> a(2 * 10000, 0.25f), b(2 * 6000, -0.25f), blk(2 * 480);
        c.writeFrames((const uint8_t*)a.data(), 10000);
        c.flush();
        c.writeFrames((const uint8_t*)b.data(), 6000);
        CHECK(c.buffered() == 6000, "buffered after flush = %zu", c.buffered());
        int total = 0; bool bad = false;
        for (int i = 0; i < 40; i++) { int got = c.render(blk.data(), 480); for (int k = 0; k < got * 2; k++) if (total + k / 2 > 400 && blk[k] > 0) bad = true; total += got; }
        CHECK(total == 6000 && !bad, "flush delivered %d frames, stale=%d", total, (int)bad);
    }
    // 7. pause fade reaches silence, resume fades in, ring is preserved
    {
        Core c; c.configure(48000, 2, F32, 400); c.setRunning(true, false);
        std::vector<float> a(2 * 20000, 0.5f), blk(2 * 480);
        c.writeFrames((const uint8_t*)a.data(), 20000);
        for (int i = 0; i < 4; i++) c.render(blk.data(), 480);
        size_t before = c.buffered();
        c.requestPauseFade();
        for (int i = 0; i < 3; i++) c.render(blk.data(), 480);
        CHECK(c.silent(), "not silent after fade");
        size_t mid = c.buffered();
        for (int i = 0; i < 5; i++) c.render(blk.data(), 480);
        CHECK(c.buffered() == mid && mid < before && before - mid <= 480 * 3, "ring consumed while paused %zu %zu %zu", before, mid, c.buffered());
        c.setRunning(true, true);
        c.render(blk.data(), 480);
        CHECK(blk[0] < 0.05f && blk[2 * 479] > 0.45f, "resume ramp %f .. %f", blk[0], blk[2 * 479]);
    }
    // 8. soft limiter: below 0.9 untouched, above never exceeds 1.0
    CHECK(Peq::soft(0.5f) == 0.5f && Peq::soft(-0.89f) == -0.89f, "limiter below knee");
    CHECK(std::fabs(Peq::soft(3.0f)) <= 1.0f && std::fabs(Peq::soft(-3.0f)) <= 1.0f && Peq::soft(1.0f) > 0.9f, "limiter ceiling");
    // 9. volume
    {
        Core c; c.configure(48000, 1, F32, 200); c.setRunning(true, false); c.setVolume(0.5f);
        std::vector<float> a(24000, 0.8f), blk(480); c.writeFrames((const uint8_t*)a.data(), 24000);
        float last = 0; for (int i = 0; i < 40; i++) { int got = c.render(blk.data(), 480); if (got) last = blk[got - 1]; }
        CHECK(std::fabs(last - 0.4f) < 0.01f, "volume %f", last);
    }
    // 10. viz tap
    {
        Core c; c.configure(48000, 2, F32, 200); c.setRunning(true, false);
        std::vector<float> a(2 * 12000, 0.3f), blk(2 * 480), v(2048);
        c.writeFrames((const uint8_t*)a.data(), 9000);
        for (int i = 0; i < 20; i++) c.render(blk.data(), 480);
        CHECK(c.copyViz(v.data(), 2048) && std::fabs(v[2047] - 0.3f) < 1e-3, "viz");
    }
    printf(fails ? "\n%d FAILED\n" : "\nALL NATIVE CORE TESTS PASSED\n", fails);
}

// helper for the Java cross-check: peq in.f32 out.f32 rate ch bands.txt   (bands.txt: "preDb on lim" then "type fc gain q" lines)
static int peqCli(char** a) {
    int rate = atoi(a[4]), ch = atoi(a[5]);
    std::ifstream bf(a[6]); double preDb; int on, lim; bf >> preDb >> on >> lim;
    std::vector<int> ty; std::vector<float> fr, gn, qq; int t; double f, gg, q;
    while (bf >> t >> f >> gg >> q) { ty.push_back(t); fr.push_back((float)f); gn.push_back((float)gg); qq.push_back((float)q); }
    std::ifstream in(a[2], std::ios::binary); std::vector<float> d((std::istreambuf_iterator<char>(in)), {});
    in.clear(); in.seekg(0, std::ios::end); size_t bytes = in.tellg(); in.seekg(0); d.resize(bytes / 4); in.read((char*)d.data(), bytes);
    Peq p; p.set((int)ty.size(), ty.data(), fr.data(), gn.data(), qq.data(), (float)std::pow(10.0, preDb / 20.0), on, lim, true, rate); p.refresh();
    p.process(d.data(), (int)(d.size() / ch), ch);
    std::ofstream o(a[3], std::ios::binary); o.write((char*)d.data(), d.size() * 4); return 0;
}

int main(int argc, char** argv) {
    if (argc >= 7 && std::string(argv[1]) == "peq") return peqCli(argv);
    selfTests();
    return fails ? 1 : 0;
}
