// AuraPlayer 10.9 "Audio Lab": measurement helpers for the native render path (bit-perfect probe, DSP guard, hashes).
// Real-time safe: only relaxed atomics, no allocation, no locks. Host-testable (no Oboe / JNI).
#pragma once
#include "aura_core.h"
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace aura {

// Indices of the long[] returned by nProbe (same numbers as the P_* constants in Nat.java).
enum ProbeIdx {
    P_FRAMES = 0, P_SAME = 1, P_MODF = 2, P_MODS = 3, P_FIRST = 4, P_HIN = 5, P_HOUT = 6, P_MAXD = 7, P_ZFILL = 8, P_NONF = 9,
    P_CLIP = 10, P_PEAK = 11, P_JUMPS = 12, P_ZRUNS = 13, P_HWR = 14, P_FWR = 15, P_EPOCH = 16, P_SKIP = 17, P_DCL = 18, P_DCR = 19,
    P_BLOCKS = 20, P_COUNT = 24
};
// Indices of the long[] returned by nGuard (G_* in Nat.java).
enum GuardIdx {
    G_CHECKED = 0, G_NONF = 1, G_OVER = 2, G_DC = 3, G_AUTO_RESETS = 4, G_MAN_RESETS = 5, G_LAST_KIND = 6, G_LAST_MS = 7, G_BYPASSED = 8,
    G_AUTO = 9, G_POST_PEAK = 10, G_LATCHED = 11, G_COUNT = 16
};

static constexpr uint64_t FNV_INIT = 1469598103934665603ULL;
inline uint64_t fnv1a(uint64_t h, const uint8_t* p, size_t n) {
    for (size_t i = 0; i < n; i++) { h ^= p[i]; h *= 1099511628211ULL; }
    return h;
}

// One sample of a stream in any of the four formats, as float.
inline float labSample(const uint8_t* p, int fmt) {
    if (fmt == I16) return (float)(int16_t)(p[0] | (p[1] << 8)) * (1.0f / 32768.0f);
    if (fmt == I24) { int32_t x = (int32_t)(((uint32_t)p[0] << 8) | ((uint32_t)p[1] << 16) | ((uint32_t)p[2] << 24)); return (float)(x >> 8) * (1.0f / 8388608.0f); }
    if (fmt == I32) { int32_t x; std::memcpy(&x, p, 4); return (float)x * (1.0f / 2147483648.0f); }
    float f; std::memcpy(&f, p, 4); return f;
}

struct LabProbe {
    std::atomic<int64_t> v[P_COUNT];
    // producer side (decode thread only)
    uint64_t hw = FNV_INIT, fw = 0;
    // consumer side (audio thread only)
    uint64_t hin = FNV_INIT, hout = FNV_INIT;
    float prev[2] = {0, 0};
    bool havePrev = false, seenSound = false, inZeroRun = false;
    int64_t zrun = 0;
    double dcL = 0, dcR = 0;
    int64_t dcN = 0;
    LabProbe() { clear(); }
    void clear() {
        for (auto& a : v) a.store(0, std::memory_order_relaxed);
        v[P_FIRST].store(-1, std::memory_order_relaxed);
        hw = FNV_INIT; fw = 0; hin = hout = FNV_INIT;
        havePrev = seenSound = inZeroRun = false; zrun = 0; dcL = dcR = 0; dcN = 0; prev[0] = prev[1] = 0;
        pubProducer();
        v[P_HIN].store((int64_t)hin, std::memory_order_relaxed);
        v[P_HOUT].store((int64_t)hout, std::memory_order_relaxed);
    }
    void pubProducer() { v[P_HWR].store((int64_t)hw, std::memory_order_relaxed); v[P_FWR].store((int64_t)fw, std::memory_order_relaxed); }
    void bumpEpoch() { v[P_EPOCH].fetch_add(1, std::memory_order_relaxed); }
    void add(int i, int64_t n) { v[i].fetch_add(n, std::memory_order_relaxed); }
    void get(int64_t* dst) const { for (int i = 0; i < P_COUNT; i++) dst[i] = v[i].load(std::memory_order_relaxed); }
};

struct LabGuard {
    std::atomic<int64_t> v[G_COUNT];
    int dcStreak = 0;
    int64_t evFrames[3] = {-1000000000000LL, -1000000000000LL, -1000000000000LL};
    LabGuard() { clear(); v[G_AUTO].store(1); }
    void clear() { for (auto& a : v) a.store(0, std::memory_order_relaxed); v[G_LAST_MS].store(-1); v[G_AUTO].store(1); dcStreak = 0; }
    void add(int i, int64_t n) { v[i].fetch_add(n, std::memory_order_relaxed); }
    void get(int64_t* dst) const { for (int i = 0; i < G_COUNT; i++) dst[i] = v[i].load(std::memory_order_relaxed); }
};

}  // namespace aura
