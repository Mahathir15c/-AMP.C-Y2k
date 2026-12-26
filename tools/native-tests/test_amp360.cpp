// AMP360 host tests: g++ -std=c++17 -O2 -I ../../app/src/main/cpp/aura test_amp360.cpp && ./a.out [dump-dir]
#include "aura_amp360.h"
#include <cstdio>
#include <cstdlib>
#include <random>
#include <string>
using namespace aura::a360;
static int fails = 0;
#define CHECK(c, ...) do { if (!(c)) { fails++; printf("FAIL line %d: ", __LINE__); printf(__VA_ARGS__); printf("\n"); } } while (0)

static std::vector<float> noise(int n, float sd, unsigned seed) {
    std::mt19937 g(seed); std::normal_distribution<float> d(0, sd);
    std::vector<float> v(n); for (auto& x : v) x = d(g); return v;
}
static double energy(const std::vector<float>& o, int ch, int from) {
    double e = 0; for (size_t i = from; i < o.size() / 2; i++) e += (double)o[2 * i + ch] * o[2 * i + ch]; return e;
}
// one object at (x,y,z): returns stereo render of white noise
static std::vector<float> object(float x, float y, float z, int rate = 48000, float size = 0) {
    Renderer r; r.init(rate, 1, 0x4);
    Source s; s.x = x; s.y = y; s.z = z; s.size = size;
    r.setSource(0, s); r.reset();
    Params p; p.room = 0; r.setParams(p);
    auto in = noise(rate, 0.05f, 7); std::vector<float> out(rate * 2);
    r.process(in.data(), out.data(), rate);
    return out;
}
// interaural delay in samples; positive = right ear later (source on the left)
static int itd(const std::vector<float>& o) {
    // low-pass first: interaural time difference is a low-frequency cue
    std::vector<float> a, b; float l = 0, r = 0;
    for (size_t i = 0; i < o.size() / 2; i++) { l += 0.15f * (o[2 * i] - l); r += 0.15f * (o[2 * i + 1] - r); a.push_back(l); b.push_back(r); }
    double best = -1e30; int bl = 0;
    for (int lag = -48; lag <= 48; lag++) { double c = 0; for (int i = 4000; i < 24000; i++) c += a[i] * b[i + lag]; if (c > best) { best = c; bl = lag; } }
    return bl;
}

