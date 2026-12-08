// AMP.C 10.0 desktop tests: 32-filter PEQ (all 7 types), graphic-EQ layouts, compressor, saturation, dynamic EQ,
// bypass / bit-perfect separation, parameter changes during playback (thread safety), limiter ceiling, underflow counter.
// Build: g++ -std=c++17 -O2 -Wall -I ../../app/src/main/cpp/aura test_fx.cpp -o test_fx -pthread
// Every check uses synthetic signals and analytic / independently computed references.
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <random>
#include <thread>
#include <vector>
#include "aura_render.h"

using namespace aura;
static int fails = 0, checks = 0;
#define CHECK(c, ...) do { checks++; if (!(c)) { fails++; printf("FAIL  line %d  %s  ", __LINE__, #c); printf(__VA_ARGS__); printf("\n"); } } while (0)

static const int RATE = 48000;

static std::vector<float> sine(double f, double amp, int n, int ch = 1, int rate = RATE) {
    std::vector<float> v((size_t)n * ch);
    for (int i = 0; i < n; i++) for (int c = 0; c < ch; c++) v[(size_t)i * ch + c] = (float)(amp * std::sin(2 * M_PI * f * i / rate));
    return v;
}
static double rmsOf(const std::vector<float>& v, size_t a, size_t b) { double s = 0; for (size_t i = a; i < b; i++) s += (double)v[i] * v[i]; return std::sqrt(s / (double)(b - a)); }
static double dbOf(double x) { return 20 * std::log10(std::max(x, 1e-12)); }

// gain (dB) of a Peq configuration at frequency f (mono, steady state)
static double peqGain(int n, const int* ty, const float* fr, const float* gn, const float* qq, double f, float pre = 1.0f) {
    Peq p;
    p.set(n, ty, fr, gn, qq, pre, true, false, true, RATE);
    p.refresh();
    std::vector<float> in = sine(f, 0.1, RATE), out = in;
    p.process(out.data(), RATE, 1);
    return dbOf(rmsOf(out, RATE / 2, RATE) / rmsOf(in, RATE / 2, RATE));
}
static double one(int type, double fc, double gain, double q, double f) {
    int ty[1] = {type}; float fr[1] = {(float)fc}, gn[1] = {(float)gain}, qq[1] = {(float)q};
    return peqGain(1, ty, fr, gn, qq, f);
}

