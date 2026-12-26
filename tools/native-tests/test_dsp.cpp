// AMP.C 9.5 desktop tests for the native DSP blocks (aura_dsp.h) and their integration in aura::Core.
// Build:  g++ -std=c++17 -O2 -I ../../app/src/main/cpp/aura test_dsp.cpp -o test_dsp -pthread
// Run:    ./test_dsp        -> prints one line per check and "ALL DSP TESTS PASSED" if nothing failed.
#include <cstdio>
#include <cstdlib>
#include <random>
#include <thread>
#include "aura_render.h"

using namespace aura;
static int fails = 0, checks = 0;
#define CHECK(c, ...) do { checks++; if (!(c)) { fails++; printf("FAIL  line %d  %s  ", __LINE__, #c); printf(__VA_ARGS__); printf("\n"); } } while (0)

static std::vector<float> sine(double f, double amp, int rate, int n, double ph = 0.0) {
    std::vector<float> v(n);
    for (int i = 0; i < n; i++) v[i] = (float)(amp * std::sin(2 * kPi * f * i / rate + ph));
    return v;
}
static std::vector<float> stereoOf(const std::vector<float>& l, const std::vector<float>& r) {
    std::vector<float> v(l.size() * 2);
    for (size_t i = 0; i < l.size(); i++) { v[2 * i] = l[i]; v[2 * i + 1] = r[i]; }
    return v;
}
static double rms(const std::vector<float>& v, size_t a, size_t b) { double s = 0; for (size_t i = a; i < b; i++) s += (double)v[i] * v[i]; return std::sqrt(s / (b - a)); }
static double trueGain16x(const std::vector<float>& x, size_t a, size_t b) {  // independent 16x sinc reference peak
    std::vector<float> seg(x.begin() + a, x.begin() + b);
    auto up = resampleSinc(seg, 1, 16);
    double m = 0; for (size_t i = 640; i + 640 < up.size(); i++) m = std::max(m, (double)std::fabs(up[i]));  // skip 40 input samples of edge ringing
    return m;
}

static void testFft() {
    Fft f; f.init(64);
    std::mt19937 g(1); std::uniform_real_distribution<float> u(-1, 1);
    std::vector<float> re(64), im(64), r0, i0;
    for (int i = 0; i < 64; i++) { re[i] = u(g); im[i] = u(g); }
    r0 = re; i0 = im;
    f.run(re.data(), im.data(), false);
    double err = 0;
    for (int k = 0; k < 64; k++) {
        std::complex<double> s = 0;
        for (int n = 0; n < 64; n++) s += std::complex<double>(r0[n], i0[n]) * std::polar(1.0, -2 * kPi * k * n / 64);
        err = std::max(err, std::abs(s - std::complex<double>(re[k], im[k])));
    }
    CHECK(err < 1e-4, "FFT vs DFT err %.2e", err);
    f.run(re.data(), im.data(), true);
    double e2 = 0; for (int i = 0; i < 64; i++) e2 = std::max(e2, (double)std::fabs(re[i] / 64 - r0[i]));
    CHECK(e2 < 1e-5, "FFT roundtrip err %.2e", e2);
}

static int bandOf(const Spectrum& s, double f) { for (int b = 0; b < s.bands(); b++) if (f >= s.bandEdge(b) && f < s.bandEdge(b + 1)) return b; return -1; }