int main(int argc, char** argv) {
    // 1. panner keeps energy everywhere and hits single speakers at speaker positions
    for (float x = -1; x <= 1.001f; x += 0.1f) for (float y = -1; y <= 1.001f; y += 0.1f) for (float z = 0; z <= 1.001f; z += 0.1f) {
        float g[SPEAKERS]; panGains(x, y, z, 0, g); double e = 0; for (float v : g) { e += v * v; CHECK(v >= -1e-6f, "neg gain"); }
        CHECK(std::fabs(e - 1) < 1e-4, "energy %f at %f %f %f", e, x, y, z);
    }
    for (int s = 0; s < SPEAKERS; s++) { float g[SPEAKERS]; panGains(SPK_POS[s][0], SPK_POS[s][1], SPK_POS[s][2], 0, g); CHECK(g[s] > 0.999f, "speaker %d gain %f", s, g[s]); }
    // 2. direction cues
    auto left = object(-1, 0, 0), right = object(1, 0, 0), front = object(0, 1, 0), back = object(0, -1, 0), top = object(0, 0, 1);
    double ildL = 10 * log10(energy(left, 0, 4000) / energy(left, 1, 4000)), ildR = 10 * log10(energy(right, 0, 4000) / energy(right, 1, 4000));
    printf("ILD left %.1f dB, right %.1f dB, front %.1f dB\n", ildL, ildR, 10 * log10(energy(front, 0, 4000) / energy(front, 1, 4000)));
    CHECK(ildL > 6, "left ILD"); CHECK(ildR < -6, "right ILD");
    printf("ITD left %d, right %d, front %d samples @48k\n", itd(left), itd(right), itd(front));
    CHECK(itd(left) >= 20 && itd(left) <= 42, "left ITD"); CHECK(itd(right) <= -20 && itd(right) >= -42, "right ITD"); CHECK(std::abs(itd(front)) <= 3, "front ITD");
    // 3. loudness stays usable around the sphere; no silent directions
    double ref = energy(front, 0, 4000) + energy(front, 1, 4000);
    for (auto* o : {&left, &right, &back, &top}) { double d = 10 * log10((energy(*o, 0, 4000) + energy(*o, 1, 4000)) / ref); printf("level vs front %.1f dB\n", d); CHECK(std::fabs(d) < 7, "level %f", d); }
    // 4. block size independence, delay, reset
    {
        auto in = noise(2 * 30000, 0.1f, 3);
        Renderer a, b; a.init(48000, 2, 3); b.init(48000, 2, 3);
        std::vector<float> oa(60000), ob(60000);
        a.process(in.data(), oa.data(), 30000);
        for (int p = 0, k = 1; p < 30000; k = (k * 7 + 3) % 1500 + 1) { int n = std::min(k, 30000 - p); b.process(in.data() + 2 * p, ob.data() + 2 * p, n); p += n; }
        CHECK(oa == ob, "chunk size changes the output");
        a.reset(); std::vector<float> oc(60000); a.process(in.data(), oc.data(), 30000);
        double diff = 0; for (size_t i = 0; i < oc.size(); i++) diff = std::max(diff, (double)std::fabs(oc[i] - oa[i]));
        CHECK(diff < 1e-6, "reset not clean %g", diff);
    }
    // 5. never above the ceiling, never NaN, every rate / channel layout
    for (int rate : {44100, 48000, 96000, 192000, 384000}) for (int ch : {1, 2, 6, 8, 12, 32}) {
        Renderer r; r.init(rate, ch, 0);
        int n = rate / 4; auto in = noise(n * ch, 0.7f, 11); in[5] = NAN; in[9] = INFINITY;
        std::vector<float> out(n * 2); r.process(in.data(), out.data(), n);
        float pk = 0; bool fin = true; for (float v : out) { fin &= std::isfinite(v); pk = std::max(pk, std::fabs(v)); }
        CHECK(fin && pk <= 0.9441f && pk > 0.05f, "rate %d ch %d peak %f", rate, ch, pk);
    }
    // 6. a moving object does not click
    {
        Renderer r; r.init(48000, 1, 0x4); std::vector<float> in(512), out(1024); float prev = 0, maxStep = 0; double ph = 0;
        for (int b = 0; b < 400; b++) {
            float a = b * 0.05f; Source s; s.x = std::sin(a); s.y = std::cos(a); r.setSource(0, s);
            for (auto& v : in) { v = 0.3f * (float)std::sin(ph); ph += 2 * M_PI * 300 / 48000; }
            r.process(in.data(), out.data(), 512);
            for (int i = 0; i < 512; i++) { if (b > 20) maxStep = std::max(maxStep, std::fabs(out[2 * i] - prev)); prev = out[2 * i]; }
        }
        printf("moving object max sample step %.4f\n", maxStep); CHECK(maxStep < 0.04f, "click");
    }
    if (argc > 1) {   // data for the graphs
        std::string d = argv[1];
        FILE* f = fopen((d + "/dirs.csv").c_str(), "w"); fprintf(f, "az,ild,itd\n");
        for (int az = -180; az <= 180; az += 10) {
            float a = az * PI / 180, x = -std::sin(a), y = std::cos(a), m = std::max(std::fabs(x), std::fabs(y));
            auto o = object(x / m, y / m, 0);
            fprintf(f, "%d,%f,%f\n", az, 10 * log10(energy(o, 0, 4000) / energy(o, 1, 4000)), itd(o) / 48.0);
        }
        fclose(f);
        auto dump = [&](const char* name, int ch, std::vector<float> in) {
            Renderer r; r.init(48000, ch, 0); std::vector<float> out(in.size() / ch * 2); r.process(in.data(), out.data(), (int)(in.size() / ch));
            FILE* g = fopen((d + "/" + name).c_str(), "wb"); fwrite(out.data(), 4, out.size(), g); fclose(g);
        };
        auto m = noise(48000 * 8, 0.08f, 5);
        std::vector<float> st(m.size() * 2); for (size_t i = 0; i < m.size(); i++) st[2 * i] = st[2 * i + 1] = m[i];
        dump("mono_as_stereo.f32", 2, st);
        dump("stereo_wide.f32", 2, noise(48000 * 16, 0.08f, 6));
        FILE* g = fopen((d + "/in.f32").c_str(), "wb"); fwrite(st.data(), 4, st.size(), g); fclose(g);
    }
    printf(fails ? "%d AMP360 TESTS FAILED\n" : "ALL AMP360 TESTS PASSED\n", fails);
    return fails ? 1 : 0;
}