static void testFilterTypes() {
    // peaking: centre gain, far-away neutrality
    CHECK(std::fabs(one(0, 1000, 6, 1.0, 1000) - 6.0) < 0.1, "peak centre");
    CHECK(std::fabs(one(0, 1000, -9, 2.0, 1000) + 9.0) < 0.1, "peak cut centre");
    CHECK(std::fabs(one(0, 1000, 6, 1.0, 50)) < 0.15 && std::fabs(one(0, 1000, 6, 1.0, 15000)) < 0.4, "peak far-away is flat");
    // Q behaviour: -3 dB-of-the-boost bandwidth gets narrower when Q rises (analytic: half-gain points at fc*(sqrt(1+1/(4Q^2))+-1/(2Q)) for small gains - compare ordering and ratio)
    double wide = one(0, 1000, 12, 0.5, 2000), narrow = one(0, 1000, 12, 4.0, 2000);
    CHECK(wide > narrow + 3.0, "lower Q is broader (%.2f vs %.2f dB at 2 kHz)", wide, narrow);
    // low shelf / high shelf
    CHECK(std::fabs(one(1, 200, 8, 0.7071, 30) - 8.0) < 0.3, "low shelf passband %.2f", one(1, 200, 8, 0.7071, 30));
    CHECK(std::fabs(one(1, 200, 8, 0.7071, 10000)) < 0.3, "low shelf stopband");
    CHECK(std::fabs(one(2, 4000, -7, 0.7071, 18000) + 7.0) < 0.4, "high shelf passband %.2f", one(2, 4000, -7, 0.7071, 18000));
    CHECK(std::fabs(one(2, 4000, -7, 0.7071, 100)) < 0.2, "high shelf stopband");
    // low-pass: -3.01 dB at fc for Q = 1/sqrt2, 12 dB/oct slope
    CHECK(std::fabs(one(3, 2000, 0, 0.70710678, 2000) + 3.01) < 0.1, "LPF -3 dB at fc: %.2f", one(3, 2000, 0, 0.70710678, 2000));
    CHECK(std::fabs(one(3, 2000, 0, 0.70710678, 100)) < 0.05, "LPF passband");
    double s1 = one(3, 1000, 0, 0.70710678, 4000), s2 = one(3, 1000, 0, 0.70710678, 8000);   // well below Nyquist: bilinear warping is small here
    CHECK(std::fabs((s1 - s2) - 12.0) < 1.5, "LPF slope ~12 dB/oct (%.2f dB per octave)", s1 - s2);
    // high-pass
    CHECK(std::fabs(one(4, 500, 0, 0.70710678, 500) + 3.01) < 0.1, "HPF -3 dB at fc: %.2f", one(4, 500, 0, 0.70710678, 500));
    CHECK(std::fabs(one(4, 500, 0, 0.70710678, 10000)) < 0.05, "HPF passband");
    CHECK(one(4, 500, 0, 0.70710678, 62.5) < -30.0, "HPF stopband %.1f dB at 3 octaves below", one(4, 500, 0, 0.70710678, 62.5));
    // notch: deep null at fc, flat elsewhere
    CHECK(one(5, 1000, 0, 5.0, 1000) < -40.0, "notch depth %.1f dB", one(5, 1000, 0, 5.0, 1000));
    CHECK(std::fabs(one(5, 1000, 0, 5.0, 100)) < 0.1 && std::fabs(one(5, 1000, 0, 5.0, 10000)) < 0.1, "notch flat away from fc");
    // all-pass: unity magnitude everywhere
    double worst = 0;
    for (double f : {50., 300., 1000., 1500., 7000., 18000.}) worst = std::max(worst, std::fabs(one(6, 1000, 0, 1.0, f)));
    CHECK(worst < 0.03, "all-pass magnitude flat (worst %.3f dB)", worst);
    // all-pass phase: -90 degrees at fc (RBJ APF with the biquad's own definition) - check via impulse response / DFT
    {
        Peq p; int ty[1] = {6}; float fr[1] = {1000.f}, gn[1] = {0.f}, qq[1] = {0.7071f};
        p.set(1, ty, fr, gn, qq, 1.f, true, false, true, RATE); p.refresh();
        std::vector<float> x(8192, 0.f); x[0] = 1.f; p.process(x.data(), (int)x.size(), 1);
        double re = 0, im = 0; for (size_t i = 0; i < x.size(); i++) { double w = 2 * M_PI * 1000.0 * (double)i / RATE; re += x[i] * std::cos(w); im -= x[i] * std::sin(w); }
        double ph = std::atan2(im, re) * 180.0 / M_PI;
        CHECK(std::fabs(std::fabs(ph) - 180.0) < 3.0, "all-pass phase at fc is +-180 deg (%.1f)", ph);   // 2nd-order APF: 180 deg at centre
    }
    // frequency accuracy: peak position of a boost at 3150 Hz
    {
        int ty[1] = {0}; float fr[1] = {3150.f}, gn[1] = {10.f}, qq[1] = {3.f};
        double best = 0, bf = 0;
        for (double f = 2500; f <= 4000; f += 25) { double g = peqGain(1, ty, fr, gn, qq, f); if (g > best) { best = g; bf = f; } }
        CHECK(std::fabs(bf - 3150) <= 50, "peak at %.0f Hz (want 3150)", bf);
        CHECK(std::fabs(best - 10.0) < 0.2, "peak gain %.2f dB (want 10)", best);
    }
}