static void testSpectrum() {
    struct Cfg { int rate, fft; double f, amp; };
    Cfg cs[] = {{48000, 4096, 1000, 0.5}, {44100, 4096, 5000, 0.25}, {96000, 8192, 12000, 0.5}, {192000, 8192, 1000, 1.0}, {48000, 8192, 100, 0.5}, {48000, 2048, 440, 0.5}};
    for (auto& c : cs) {
        Spectrum sp; sp.configure(c.rate, c.fft, 64); sp.setRange(-90, 0);
        std::vector<float> x = sine(c.f, c.amp, c.rate, sp.fftSize(), 0.3), bars(64), pk(64);
        for (int it = 0; it < 60; it++) sp.update(x.data(), 0.016f, bars.data(), pk.data());
        int b = bandOf(sp, c.f);
        double want = 20 * std::log10(c.amp), got = sp.rawDb()[b];
        // a tone near a band edge legitimately shares its power with the neighbour: the 3-band power sum is the calibration check
        double sum = 0; for (int k = std::max(0, b - 1); k <= std::min(63, b + 1); k++) sum += std::pow(10.0, sp.rawDb()[k] / 10);
        CHECK(std::fabs(10 * std::log10(sum) - want) < 0.5, "tone %.0f Hz @%d fft %d: 3-band power sum %.2f dBFS want %.2f", c.f, c.rate, c.fft, 10 * std::log10(sum), want);
        CHECK(got > want - 3.2 && got < want + 0.5, "tone %.0f Hz: own band reads %.2f dBFS (want %.2f, <=3 dB split allowed)", c.f, got, want);
        // everything >= 6 bands away must be far below
        double worst = -200;
        for (int k = 0; k < 64; k++) if (std::abs(k - b) >= 6) worst = std::max(worst, (double)sp.rawDb()[k]);
        CHECK(worst < want - 45, "tone %.0f Hz leakage %.1f dB below", c.f, want - worst);
        CHECK(bars[b] > 0.8f || c.amp < 0.3, "smoothed bar converged (%.2f)", bars[b]);
    }
    {   // silence -> bars decay to zero, no NaN
        Spectrum sp; sp.configure(48000, 4096, 48);
        std::vector<float> z(sp.fftSize(), 0.f), bars(48), pk(48);
        sp.update(z.data(), 0.016f, bars.data(), pk.data());
        bool ok = true; for (int i = 0; i < 48; i++) ok &= (bars[i] == 0.f && pk[i] == 0.f && std::isfinite(sp.rawDb()[i]));
        CHECK(ok, "silence gives zero output");
    }
    {   // dynamics: attack fast, release slower, peak hold, then fall; frame-rate independence
        Spectrum a, b; a.configure(48000, 4096, 48); b.configure(48000, 4096, 48);
        std::vector<float> on = sine(1000, 0.5, 48000, 4096), off(4096, 0.f), ba(48), pa(48), bb(48), pb(48);
        int k = bandOf(a, 1000);
        for (int i = 0; i < 4; i++) { a.update(on.data(), 0.016f, ba.data(), pa.data()); }
        for (int i = 0; i < 8; i++) { b.update(on.data(), 0.008f, bb.data(), pb.data()); }
        CHECK(std::fabs(ba[k] - bb[k]) < 0.02f, "same bar after 64 ms at 62 and 125 fps (%.3f vs %.3f)", ba[k], bb[k]);
        for (int i = 0; i < 40; i++) a.update(on.data(), 0.016f, ba.data(), pa.data());
        float top = ba[k];
        a.update(off.data(), 0.016f, ba.data(), pa.data());
        CHECK(ba[k] < top && ba[k] > 0.5f * top, "release is gradual (%.3f -> %.3f)", top, ba[k]);
        CHECK(pa[k] >= top - 0.001f, "peak holds right after the tone stops");
        for (int i = 0; i < 20; i++) a.update(off.data(), 0.016f, ba.data(), pa.data());  // 0.34 s, hold is 450 ms
        CHECK(pa[k] >= top - 0.001f, "peak still held after 0.34 s (%.3f)", pa[k]);
        for (int i = 0; i < 200; i++) a.update(off.data(), 0.016f, ba.data(), pa.data());
        CHECK(pa[k] < 0.05f, "peak has fallen after 3 s (%.3f)", pa[k]);
    }
}

