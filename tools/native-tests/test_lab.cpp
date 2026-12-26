// 10.9 Audio Lab native tests: probe, guard, self-tests, overhead.
#include "aura_labtest.h"
#ifndef __has_feature
#define __has_feature(x) 0
#endif
#include <chrono>
#include <cstdio>
#include <thread>
using namespace aura;
static int checks = 0, fails = 0;
#define CHECK(c, msg) do { checks++; if (!(c)) { fails++; printf("FAIL: %s (line %d)\n", msg, __LINE__); } } while (0)

int main() {
    int64_t out[24];
    labtest::probeSelfTest(out, 24);
    CHECK(out[0] == 1, "probe self-test all ok");
    printf("probe self-test: %lld/%lld cases\n", (long long)out[2], (long long)out[1]);
    for (int i = 0; i < out[1]; i++) CHECK(out[3 + i] == 1, "probe case");
    labtest::guardSelfTest(out, 24);
    CHECK(out[0] == 1, "guard self-test all ok");
    printf("guard self-test: %lld/%lld cases\n", (long long)out[2], (long long)out[1]);
    for (int i = 0; i < out[1]; i++) CHECK(out[3 + i] == 1, "guard case");

    int64_t p[P_COUNT];
    const int rate = 48000;
    {   // integrity counters against hand-built signals (I16)
        Core c; c.configure(rate, 2, I16, 400); c.setBitPerfect(true); c.setRunning(true, false);
        std::vector<int16_t> s;
        auto fr = [&](int16_t l, int16_t r, int n) { for (int i = 0; i < n; i++) { s.push_back(l); s.push_back(r); } };
        fr(1000, 1000, 100); fr(0, 0, 1000);              // sound, then 1000 frames (20 ms) of digital zero -> one zero run
        fr(32767, 32767, 10);                            // full-scale: clipped samples, and a hard jump from 0 to full scale
        fr(-32768, 32767, 5);                            // another jump
        fr(5000, 5000, 3000);
        std::vector<uint8_t> out2(480 * 4);
        c.writeFrames((const uint8_t*)s.data(), s.size() / 2);
        c.setEof(true);
        for (int i = 0; i < 12; i++) c.render(out2.data(), 480);
        c.probeSnapshot(p);
        CHECK(p[P_ZRUNS] == 1, "one zero run");
        CHECK(p[P_CLIP] >= 20, "clipped samples counted");
        CHECK(p[P_JUMPS] >= 1, "jumps counted");
        CHECK(p[P_PEAK] > 990000, "peak ~1.0");
        CHECK(p[P_DCL] > 0, "positive DC L");
    }
    {   // zero fill after a deliberate underflow
        Core c; c.configure(rate, 2, I24, 400); c.setRunning(true, false);
        labtest::Feed f(c, rate, 2, I24);
        std::vector<uint8_t> o(480 * 6);
        f.write(2000, 0);
        for (int i = 0; i < 10; i++) c.render(o.data(), 480);   // drains, then starves
        c.probeSnapshot(p);
        CHECK(p[P_ZFILL] > 0, "zero-fill counted after underflow");
    }
    {   // thread stress: producer + callback + reader
        Core c; c.configure(rate, 2, I24, 200); c.setBitPerfect(true); c.setRunning(true, false);
        labtest::Feed f(c, rate, 2, I24);
        std::atomic<bool> stop{false};
        std::thread prod([&] { while (!stop) { f.write(256, 0); std::this_thread::sleep_for(std::chrono::microseconds(200)); } });
        std::thread rd([&] { int64_t q[P_COUNT]; while (!stop) { c.probeSnapshot(q); c.guardSnapshot(q); } });
        std::vector<uint8_t> o(480 * 6);
        for (int i = 0; i < 2000; i++) { c.render(o.data(), 480); std::this_thread::sleep_for(std::chrono::microseconds(100)); }
        stop = true; prod.join(); rd.join();
        c.probeSnapshot(p);
        CHECK(p[P_MODS] == 0, "no modified samples under thread stress");
    }
    {   // overhead: CPU ms per second of 192 kHz stereo F32 audio, probe on vs off
        double t[2];
        for (int on = 0; on < 2; on++) {
            Core c; c.configure(192000, 2, F32, 400); c.setBitPerfect(true); c.setRunning(true, false); c.setProbeEnabled(on == 1);
            labtest::Feed f(c, 192000, 2, F32);
            std::vector<uint8_t> o(960 * 8);
            double acc = 0; int blocks = 0;
            for (int i = 0; i < 2000; i++) {
                f.write(960, 1);
                auto a = std::chrono::steady_clock::now();
                c.render(o.data(), 960);
                acc += std::chrono::duration<double>(std::chrono::steady_clock::now() - a).count();
                blocks++;
            }
            t[on] = acc / ((double)blocks * 960 / 192000.0);
        }
        printf("overhead per second of 192 kHz stereo F32: off %.2f ms, on %.2f ms (+%.2f%% of one core)\n", t[0] * 1000, t[1] * 1000, (t[1] - t[0]) * 100);
#if defined(__SANITIZE_ADDRESS__) || __has_feature(address_sanitizer) || __has_feature(undefined_behavior_sanitizer)
        // ASan/UBSan instrument every memory access, which inflates the measured render cost on its own; this run checks for
        // correctness (see the thread-stress check above), not the real CPU budget, so it gets a looser, noise-tolerant ceiling.
        CHECK(t[1] - t[0] < 0.20, "probe overhead < 20% of a core under ASan/UBSan instrumentation");
#else
        CHECK(t[1] - t[0] < 0.05, "probe overhead < 5% of a core");
#endif
    }
    if (fails) { printf("%d of %d LAB CHECKS FAILED\n", fails, checks); return 1; }
    printf("ALL LAB TESTS PASSED (%d checks)\n", checks);
    return 0;
}