static void testManyFilters() {
    // 32 filters: each a +1 dB peak at distinct centres; response at a centre = analytic sum of all filters
    int ty[32]; float fr[32], gn[32], qq[32];
    for (int i = 0; i < 32; i++) { ty[i] = 0; fr[i] = 40.f * std::pow(2.f, i * 0.25f); gn[i] = (i % 2) ? 1.f : -1.f; qq[i] = 2.f; }
    Peq p; p.set(32, ty, fr, gn, qq, 1.f, true, false, true, RATE); p.refresh();
    int used = 0; for (int i = 0; i < 32; i++) if (fr[i] < 0.45 * RATE) used++;
    CHECK(used == 32 || used >= 28, "frequency plan covers the slots (%d)", used);
    // analytic reference using the same RBJ formulas, evaluated at one test frequency
    auto ref = [&](double f) {
        double tot = 0;
        for (int i = 0; i < 32; i++) {
            if (!(fr[i] < 0.45 * RATE)) continue;
            double c[5]; Peq::coefs(0, RATE, fr[i], gn[i], qq[i], c);
            double w = 2 * M_PI * f / RATE, c1 = std::cos(w), s1 = std::sin(w), c2 = std::cos(2 * w), s2 = std::sin(2 * w);
            double nr = c[0] + c[1] * c1 + c[2] * c2, ni = -(c[1] * s1 + c[2] * s2), dr = 1 + c[3] * c1 + c[4] * c2, di = -(c[3] * s1 + c[4] * s2);
            tot += 10 * std::log10((nr * nr + ni * ni) / (dr * dr + di * di));
        }
        return tot;
    };
    double worst = 0;
    for (double f : {45., 100., 400., 1500., 5000., 12000.}) {
        std::vector<float> in = sine(f, 0.1, RATE), out = in;
        Peq q; q.set(32, ty, fr, gn, qq, 1.f, true, false, true, RATE); q.refresh(); q.process(out.data(), RATE, 1);
        double g = dbOf(rmsOf(out, RATE / 2, RATE) / rmsOf(in, RATE / 2, RATE));
        worst = std::max(worst, std::fabs(g - ref(f)));
    }
    CHECK(worst < 0.05, "32 cascaded filters match the analytic sum (worst error %.4f dB)", worst);
    // a 33rd filter is ignored, not an overflow
    int ty2[40] = {0}; float fr2[40], gn2[40], qq2[40]; for (int i = 0; i < 40; i++) { fr2[i] = 1000.f + i; gn2[i] = 0.f; qq2[i] = 1.f; }
    Peq big; big.set(40, ty2, fr2, gn2, qq2, 1.f, true, false, true, RATE); big.refresh();
    std::vector<float> z(480, 0.1f); big.process(z.data(), 480, 1);
    CHECK(std::isfinite(z[479]), "n > 32 is clamped safely");
}

static void testBypassAndPre() {
    // EQ off: bit-exact pass through
    Peq p; int ty[1] = {0}; float fr[1] = {1000.f}, gn[1] = {12.f}, qq[1] = {1.f};
    p.set(1, ty, fr, gn, qq, 0.5f, false, false, true, RATE); p.refresh();
    std::vector<float> in = sine(1000, 0.3, 4800), out = in; p.process(out.data(), 4800, 1);
    CHECK(in == out, "global bypass is bit-exact");
    // pre-amp
    double g = peqGain(1, ty, fr, gn, qq, 100.0, 0.5f);
    CHECK(std::fabs(g - (-6.02)) < 0.2, "pre-amp -6 dB away from the boost (%.2f)", g);
    // per-filter bypass = filter absent (host side does it by not passing the filter): n = 0 -> flat
    double g0 = peqGain(0, ty, fr, gn, qq, 1000.0);
    CHECK(std::fabs(g0) < 0.001, "no filters -> flat");
    // filters above 0.45 fs are skipped
    int tyh[1] = {0}; float frh[1] = {23000.f}, gnh[1] = {12.f}, qqh[1] = {1.f};
    CHECK(std::fabs(peqGain(1, tyh, frh, gnh, qqh, 1000.0)) < 0.001, "filter above 0.45 fs is bypassed");
}