static void testLoudness() {
    const int rate = 48000;
    {   // EBU Tech 3341 case 1/2: stereo 997 Hz sine at -23 / -33 dBFS (per channel) = -23.0 / -33.0 LUFS
        for (double lvl : {-23.0, -33.0, -10.0}) {
            Loudness m; m.init(rate, 2);
            auto s = sine(997, std::pow(10.0, lvl / 20), rate, rate * 20);
            auto st = stereoOf(s, s);
            for (size_t i = 0; i < st.size(); i += 2 * 4800) m.push(&st[i], 4800);
            CHECK(std::fabs(m.integrated() - lvl) < 0.15, "integrated %.2f LUFS want %.1f", m.integrated(), lvl);
            CHECK(std::fabs(m.momentary() - lvl) < 0.15, "momentary %.2f want %.1f", m.momentary(), lvl);
            CHECK(std::fabs(m.shortTerm() - lvl) < 0.15, "short-term %.2f want %.1f", m.shortTerm(), lvl);
        }
    }
    for (int r : {44100, 96000, 192000}) {  // K-weighting must be rate independent
        Loudness m; m.init(r, 2);
        auto s = sine(997, std::pow(10.0, -23.0 / 20), r, r * 10); auto st = stereoOf(s, s);
        m.push(st.data(), (int)s.size());
        CHECK(std::fabs(m.integrated() + 23.0) < 0.15, "rate %d integrated %.2f", r, m.integrated());
    }
    {   // gating: 10 s tone, 10 s digital silence, 10 s quiet tone (-60 LUFS-ish, below absolute gate) must not change the result
        Loudness m; m.init(rate, 2);
        auto s = sine(997, std::pow(10.0, -23.0 / 20), rate, rate * 10); auto st = stereoOf(s, s);
        std::vector<float> sil(rate * 10 * 2, 0.f);
        auto q = sine(997, std::pow(10.0, -75.0 / 20), rate, rate * 10); auto qs = stereoOf(q, q);
        m.push(st.data(), (int)s.size()); m.push(sil.data(), rate * 10); m.push(qs.data(), (int)q.size());
        CHECK(std::fabs(m.integrated() + 23.0) < 0.2, "gated integrated %.2f want -23", m.integrated());
        // relative gate: 10 s at -23 and 10 s at -40 -> second part is >10 LU below the average and is gated out
        Loudness m2; m2.init(rate, 2);
        auto q2 = sine(997, std::pow(10.0, -40.0 / 20), rate, rate * 10); auto qs2 = stereoOf(q2, q2);
        m2.push(st.data(), (int)s.size()); m2.push(qs2.data(), (int)q2.size());
        CHECK(std::fabs(m2.integrated() + 23.0) < 0.3, "relative gate: %.2f want -23", m2.integrated());
        CHECK(m2.range() > 10.0, "loudness range sees the 17 LU step (%.1f)", m2.range());
    }
    {   // true peak: fs/4 sine at 45 degrees has sample peak 0.7071 but true peak 1.0
        Loudness m; m.init(rate, 1);
        auto s = sine(rate / 4.0, 1.0, rate, 4800, kPi / 4);
        double sp = 0; for (float v : s) sp = std::max(sp, (double)std::fabs(v));
        m.push(s.data(), (int)s.size());
        CHECK(std::fabs(20 * std::log10(sp) + 3.01) < 0.05, "sample peak %.2f dBFS", 20 * std::log10(sp));
        CHECK(std::fabs(m.truePeakDb()) < 0.25, "true peak %.2f dBTP want ~0", m.truePeakDb());
    }
}

static void testNorm() {
    NormInput n; n.haveGain = true; n.gainDb = -6.5; n.peakLin = 0.9;
    bool lim; double g = normGainDb(n, &lim);
    CHECK(std::fabs(g + 6.5) < 1e-9 && !lim, "ReplayGain cut %.2f", g);
    n.gainDb = +4.0; n.peakLin = 1.0; g = normGainDb(n, &lim);   // would clip: held at ceiling -1 dB
    CHECK(std::fabs(g + 1.0) < 1e-9 && lim, "clip prevention %.2f (limited=%d)", g, lim);
    n.preventClip = false; g = normGainDb(n, &lim);
    CHECK(std::fabs(g - 4.0) < 1e-9 && !lim, "no clip prevention %.2f", g);
    n.allowBoost = false; g = normGainDb(n, nullptr);
    CHECK(g == 0.0, "no boost mode %.2f", g);
    NormInput r; r.haveLoudness = true; r.lufs = -9.0; r.targetLufs = -23.0; r.peakLin = 0.5;  // R128: -14 dB
    g = normGainDb(r, &lim);
    CHECK(std::fabs(g + 14.0) < 1e-9, "R128 gain %.2f", g);
    r.lufs = -30.0; r.peakLin = 0.9; g = normGainDb(r, &lim);       // +7 dB wanted, peak 0.9 -> room is -1 + 0.915 = -0.085
    CHECK(lim && g < 0.0 && g > -0.2, "R128 boost limited by peak: %.3f", g);
    NormInput none; CHECK(normGainDb(none, nullptr) == 0.0, "no data -> 0 dB");
}