static void testGraphicEq() {
    for (int mode : {10, 15, 31}) {
        const int n = GraphicLayout::count(mode);
        const float* f = GraphicLayout::freqs(mode);
        bool inc = true; for (int i = 1; i < n; i++) if (!(f[i] > f[i - 1])) inc = false;
        CHECK(inc, "mode %d frequencies strictly increase", mode);
        // one band at +6 dB: reading at that centre is ~6 dB (neighbours add a little), 3 octaves away ~0
        int k = n / 2;
        int ty[1] = {0}; float fr[1] = {f[k]}, gn[1] = {6.f}, qq[1] = {GraphicLayout::q(mode)};
        CHECK(std::fabs(peqGain(1, ty, fr, gn, qq, f[k]) - 6.f) < 0.15, "mode %d centre gain", mode);
        CHECK(std::fabs(peqGain(1, ty, fr, gn, qq, f[k] * 8.f)) < 0.7 || f[k] * 8 > 20000, "mode %d band is local", mode);
    }
    CHECK(GraphicLayout::count(31) == 31 && GraphicLayout::count(15) == 15 && GraphicLayout::count(10) == 10, "band counts");
    // ISO check: 1 kHz exists in every mode
    for (int mode : {10, 15, 31}) { bool has = false; for (int i = 0; i < GraphicLayout::count(mode); i++) if (GraphicLayout::freqs(mode)[i] == 1000.f) has = true; CHECK(has, "mode %d has 1 kHz", mode); }
}

static void testCompressor() {
    // static curve: steady tone 0.5 dB steps; output level = thr + (in - thr)/ratio above the knee
    auto outLevel = [&](double inDb, double thr, double ratio, double knee) {
        Compressor c; c.prepare(RATE); CompParams p; p.on = true; p.thrDb = (float)thr; p.ratio = (float)ratio; p.kneeDb = (float)knee; p.attMs = 1.f; p.relMs = 50.f; c.set(p); c.refresh();
        std::vector<float> x = sine(1000, std::pow(10.0, inDb / 20.0), RATE);
        for (size_t o = 0; o < x.size(); o += 480) c.process(&x[o], 480, 1);
        return dbOf(rmsOf(x, RATE / 2, RATE) * std::sqrt(2.0));  // peak-equivalent dBFS
    };
    CHECK(std::fabs(outLevel(-30, -20, 4, 0) + 30) < 0.15, "below threshold untouched: %.2f", outLevel(-30, -20, 4, 0));
    double o = outLevel(-4, -20, 4, 0);   // 16 dB over -> 4 dB over -> -16 dBFS
    CHECK(std::fabs(o + 16.0) < 0.6, "4:1 above threshold: %.2f (want -16)", o);
    o = outLevel(-4, -20, 10, 0);
    CHECK(std::fabs(o - (-20 + 16 / 10.0)) < 0.6, "10:1: %.2f (want -18.4)", o);
    // soft knee: at the threshold the reduction is half the knee-curve value, less than hard knee would give just above
    double kneeAt = outLevel(-20, -20, 4, 10) + 20;     // inside the knee (over = 0): reduction = slope*(knee/2)^2/(2 knee)
    CHECK(kneeAt < -0.1 && kneeAt > -1.2, "soft knee gives a little reduction at threshold (%.2f dB)", kneeAt);
    // makeup
    Compressor c; c.prepare(RATE); CompParams p; p.on = true; p.thrDb = -20.f; p.ratio = 2.f; p.kneeDb = 0.f; p.makeupDb = 6.f; c.set(p); c.refresh();
    std::vector<float> q = sine(1000, 0.01, 4800); c.process(q.data(), 4800, 1);
    CHECK(std::fabs(dbOf(rmsOf(q, 2400, 4800) / (0.01 / std::sqrt(2.0))) - 6.0) < 0.1, "make-up gain applied");
    // attack / release timing: step from quiet to loud, reduction reaches 63% of its final value in ~attack ms
    {
        Compressor a; a.prepare(RATE); CompParams ap; ap.on = true; ap.thrDb = -30.f; ap.ratio = 8.f; ap.kneeDb = 0.f; ap.attMs = 20.f; ap.relMs = 200.f; a.set(ap); a.refresh();
        std::vector<float> x(RATE / 2, 0.5f);
        std::vector<float> o2 = x; a.process(o2.data(), (int)o2.size(), 1);
        double finalGr = dbOf(o2.back() / 0.5), at20 = dbOf(o2[(size_t)(0.020 * RATE)] / 0.5);
        double frac = at20 / finalGr;
        CHECK(frac > 0.5 && frac < 0.75, "attack time constant: %.2f of final reduction after one attack time (want ~0.63)", frac);
    }
    // stereo link: both channels get the same gain (no image shift)
    {
        Compressor s; s.prepare(RATE); CompParams sp; sp.on = true; sp.thrDb = -20.f; sp.ratio = 6.f; sp.kneeDb = 0.f; s.set(sp); s.refresh();
        std::vector<float> st((size_t)RATE * 2); for (int i = 0; i < RATE; i++) { st[2 * i] = 0.8f * (float)std::sin(2 * M_PI * 440 * i / RATE); st[2 * i + 1] = 0.08f * (float)std::sin(2 * M_PI * 440 * i / RATE); }
        std::vector<float> ref = st; s.process(st.data(), RATE, 2);
        double gl = std::fabs(st[2 * 30000] / ref[2 * 30000]), gr = std::fabs(st[2 * 30000 + 1] / ref[2 * 30000 + 1]);
        CHECK(std::fabs(gl - gr) < 1e-4, "linked gain identical for both channels (%.5f vs %.5f)", gl, gr);
    }
    // bypass: bit-exact
    Compressor off; off.prepare(RATE); std::vector<float> a = sine(1000, 0.9, 4800), b = a; off.process(b.data(), 4800, 1);
    CHECK(a == b, "compressor off is bit-exact");
}

static void testSaturator() {
    Saturator s; SatParams p; p.on = true; p.driveDb = 18.f; p.mix = 1.f; s.set(p); s.refresh();
    std::vector<float> small = sine(1000, 0.001, 4800), o = small; s.process(o.data(), 4800);
    CHECK(std::fabs(dbOf(rmsOf(o, 2400, 4800) / rmsOf(small, 2400, 4800))) < 0.05, "small signals pass at unity gain");
    std::vector<float> big = sine(1000, 0.9, 4800), ob = big; s.process(ob.data(), 4800);
    double peak = 0; for (float v : ob) peak = std::max(peak, (double)std::fabs(v));
    CHECK(peak < 0.9 && peak > 0.1, "large signals are rounded (peak %.3f)", peak);
    // odd-order harmonics only (symmetric): second-harmonic energy ~0, third harmonic present
    std::vector<float> t = sine(1000, 0.5, 48000), ot = t; s.process(ot.data(), 48000);
    auto bin = [&](int h) { double re = 0, im = 0; for (int i = 0; i < 48000; i++) { double w = 2 * M_PI * 1000.0 * h * i / 48000.0; re += ot[i] * std::cos(w); im += ot[i] * std::sin(w); } return std::sqrt(re * re + im * im) / 24000.0; };
    CHECK(bin(2) < 1e-4 && bin(3) > 1e-2, "odd harmonics only (H2 %.2e, H3 %.2e)", bin(2), bin(3));
    Saturator off; std::vector<float> a = sine(1000, 0.9, 480), b = a; off.process(b.data(), 480); CHECK(a == b, "saturation off is bit-exact");
}