static void testLimiter() {
    const int rate = 48000;
    {   // loud sine: output true peak must stay at or below the ceiling (+0.1 dB tolerance)
        TruePeakLimiter l; l.prepare(rate, 2, -1.0, 100.0);
        auto s = sine(1000, 1.6, rate, rate); auto st = stereoOf(s, s);
        l.process(st.data(), rate);
        std::vector<float> L(rate); for (int i = 0; i < rate; i++) L[i] = st[2 * i];
        double tp = trueGain16x(L, 2000, 30000), lim = std::pow(10.0, -1.0 / 20);
        CHECK(tp <= lim * 1.012, "limited true peak %.4f > %.4f (%.2f dB over)", tp, lim, 20 * std::log10(tp / lim));
        CHECK(tp >= lim * 0.95, "limiter does not over-attenuate (%.4f)", tp);
    }
    {   // inter-sample peaks: fs/4 at 45 degrees, amplitude 1.3 (sample peak 0.92 < 1.0 but true peak 1.3)
        TruePeakLimiter l; l.prepare(rate, 1, -1.0, 100.0);
        auto s = sine(rate / 4.0, 1.3, rate, 9600, kPi / 4);
        l.process(s.data(), (int)s.size());
        double sp = 0; for (size_t i = 2000; i < s.size(); i++) sp = std::max(sp, (double)std::fabs(s[i]));
        double tp = trueGain16x(s, 2000, 9000), lim = std::pow(10.0, -1.0 / 20);
        CHECK(tp <= lim * 1.015, "inter-sample true peak %.4f vs %.4f", tp, lim);
        CHECK(sp < 1.0, "sample peak %.3f", sp);
    }
    {   // below the ceiling the signal is untouched (bit exact after the fixed delay)
        TruePeakLimiter l; l.prepare(rate, 2, -1.0, 100.0);
        auto s = sine(440, 0.5, rate, 20000); auto st = stereoOf(s, s), ref = st;
        l.process(st.data(), 20000);
        int D = l.latency(); bool same = true;
        for (int i = D; i < 20000; i++) same &= (st[2 * i] == ref[2 * (i - D)] && st[2 * i + 1] == ref[2 * (i - D) + 1]);
        CHECK(same, "limiter is transparent below the ceiling");
        CHECK(l.minGain() == 1.0f, "gain stayed at 1");
    }
    {   // release: gain returns to unity after a burst
        TruePeakLimiter l; l.prepare(rate, 1, -1.0, 50.0);
        std::vector<float> a = sine(1000, 1.5, rate, 4800), b = sine(1000, 0.3, rate, 48000);
        l.process(a.data(), (int)a.size()); float g1 = l.takeMinGain();
        l.process(b.data(), (int)b.size());
        double r = rms(b, 40000, 48000) / (0.3 / std::sqrt(2.0));
        CHECK(g1 < 0.7f, "burst was limited (min gain %.2f)", g1);
        CHECK(std::fabs(r - 1.0) < 0.002, "gain recovered (ratio %.4f)", r);
    }
    {   // random loud material, mono and stereo, rates: ceiling holds
        std::mt19937 g(5); std::normal_distribution<float> nd(0, 0.5f);
        for (int r : {44100, 96000}) {
            TruePeakLimiter l; l.prepare(r, 1, -0.5, 80.0);
            std::vector<float> x(r); for (auto& v : x) v = nd(g);
            l.process(x.data(), r);
            double tp = trueGain16x(x, 3000, r - 3000), lim = std::pow(10.0, -0.5 / 20);
            // full-band white noise is the worst case; 96 kHz uses a 4x detector, so a little more overshoot is allowed there
            CHECK(tp <= lim * (r <= 64000 ? 1.03 : 1.05), "noise @%d true peak %.4f vs %.4f (%.2f dB over)", r, tp, lim, 20 * std::log10(tp / lim));
        }
    }
}

static void testStereo() {
    const int rate = 48000, n = 48000;
    auto L = sine(1000, 0.5, rate, n), R = sine(1000, 0.25, rate, n, 1.0);
    auto base = stereoOf(L, R);
    {   StereoDsp s; s.prepare(rate); StereoParams p; s.set(p); s.refresh();
        auto x = base; s.process(x.data(), n);
        CHECK(!s.active() && x == base, "neutral settings leave the signal untouched"); }
    {   StereoDsp s; s.prepare(rate); StereoParams p; p.balance = -1; s.set(p); s.refresh();
        auto x = base; s.process(x.data(), n);
        bool ok = true; for (int i = 0; i < n; i++) ok &= (x[2 * i + 1] == 0.f && x[2 * i] == base[2 * i]);
        CHECK(ok, "balance -1 silences the right channel only"); }
    {   StereoDsp s; s.prepare(rate); StereoParams p; p.swap = true; s.set(p); s.refresh();
        auto x = base; s.process(x.data(), n);
        CHECK(x[2] == base[3] && x[3] == base[2], "swap"); }
    {   StereoDsp s; s.prepare(rate); StereoParams p; p.mono = true; s.set(p); s.refresh();
        auto x = base; s.process(x.data(), n);
        bool ok = true; for (int i = 0; i < n; i++) ok &= (x[2 * i] == x[2 * i + 1]);
        CHECK(ok, "mono sums to identical channels"); }
    {   StereoDsp s; s.prepare(rate); StereoParams p; p.width = 0.f; s.set(p); s.refresh();
        auto x = base; s.process(x.data(), n);
        bool ok = true; for (int i = 0; i < n; i++) ok &= (std::fabs(x[2 * i] - x[2 * i + 1]) < 1e-7f);
        CHECK(ok, "width 0 = mono"); }
    {   StereoDsp s; s.prepare(rate); StereoParams p; p.width = 2.f; s.set(p); s.refresh();
        std::vector<float> sidesig(2 * n); for (int i = 0; i < n; i++) { sidesig[2 * i] = 0.2f * std::sin(0.05f * i); sidesig[2 * i + 1] = -sidesig[2 * i]; }
        auto x = sidesig; s.process(x.data(), n);
        CHECK(std::fabs(x[2 * 100] / sidesig[2 * 100] - 2.0f) < 1e-5f, "width 2 doubles side content"); }
    {   StereoDsp s; s.prepare(rate); StereoParams p; p.preDb = -6.0206f; s.set(p); s.refresh();
        auto x = base; s.process(x.data(), n);
        CHECK(std::fabs(x[2 * 500] / base[2 * 500] - 0.5f) < 1e-4f, "pre-gain -6 dB"); }
    {   // crossfeed: left-only 100 Hz and 6 kHz tones; right channel must receive the low tone much more than the high one
        StereoParams p; p.crossfeed = 1.f;
        double lo, hi;
        for (int k = 0; k < 2; k++) {
            StereoDsp s; s.prepare(rate); s.set(p); s.refresh();
            auto l = sine(k ? 6000 : 100, 0.5, rate, n); std::vector<float> z(n, 0.f);
            auto x = stereoOf(l, z); s.process(x.data(), n);
            double e = 0; for (int i = n / 2; i < n; i++) e += (double)x[2 * i + 1] * x[2 * i + 1];
            (k ? hi : lo) = std::sqrt(e / (n / 2)) / (0.5 / std::sqrt(2.0));
        }
        CHECK(lo > 0.25 && lo < 0.40, "crossfeed LF leaks %.3f of the level (expect ~1/3)", lo);
        CHECK(hi < lo * 0.25, "crossfeed HF is attenuated (%.3f vs %.3f)", hi, lo);
    }
}