static void testDynEq() {
    auto run = [&](double toneDb, int mode) {
        DynEq d; d.prepare(RATE); DynEqParams p; p.on = true; p.n = 1; p.b[0].on = true; p.b[0].f = 3000.f; p.b[0].q = 2.f; p.b[0].thrDb = -30.f; p.b[0].ratio = 4.f;
        p.b[0].rangeDb = -9.f; p.b[0].attMs = 2.f; p.b[0].relMs = 40.f; p.b[0].mode = mode; d.set(p); d.refresh();
        std::vector<float> x = sine(3000, std::pow(10.0, toneDb / 20.0), RATE);
        for (size_t o = 0; o < x.size(); o += 256) d.process(&x[o], (int)std::min<size_t>(256, x.size() - o), 1);
        std::vector<float> in = sine(3000, std::pow(10.0, toneDb / 20.0), RATE);
        return dbOf(rmsOf(x, RATE / 2, RATE) / rmsOf(in, RATE / 2, RATE));
    };
    double quiet = run(-50, 0), loud = run(-6, 0);
    CHECK(std::fabs(quiet) < 0.3, "below threshold: untouched (%.2f dB)", quiet);
    CHECK(loud < -4.0 && loud > -9.6, "above threshold: cut limited by range (%.2f dB)", loud);
    // out-of-band content is not touched by a band at 3 kHz
    {
        DynEq d; d.prepare(RATE); DynEqParams p; p.on = true; p.n = 1; p.b[0].on = true; p.b[0].f = 3000.f; p.b[0].q = 4.f; p.b[0].thrDb = -40.f; p.b[0].ratio = 6.f; p.b[0].rangeDb = -12.f; d.set(p); d.refresh();
        std::vector<float> x = sine(200, 0.5, RATE), in = x; for (size_t o = 0; o < x.size(); o += 256) d.process(&x[o], (int)std::min<size_t>(256, x.size() - o), 1);
        CHECK(std::fabs(dbOf(rmsOf(x, RATE / 2, RATE) / rmsOf(in, RATE / 2, RATE))) < 0.3, "band is selective");
    }
    double boostBelow = run(-60, 2);
    CHECK(boostBelow > 0.0 + 0.5, "mode 2 boosts quiet material (%.2f dB)", boostBelow);
    DynEq off; off.prepare(RATE); std::vector<float> a = sine(3000, 0.5, 480), b = a; off.process(b.data(), 480, 1); CHECK(a == b, "dynamic EQ off is bit-exact");
}

// Core: end-to-end path with the documented chain order
static std::vector<float> through(Core& c, const std::vector<float>& in, int ch) {
    const size_t frames = in.size() / ch;
    std::vector<float> out(in.size());
    size_t wp = 0, rp = 0; int idle = 0;
    while (rp < frames && idle < 100000) {
        if (wp < frames) wp += c.writeFrames((const uint8_t*)&in[wp * ch], std::min<size_t>(1024, frames - wp)) ;
        if (wp >= frames) c.setEof(true);
        size_t n = std::min<size_t>(240, frames - rp);
        std::vector<float> blk(n * ch);
        int got = c.render(blk.data(), (int)n);
        if (got == 0) { idle++; continue; }
        idle = 0;
        std::memcpy(&out[rp * ch], blk.data(), (size_t)got * ch * sizeof(float));
        rp += got;
    }
    out.resize(rp * ch);
    return out;
}

static void testCoreChain() {
    // (a) bit-perfect bypass: every 10.0 stage enabled, output equals input after the 8 ms start fade
    {
        Core c; c.configure(RATE, 2, F32, 500); c.setRunning(true, false);
        int ty[1] = {0}; float fr[1] = {1000.f}, gn[1] = {12.f}, qq[1] = {1.f};
        c.peq().set(1, ty, fr, gn, qq, 0.5f, true, true, true, RATE);
        c.geq().set(1, ty, fr, gn, qq, 0.5f, true, false, true, RATE);
        CompParams cp; cp.on = true; cp.thrDb = -40.f; cp.ratio = 10.f; c.comp().set(cp);
        SatParams sp; sp.on = true; sp.driveDb = 24.f; sp.mix = 1.f; c.sat().set(sp);
        DynEqParams dp; dp.on = true; dp.n = 1; dp.b[0].on = true; dp.b[0].thrDb = -60.f; c.dynEq().set(dp);
        c.setLimiter(true, -6.f, 100.f);
        c.setBitPerfect(true);
        std::vector<float> in = sine(1000, 0.7, RATE, 2), out = through(c, in, 2);
        size_t from = 2000, same = 0, tot = 0;
        for (size_t i = from; i < out.size(); i++) { tot++; if (out[i] == in[i]) same++; }
        CHECK(out.size() > 40000 && same == tot, "bit-perfect: %zu / %zu samples identical", same, tot);
        CHECK(c.alteredBlocks() <= 3, "altered-block counter stays at the start fade only (%u)", c.alteredBlocks());
    }
    // (b) same stages, processed mode: output differs and respects the limiter ceiling
    {
        Core c; c.configure(RATE, 2, F32, 500); c.setRunning(true, false);
        int ty[1] = {0}; float fr[1] = {1000.f}, gn[1] = {12.f}, qq[1] = {1.f};
        c.peq().set(1, ty, fr, gn, qq, 1.0f, true, false, true, RATE);
        c.setLimiter(true, -3.f, 100.f);
        std::vector<float> in = sine(1000, 0.7, RATE, 2), out = through(c, in, 2);
        double pk = 0; for (size_t i = 20000; i < out.size(); i++) pk = std::max(pk, (double)std::fabs(out[i]));
        double ceil = std::pow(10.0, -3.0 / 20.0);
        CHECK(pk <= ceil * 1.01, "limiter ceiling holds: peak %.4f <= %.4f", pk, ceil);
        CHECK(pk > ceil * 0.8, "limiter is not over-attenuating (%.4f)", pk);
    }
    // (c) graphic EQ and parametric EQ are independent stages: both active -> gains add; neither double-processes alone
    {
        auto gainAt = [&](bool geqOn, bool peqOn) {
            Core c; c.configure(RATE, 1, F32, 500); c.setRunning(true, false);
            int ty[1] = {0}; float fr[1] = {1000.f}, gn[1] = {6.f}, qq[1] = {1.f};
            c.geq().set(1, ty, fr, gn, qq, 1.f, geqOn, false, true, RATE);
            c.peq().set(1, ty, fr, gn, qq, 1.f, peqOn, false, true, RATE);
            std::vector<float> in = sine(1000, 0.05, RATE, 1), out = through(c, in, 1);
            return dbOf(rmsOf(out, RATE / 2, out.size()) / rmsOf(in, RATE / 2, in.size()));
        };
        CHECK(std::fabs(gainAt(true, false) - 6.0) < 0.2, "graphic EQ alone: +6 dB (%.2f)", gainAt(true, false));
        CHECK(std::fabs(gainAt(false, true) - 6.0) < 0.2, "parametric EQ alone: +6 dB");
        CHECK(std::fabs(gainAt(true, true) - 12.0) < 0.3, "both enabled explicitly: +12 dB");
        CHECK(std::fabs(gainAt(false, false)) < 0.05, "both off: flat");
    }
    // (d) underflow diagnostics: starving the ring bumps the counter
    {
        Core c; c.configure(RATE, 2, F32, 200); c.setRunning(true, false);
        std::vector<float> in = sine(440, 0.3, 2000, 2); c.writeFrames((const uint8_t*)in.data(), 2000);
        std::vector<float> blk(240 * 2);
        for (int i = 0; i < 20; i++) c.render(blk.data(), 240);
        CHECK(c.underflows() >= 1, "underflow counted (%u)", c.underflows());
        bool finite = true; for (float v : blk) if (!std::isfinite(v)) finite = false; CHECK(finite, "silence after underflow is finite");
    }
}