static std::vector<uint8_t> makeWav(int rate, int ch, int bits, bool flt, const std::vector<std::vector<float>>& d) {
    std::vector<uint8_t> w; auto p32 = [&](uint32_t v) { for (int i = 0; i < 4; i++) w.push_back((v >> (8 * i)) & 255); };
    auto p16 = [&](uint32_t v) { w.push_back(v & 255); w.push_back((v >> 8) & 255); };
    size_t frames = d[0].size(), dl = frames * ch * bits / 8;
    w.insert(w.end(), {'R', 'I', 'F', 'F'}); p32((uint32_t)(36 + dl)); w.insert(w.end(), {'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
    p32(16); p16(flt ? 3 : 1); p16(ch); p32(rate); p32(rate * ch * bits / 8); p16(ch * bits / 8); p16(bits);
    w.insert(w.end(), {'L', 'I', 'S', 'T', 4, 0, 0, 0, 'a', 'b', 'c', 'd'});   // an unrelated chunk before data
    w.insert(w.end(), {'d', 'a', 't', 'a'}); p32((uint32_t)dl);
    for (size_t f = 0; f < frames; f++) for (int c = 0; c < ch; c++) {
        float v = d[c][f];
        if (flt) { uint32_t u; std::memcpy(&u, &v, 4); p32(u); }
        else if (bits == 16) p16((uint16_t)(int16_t)std::lround(v * 32767));
        else { int32_t x = (int32_t)std::lround(v * 8388607); w.push_back(x & 255); w.push_back((x >> 8) & 255); w.push_back((x >> 16) & 255); }
    }
    return w;
}

static void testWavAndConv() {
    {   std::vector<std::vector<float>> d = {{0.5f, -0.25f, 0.125f}, {-0.5f, 0.25f, 0.0f}};
        for (int bits : {16, 24}) { auto w = makeWav(44100, 2, bits, false, d); auto ir = parseWavIr(w.data(), w.size());
            CHECK(ir.error.empty() && ir.rate == 44100 && ir.ch.size() == 2 && ir.ch[0].size() == 3 && std::fabs(ir.ch[0][0] - 0.5f) < 1e-3f && std::fabs(ir.ch[1][1] - 0.25f) < 1e-3f, "%d-bit WAV parse (%s)", bits, ir.error.c_str()); }
        auto w = makeWav(96000, 2, 32, true, d); auto ir = parseWavIr(w.data(), w.size());
        CHECK(ir.error.empty() && ir.rate == 96000 && ir.ch[0][1] == -0.25f, "float WAV parse");
        auto bad = w; bad[0] = 'X'; CHECK(!parseWavIr(bad.data(), bad.size()).error.empty(), "bad header rejected");
        auto tr = w; tr.resize(30); CHECK(!parseWavIr(tr.data(), tr.size()).error.empty(), "truncated file rejected"); }
    const int rate = 48000;
    auto run = [&](Convolver& c, std::vector<float>& x) {
        int n = (int)x.size() / 2; for (int i = 0; i < n; i += 100) { c.refresh(); c.process(&x[2 * i], std::min(100, n - i)); } };
    {   // delta IR: output == input delayed by BLOCK
        Convolver c; IrData ir; ir.rate = rate; ir.ch = {std::vector<float>(1, 1.0f)};
        auto info = c.load(ir, rate, false, 0.f); CHECK(info.ok && info.partitions == 1, "delta IR loads");
        std::mt19937 g(2); std::uniform_real_distribution<float> u(-0.5, 0.5);
        std::vector<float> x(2 * 20000); for (auto& v : x) v = u(g); auto ref = x;
        run(c, x); double e = 0; int D = c.latency();
        for (int i = D; i < 20000; i++) for (int ch = 0; ch < 2; ch++) e = std::max(e, (double)std::fabs(x[2 * i + ch] - ref[2 * (i - D) + ch]));
        CHECK(e < 1e-5, "delta convolution max error %.2e", e); }
    {   // random stereo IR (3000 taps) vs direct convolution
        Convolver c; IrData ir; ir.rate = rate; std::mt19937 g(3); std::uniform_real_distribution<float> u(-1, 1);
        ir.ch.assign(2, std::vector<float>(3000)); for (int ch = 0; ch < 2; ch++) for (int i = 0; i < 3000; i++) ir.ch[ch][i] = u(g) * std::exp(-i / 600.0f) * 0.05f;
        auto info = c.load(ir, rate, false, 0.f); CHECK(info.ok && info.partitions == (3000 + 255) / 256, "partitions %d", info.partitions);
        std::vector<float> x(2 * 12000); for (auto& v : x) v = u(g) * 0.5f; auto in = x;
        run(c, x); double e = 0, m = 0; int D = c.latency();
        for (int i = D + 3000; i < 12000; i++) for (int ch = 0; ch < 2; ch++) {
            double s = 0; for (int k = 0; k < 3000; k++) s += (double)ir.ch[ch][k] * in[2 * (i - D - k) + ch];
            e = std::max(e, std::fabs(s - x[2 * i + ch])); m = std::max(m, std::fabs(s)); }
        CHECK(e < 1e-4 * std::max(1.0, m), "FIR (3000 taps) max error %.2e (signal %.2f)", e, m); }
    {   // mono IR feeds both channels; delayed delta shifts the signal
        Convolver c; IrData ir; ir.rate = rate; ir.ch = {std::vector<float>(101, 0.f)}; ir.ch[0][100] = 0.5f;
        c.load(ir, rate, false, 0.f);
        std::vector<float> x(2 * 3000, 0.f); x[2 * 10] = 1.0f; x[2 * 10 + 1] = -1.0f; run(c, x);
        int at = 10 + c.latency() + 100;
        CHECK(std::fabs(x[2 * at] - 0.5f) < 1e-4f && std::fabs(x[2 * at + 1] + 0.5f) < 1e-4f, "delayed mono IR on both channels (%.3f %.3f)", x[2 * at], x[2 * at + 1]); }
    {   // normalisation: a +12 dB IR is scaled to a 0 dB peak response; resampled 44.1 k IR is flagged
        Convolver c; IrData ir; ir.rate = 44100; ir.ch = {std::vector<float>(1, 4.0f)};
        auto info = c.load(ir, rate, true, 0.f);
        CHECK(info.ok && info.resampled && std::fabs(info.gainDb + 12.04) < 0.3, "normalise gain %.2f dB resampled=%d", info.gainDb, info.resampled);
        auto info2 = c.load(ir, 44100, false, -3.f); CHECK(std::fabs(info2.gainDb + 3.0) < 1e-3 && !info2.resampled, "manual gain"); }
    {   // loading a new IR while audio is being processed must be safe (run under -fsanitize=thread / ASAN in CI as well)
        Convolver c; IrData ir; ir.rate = rate; ir.ch = {std::vector<float>(5000, 0.001f)};
        c.load(ir, rate, false, 0.f);
        std::atomic<bool> stop{false};
        std::thread t([&] { std::vector<float> x(2 * 480, 0.1f); while (!stop) { c.refresh(); c.process(x.data(), 480); } });
        for (int i = 0; i < 40; i++) { ir.ch[0].assign(500 + i * 200, 0.002f); c.load(ir, rate, false, 0.f); }
        c.clear(); c.load(ir, rate, false, 0.f);
        stop = true; t.join(); CHECK(true, "concurrent load / process finished"); }
}

static void feed(Core& c, const std::vector<float>& st, size_t frames, std::vector<float>& out, int blk = 240) {
    size_t wp = 0, rp = 0; std::vector<float> b((size_t)blk * 2);
    out.assign(frames * 2, 0.f);
    while (rp < frames) {
        if (wp < frames) wp += c.writeFrames((const uint8_t*)&st[wp * 2], std::min<size_t>(1000, frames - wp));
        size_t n = std::min<size_t>(blk, frames - rp);
        int got = c.render(b.data(), (int)n);
        if (!got) { if (wp >= frames && c.buffered() == 0) break; continue; }
        std::copy(b.begin(), b.begin() + got * 2, out.begin() + rp * 2); rp += got;
    }
}

static void testCore() {
    const int rate = 48000, n = rate * 2;
    auto s = sine(1000, 0.4, rate, n); auto st = stereoOf(s, s);
    {   // bit-perfect bypass: every stage armed, output must still be bit identical after the initial fade
        Core c; c.configure(rate, 2, F32, 500); c.setRunning(true, false); c.setVolume(0.37f);
        int ty[1] = {0}; float fr[1] = {1000}, gn[1] = {9}, qq[1] = {1};
        c.peq().set(1, ty, fr, gn, qq, 0.5f, true, true, true, rate);
        StereoParams sp; sp.balance = 0.5f; sp.width = 1.5f; sp.crossfeed = 0.6f; c.stereo().set(sp);
        c.setLimiter(true, -6.f, 100.f); c.setNormGainDb(-9.f);
        IrData ir; ir.rate = rate; ir.ch = {std::vector<float>(64, 0.01f)};
        std::vector<uint8_t> wav = makeWav(rate, 1, 24, false, {std::vector<float>(64, 0.01f)}); c.loadIr(wav.data(), wav.size(), true, 0.f);
        c.setBitPerfect(true);
        std::vector<float> out; feed(c, st, n, out);
        size_t skip = 2000; bool same = true;
        for (size_t i = skip * 2; i < (size_t)n * 2; i++) same &= (out[i] == st[i]);
        CHECK(same, "bit-perfect bypass: output identical to input with all DSP armed");
        uint32_t altered = c.alteredBlocks(), total = c.totalBlocks();
        CHECK(total > 100 && altered <= 12, "only the start fade counts as altered (%u of %u blocks)", altered, total);
        CHECK(!c.lastBlockAltered(), "last block reported unaltered");
        c.setBitPerfect(false);
        c.stereo().refresh();
        std::vector<float> out2; Core c2; c2.configure(rate, 2, F32, 500); c2.setRunning(true, false);
        c2.setVolume(0.37f); c2.stereo().set(sp); c2.setNormGainDb(-9.f); c2.setLimiter(true, -6.f, 100.f);
        feed(c2, st, n, out2);
        bool differs = false; for (size_t i = 40000; i < 40100; i++) differs |= (out2[i] != st[i]);
        CHECK(differs && c2.alteredBlocks() > c2.totalBlocks() / 2, "with bit-perfect off the DSP does change samples (%u/%u altered)", c2.alteredBlocks(), c2.totalBlocks());
        double r = rms(out2, 60000, 90000) / rms(st, 60000, 90000);
        CHECK(r < 0.37, "volume + normalisation applied (%.3f)", r);
    }
    {   // volume 1.0, no DSP: float path is bit exact after the fade-in, and the counters agree
        Core c; c.configure(rate, 2, F32, 500); c.setRunning(true, false);
        std::vector<float> out; feed(c, st, n, out);
        bool same = true; for (size_t i = 4000; i < (size_t)n * 2; i++) same &= (out[i] == st[i]);
        CHECK(same && c.alteredBlocks() <= 12, "unity path is bit exact (%u altered blocks)", c.alteredBlocks());
    }
    {   // spectrum of the real playback tap, float path
        Core c; c.configure(rate, 2, F32, 500); c.setRunning(true, false); c.configureSpectrum(4096, 48);
        std::vector<float> out; feed(c, st, n, out);
        std::vector<float> bars(48), pk(48); bool ok = false;
        for (int i = 0; i < 40; i++) ok = c.spectrum(0.016f, bars.data(), pk.data());
        int k = bandOf(c.spectrumEngine(), 1000);
        CHECK(ok && bars[k] > 0.8f, "Core spectrum (float) sees the 1 kHz tone (bar %.2f)", bars[k]);
        CHECK(std::fabs(c.spectrumEngine().rawDb()[k] - 20 * std::log10(0.4)) < 0.7, "reads %.2f dBFS want %.2f", c.spectrumEngine().rawDb()[k], 20 * std::log10(0.4));
    }
    {   // integer stream (16-bit) is never modified and still feeds the analyser
        Core c; c.configure(rate, 2, I16, 500); c.setRunning(true, false); c.configureSpectrum(4096, 48);
        std::vector<int16_t> pcm(2 * (size_t)n); for (int i = 0; i < n; i++) pcm[2 * i] = pcm[2 * i + 1] = (int16_t)std::lround(s[i] * 32767);
        std::vector<int16_t> out(2 * (size_t)n); size_t wp = 0, rp = 0; std::vector<int16_t> b(480);
        while (rp < (size_t)n) { if (wp < (size_t)n) wp += c.writeFrames((const uint8_t*)&pcm[wp * 2], std::min<size_t>(1000, n - wp));
            size_t m = std::min<size_t>(240, n - rp); int got = c.render(b.data(), (int)m); if (!got) { if (wp >= (size_t)n && !c.buffered()) break; continue; }
            std::copy(b.begin(), b.begin() + got * 2, out.begin() + rp * 2); rp += got; }
        CHECK(out == pcm, "I16 stream is bit exact through the core");
        std::vector<float> bars(48), pk(48); bool ok = false; for (int i = 0; i < 40; i++) ok = c.spectrum(0.016f, bars.data(), pk.data());
        CHECK(ok && bars[bandOf(c.spectrumEngine(), 1000)] > 0.8f && c.alteredBlocks() == 0, "I16 analyser tap works, altered=%u", c.alteredBlocks());
    }
    {   // statistics: ring occupancy extremes and callback count
        Core c; c.configure(rate, 2, F32, 500); c.setRunning(true, false);
        std::vector<float> out; feed(c, st, rate, out);
        CHECK(c.callbacks() > 50 && c.ringMaxFrames() >= c.ringMinFrames(), "stats: %u callbacks, ring %u..%u", c.callbacks(), c.ringMinFrames(), c.ringMaxFrames());
    }
}

static void testIrLoader() {
    // NaN, infinity and an out-of-float-range float64 become zero; normal samples are untouched
    for (int bits : {32, 64}) {
        const double in[5] = {0.5, NAN, INFINITY, bits == 64 ? 1e300 : -INFINITY, -0.25};
        const uint32_t bytes = 5 * bits / 8;
        std::vector<uint8_t> w(44 + bytes, 0);
        auto put = [&](size_t o, uint32_t v, int n) { for (int i = 0; i < n; i++) w[o + i] = (uint8_t)(v >> (8 * i)); };
        std::memcpy(&w[0], "RIFF", 4); put(4, 36 + bytes, 4); std::memcpy(&w[8], "WAVEfmt ", 8); put(16, 16, 4);
        put(20, 3, 2); put(22, 1, 2); put(24, 48000, 4); put(28, 48000 * bits / 8, 4); put(32, bits / 8, 2); put(34, bits, 2);
        std::memcpy(&w[36], "data", 4); put(40, bytes, 4);
        for (int i = 0; i < 5; i++) {
            if (bits == 32) { float f = (float)in[i]; std::memcpy(&w[44 + 4 * i], &f, 4); }
            else std::memcpy(&w[44 + 8 * i], &in[i], 8);
        }
        IrData ir = parseWavIr(w.data(), w.size());
        CHECK(ir.error.empty() && ir.ch.size() == 1 && ir.ch[0].size() == 5, "float%d parses", bits);
        if (ir.ch.size() == 1 && ir.ch[0].size() == 5)
            CHECK(ir.ch[0] == std::vector<float>({0.5f, 0.f, 0.f, 0.f, -0.25f}), "float%d bad values zeroed", bits);
    }
    // cutting the input before resampling gives the same first MAXIR samples, up and down
    for (auto r : {std::pair<int, int>{8000, 768000}, {44100, 48000}, {96000, 44100}}) {
        const size_t M = Convolver::MAXIR, need = (size_t)std::ceil((double)(M + 1) * r.first / r.second) + 32;
        std::vector<float> x(need + 500);
        for (size_t i = 0; i < x.size(); i++) x[i] = (float)std::sin(0.013 * i * i);
        auto full = resampleSinc(x, r.first, r.second, true);
        auto cut = resampleSinc(std::vector<float>(x.begin(), x.begin() + need), r.first, r.second, true);
        CHECK(cut.size() > M && std::equal(cut.begin(), cut.begin() + M, full.begin()), "cut %d -> %d is identical", r.first, r.second);
        IrData ir; ir.rate = r.first; ir.ch = {x};
        Convolver c; auto info = c.load(ir, r.second, true, 0.f);
        CHECK(info.ok && info.truncated && info.resampled && info.usedFrames == (int)M && info.irFrames == (int)x.size(),
              "long IR %d -> %d: used %d of %d", r.first, r.second, info.usedFrames, info.irFrames);
    }
}

int main() {
    testFft(); testSpectrum(); testLoudness(); testNorm(); testLimiter(); testStereo(); testWavAndConv(); testIrLoader(); testCore();
    printf("%d checks, %d failed\n", checks, fails);
    if (!fails) printf("ALL DSP TESTS PASSED\n");
    return fails ? 1 : 0;
}