static void testThreadSafety() {
    // Parameter changes from another thread while the audio thread renders: no crash, no NaN/Inf, bounded output.
    Core c; c.configure(RATE, 2, F32, 400); c.setRunning(true, false);
    std::atomic<bool> stop{false};
    std::thread writer([&] {
        std::mt19937 rng(7);
        while (!stop.load()) {
            int n = 1 + (int)(rng() % 32);
            int ty[32]; float fr[32], gn[32], qq[32];
            for (int i = 0; i < n; i++) { ty[i] = (int)(rng() % 7); fr[i] = 30.f + (float)(rng() % 15000); gn[i] = (float)((int)(rng() % 25) - 12); qq[i] = 0.3f + (float)(rng() % 80) / 10.f; }
            c.peq().set(n, ty, fr, gn, qq, 0.5f, (rng() & 1) != 0, true, (rng() & 7) == 0, RATE);
            c.geq().set(n, ty, fr, gn, qq, 0.5f, (rng() & 1) != 0, false, false, RATE);
            CompParams cp; cp.on = (rng() & 1) != 0; cp.thrDb = -30.f + (float)(rng() % 25); cp.ratio = 1.f + (float)(rng() % 10); c.comp().set(cp);
            SatParams sp; sp.on = (rng() & 1) != 0; sp.driveDb = (float)(rng() % 24); sp.mix = (float)(rng() % 100) / 100.f; c.sat().set(sp);
            DynEqParams dp; dp.on = (rng() & 1) != 0; dp.n = 1 + (int)(rng() % 4);
            for (int i = 0; i < dp.n; i++) { dp.b[i].on = true; dp.b[i].f = 100.f + (float)(rng() % 9000); dp.b[i].q = 0.5f + (float)(rng() % 40) / 10.f; dp.b[i].thrDb = -50.f + (float)(rng() % 40); dp.b[i].ratio = 1.f + (float)(rng() % 8); dp.b[i].rangeDb = (float)((int)(rng() % 25) - 12); dp.b[i].mode = (int)(rng() % 3); }
            c.dynEq().set(dp);
            c.setLimiter((rng() & 1) != 0, -1.f, 80.f);
            std::this_thread::yield();
        }
    });
    std::vector<float> in = sine(997, 0.6, RATE * 3, 2);
    std::vector<float> out = through(c, in, 2);
    stop.store(true); writer.join();
    bool finite = true; double pk = 0; for (float v : out) { if (!std::isfinite(v)) finite = false; else pk = std::max(pk, (double)std::fabs(v)); }
    CHECK(out.size() == in.size(), "all frames rendered (%zu of %zu)", out.size(), in.size());
    CHECK(finite, "no NaN / Inf while parameters change under load");
    printf("  thread test peak %.2f (unbounded filters may exceed 1.0 without the limiter)\n", pk);
    CHECK(pk < 1000.0, "output stays bounded");
}

static void testCpu() {
    // 32 filters + every dynamics stage on a stereo 192 kHz stream must be far faster than real time
    Core c; c.configure(192000, 2, F32, 400); c.setRunning(true, false);
    int ty[32]; float fr[32], gn[32], qq[32]; for (int i = 0; i < 32; i++) { ty[i] = i % 3; fr[i] = 50.f * std::pow(1.2f, (float)i); gn[i] = 1.f; qq[i] = 1.f; }
    c.peq().set(32, ty, fr, gn, qq, 1.f, true, false, true, 192000);
    CompParams cp; cp.on = true; c.comp().set(cp);
    DynEqParams dp; dp.on = true; dp.n = 4; for (int i = 0; i < 4; i++) { dp.b[i].on = true; dp.b[i].f = 500.f * (float)(i + 1); } c.dynEq().set(dp);
    SatParams sp; sp.on = true; c.sat().set(sp);
    std::vector<float> in = sine(1000, 0.2, 192000, 2);
    auto t0 = std::chrono::steady_clock::now();
    std::vector<float> out = through(c, in, 2);
    double sec = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    printf("  192 kHz stereo, 32 PEQ + comp + 4 dynEQ + sat: %.3f s of CPU for 1.0 s of audio\n", sec);
    CHECK(sec < 1.0, "faster than real time on the host (%.3f s)", sec);
}

int main() {
    testFilterTypes();
    testManyFilters();
    testBypassAndPre();
    testGraphicEq();
    testCompressor();
    testSaturator();
    testDynEq();
    testCoreChain();
    testThreadSafety();
    testCpu();
    if (fails == 0) printf("ALL FX TESTS PASSED (%d checks)\n", checks);
    else printf("%d of %d FX CHECKS FAILED\n", fails, checks);
    return fails == 0 ? 0 : 1;
}
