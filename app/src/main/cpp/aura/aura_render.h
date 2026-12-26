// AuraPlayer native render path (called from the audio callback). Oboe-free, host-testable.
#pragma once
#include "aura_core.h"
#include "aura_dsp.h"
#include "aura_fx.h"
#include "aura_lab.h"
#include "aura_stage.h"
#include "aura_eight.h"
#include "aura_reverb.h"
#include <mutex>

namespace aura {

class Core {
public:
    static constexpr size_t VIZ = 65536;

    // Not real-time safe: call before the stream starts.
    void configure(int rate, int ch, int fmt, int ringMs) {
        rate_ = rate;
        ch_ = ch;
        fmt_ = fmt;
        fb_ = (size_t)bytesPerSample(fmt) * (size_t)ch;
        size_t frames = (size_t)((int64_t)rate * (ringMs < 40 ? 40 : ringMs) / 1000);
        ring_.init(frames, fb_);
        // start playing once ~30 ms are queued; after an underrun wait for ~80 ms so the decoder can get ahead again
        prime_ = std::min<size_t>(ring_.capacityFrames() / 2, std::max<size_t>(256, (size_t)rate / 33));
        reprime_ = std::min<size_t>(ring_.capacityFrames() / 2, std::max<size_t>(512, (size_t)rate * 4 / 50));
        fadeFrames_ = std::max(16, rate / 125);                       // ~8 ms
        gainK_ = 1.0f - std::exp(-1.0f / (0.005f * (float)rate));     // ~5 ms smoothing
        viz_.assign(VIZ, 0.0f);
        vizWr_.store(0);
        flushTarget_.store(0);
        flushGen_.store(0);
        seenFlush_ = 0;
        primed_ = false;
        curPrime_ = prime_;
        eof_.store(false);
        running_.store(false);
        pauseReq_.store(false);
        silent_.store(false);
        underflows_.store(0);
        gain_ = target_.load();
        fadeG_ = 0.0f;
        fadeMode_ = 3;  // fade in on first audio
        peq_.resetState();
        geq_.resetState();
        comp_.prepare(rate); comp_.reset();
        dyn_.prepare(rate);
        // 9.5 blocks
        stereo_.prepare(rate);
        stage_.prepare(rate);
        eight_.prepare(rate);
        reverb_.prepare(rate);
        tpl_.prepare(rate, std::min(ch, 2), -1.0, 120.0);
        tplWasOn_ = false;
        safe_.prepare(rate, std::min(ch, 2), -0.3, 90.0);   // og63 automatic safety limiter (see postFloat)
        safeOn_.store(false);
        nGain_ = 1.0f;
        preCap_ = (size_t)std::max(8192, rate / 2);
        pre_.assign(preCap_ * fb_, 0);
        framesTotal_ = 0; latched_ = false; resetReq_.store(false); poisonReq_.store(0);
        probe_.clear(); guard_.clear();
        cbCount_.store(0); ringMin_.store(UINT32_MAX); ringMax_.store(0); totBlocks_.store(0); alteredBlocks_.store(0);
        lastBlockAltered_.store(false);
        {   // an impulse response that was loaded for another rate is rebuilt for this one
            std::lock_guard<std::mutex> g(irMu_);
            if (irSrc_.rate > 0 && irStreamRate_ != rate) convInfo_ = conv_.load(irSrc_, rate, irNormalize_, irGainDb_);
            irStreamRate_ = irSrc_.rate > 0 ? rate : 0;
        }
    }

    // ---- 9.5 controls (any non-audio thread) ----
    // Bit-perfect bypass: every sample-altering stage (convolution, EQ, stereo DSP, normalisation, limiter, volume) is skipped.
    // Only the short fade at start / pause (anti-click) can still touch samples; it is counted in alteredBlocks().
    void setBitPerfect(bool b) { bitPerfect_.store(b); }
    bool bitPerfect() const { return bitPerfect_.load(); }
    void setNormGainDb(float db) { normTarget_.store(std::pow(10.0f, db / 20.0f)); normDb_.store(db); }
    float normGainDb() const { return normDb_.load(); }
    void setLimiter(bool on, float ceilingDb, float releaseMs) {
        tpl_.setCeilingDb(ceilingDb); tpl_.setReleaseMs(releaseMs); tplOn_.store(on);
    }
    bool limiterOn() const { return tplOn_.load(); }
    float takeLimiterMinGain() { return tpl_.takeMinGain(); }
    StereoDsp& stereo() { return stereo_; }
    StageDsp& stage() { return stage_; }
    EightDsp& eight() { return eight_; }
    ReverbDsp& reverb() { return reverb_; }
    Convolver& conv() { return conv_; }
    void setVizInt(bool on) { vizInt_.store(on); }
    // Parses a WAV impulse response and installs it (rebuilt automatically if the stream rate changes).
    Convolver::Info loadIr(const uint8_t* wav, size_t n, bool normalize, float gainDb) {
        IrData ir = parseWavIr(wav, n);
        std::lock_guard<std::mutex> g(irMu_);
        Convolver::Info info = conv_.load(ir, rate_, normalize, gainDb);
        if (info.ok) { irSrc_ = std::move(ir); irNormalize_ = normalize; irGainDb_ = gainDb; irStreamRate_ = rate_; }
        convInfo_ = info;
        return info;
    }
    void clearIr() { std::lock_guard<std::mutex> g(irMu_); conv_.clear(); irSrc_ = IrData(); irStreamRate_ = 0; convInfo_ = Convolver::Info(); }
    Convolver::Info convInfo() { std::lock_guard<std::mutex> g(irMu_); return convInfo_; }
    // Spectrum of the real playback tap (UI thread only). Returns false until enough audio has been played.
    void configureSpectrum(int fftSize, int bands) { specFft_ = fftSize; specBands_ = bands; specRate_ = 0; }
    bool spectrum(float dtSec, float* bars, float* peaks) {
        if (specRate_ != rate_ || spec_.fftSize() == 0) {
            spec_.configure(rate_, specFft_, specBands_);
            specRate_ = rate_;
            specBuf_.assign((size_t)spec_.fftSize(), 0.f);
        }
        if (!copyViz(specBuf_.data(), spec_.fftSize())) return false;
        return spec_.update(specBuf_.data(), dtSec, bars, peaks);
    }
    Spectrum& spectrumEngine() { return spec_; }
    // ---- 9.5 statistics (cheap atomics; read from any thread) ----
    uint32_t callbacks() const { return cbCount_.load(); }
    uint32_t ringMinFrames() const { uint32_t v = ringMin_.load(); return v == UINT32_MAX ? 0 : v; }
    uint32_t ringMaxFrames() const { return ringMax_.load(); }
    uint32_t totalBlocks() const { return totBlocks_.load(); }
    uint32_t alteredBlocks() const { return alteredBlocks_.load(); }
    bool lastBlockAltered() const { return lastBlockAltered_.load(); }
    void resetStats() { ringMin_.store(UINT32_MAX); ringMax_.store(0); }
    int dspLatencyFrames() const {  // fixed delay added by the active native stages
        if (bitPerfect_.load()) return 0;
        return (conv_.active() ? conv_.latency() : 0) + (tplOn_.load() ? tpl_.latency() : 0) + (safeOn_.load() && !tplOn_.load() ? safe_.latency() : 0);
    }

    // ---- producer side (decode thread) ----
    size_t writeFrames(const uint8_t* src, size_t frames) {
        size_t n = ring_.write(src, frames);
        if (n && probeOn_.load(std::memory_order_relaxed)) { probe_.hw = fnv1a(probe_.hw, src, n * fb_); probe_.fw += n; probe_.pubProducer(); }
        return n;
    }
    // ---- 10.9 Audio Lab controls / readers (any thread) ----
    void probeSnapshot(int64_t* dst) const { probe_.get(dst); }
    void probeReset() { probeResetReq_.store(true); probe_.hw = FNV_INIT; probe_.fw = 0; probe_.pubProducer(); }
    void setProbeEnabled(bool on) { probeOn_.store(on); }
    void guardSnapshot(int64_t* dst) const { guard_.get(dst); }
    void setAutoRecover(bool on) { guard_.v[G_AUTO].store(on ? 1 : 0); }
    void requestDspReset() { resetReq_.store(true); }
    void requestPoison(int what) { poisonReq_.store(what); }   // test hook for the recovery self-test
    size_t frameBytes() const { return fb_; }
    size_t ringFrames() const { return ring_.capacityFrames(); }
    size_t buffered() const {
        uint64_t w = ring_.wrPos();
        uint64_t r = ring_.rdPos();
        uint64_t t = flushTarget_.load(std::memory_order_acquire);
        if (r < t) r = std::min(t, w);
        return (size_t)(w - r);
    }
    uint64_t written() const { return ring_.wrPos(); }
    uint64_t played() const {
        uint64_t r = ring_.rdPos();
        uint64_t t = flushTarget_.load(std::memory_order_acquire);
        return std::max(r, std::min(t, ring_.wrPos()));
    }
    void flush() {
        flushTarget_.store(ring_.wrPos(), std::memory_order_release);
        probe_.hw = FNV_INIT; probe_.fw = 0; probe_.pubProducer();   // new verification epoch (the consumer restarts its half when it sees the flush)
        flushGen_.fetch_add(1, std::memory_order_release);
    }
    void setEof(bool e) { eof_.store(e); }
    void setVolume(float v) { target_.store(v < 0.0f ? 0.0f : v); }
    void setRunning(bool r, bool fadeIn) {
        if (r) {
            pauseReq_.store(false);
            silent_.store(false);
            if (fadeIn) fadeReq_.store(true);
        }
        running_.store(r);
    }
    void requestPauseFade() {
        if (fmt_ == F32) pauseReq_.store(true);
    }
    bool silent() const { return silent_.load(); }
    uint32_t underflows() const { return underflows_.load(); }
    Peq& peq() { return peq_; }
    // 10.0 effect blocks (any non-audio thread)
    Peq& geq() { return geq_; }
    Compressor& comp() { return comp_; }
    DynEq& dynEq() { return dyn_; }
    Saturator& sat() { return sat_; }
    bool isFloat() const { return fmt_ == F32; }
    int rate() const { return rate_; }
    int channels() const { return ch_; }
    int fmt() const { return fmt_; }
    void setVizDelay(int frames) { vizDelay_.store(frames < 0 ? 0 : frames); }

    // Latest `len` mono samples of what was delivered (post EQ / limiter, pre volume). False if not enough yet.
    bool copyViz(float* dst, int len) const {
        if (len <= 0 || (size_t)len > VIZ / 2) return false;
        uint64_t w = vizWr_.load(std::memory_order_acquire);
        uint64_t d = (uint64_t)vizDelay_.load();
        if (w < (uint64_t)len + d) return false;
        uint64_t end = w - d;
        for (int i = 0; i < len; i++) dst[i] = viz_[(size_t)((end - (uint64_t)len + (uint64_t)i) & (VIZ - 1))];
        return true;
    }

    // ---- consumer side (audio callback). Writes exactly `frames` frames in the stream format. ----
    // Returns the number of frames that came from the ring (the rest is silence).
    int render(void* out, int frames) {
        uint8_t* o = (uint8_t*)out;
        framesTotal_ += frames;
        // 10.9: manual DSP reset / test poison requested from the UI thread
        if (int pz = poisonReq_.exchange(0)) { peq_.poison(pz == 1 ? std::nan("") : 1e30); geq_.poison(pz == 1 ? std::nan("") : 1e30); }
        if (resetReq_.exchange(false)) {
            resetDspState();
            latched_ = false; guard_.v[G_LATCHED].store(0, std::memory_order_relaxed);
            guard_.add(G_MAN_RESETS, 1); guard_.v[G_LAST_KIND].store(4, std::memory_order_relaxed);
            guard_.v[G_LAST_MS].store(framesTotal_ * 1000 / rate_, std::memory_order_relaxed);
        }
        // flush requested by the producer / UI?
        uint32_t fg = flushGen_.load(std::memory_order_acquire);
        if (fg != seenFlush_) {
            seenFlush_ = fg;
            ring_.skipTo(flushTarget_.load(std::memory_order_acquire));
            peq_.resetState();
            geq_.resetState();
            comp_.reset();
            safe_.reset();
            primed_ = false;
            curPrime_ = prime_;
            probeEpoch();
        }
        if (probeResetReq_.exchange(false)) probeEpoch();
        peq_.refresh();
        geq_.refresh();
        comp_.refresh();
        dyn_.refresh();
        sat_.refresh();
        conv_.refresh();
        stereo_.refresh();
        stage_.refresh();
        eight_.refresh();
        reverb_.refresh();
        if (!running_.load(std::memory_order_acquire)) {
            std::memset(o, 0, (size_t)frames * fb_);
            return 0;
        }
        const bool eof = eof_.load(std::memory_order_acquire);
        size_t avail = ring_.availRead();
        cbCount_.fetch_add(1, std::memory_order_relaxed);
        {
            uint32_t a32 = (uint32_t)avail;
            if (a32 < ringMin_.load(std::memory_order_relaxed)) ringMin_.store(a32, std::memory_order_relaxed);
            if (a32 > ringMax_.load(std::memory_order_relaxed)) ringMax_.store(a32, std::memory_order_relaxed);
        }
        if (!primed_) {
            if (avail >= curPrime_ || (eof && avail > 0)) {
                primed_ = true;
            } else {
                std::memset(o, 0, (size_t)frames * fb_);
                return 0;
            }
        }
        // float path: paused-by-request (fade finished) -> silence, ring kept for resume
        if (fmt_ == F32 && pauseReq_.load(std::memory_order_acquire) && fadeMode_ == 0 && fadeG_ <= 0.0f) {
            std::memset(o, 0, (size_t)frames * fb_);
            silent_.store(true);
            return 0;
        }
        size_t n = std::min<size_t>(avail, (size_t)frames);
        size_t got = n ? ring_.read(o, n) : 0;
        if (got < (size_t)frames) {
            std::memset(o + got * fb_, 0, ((size_t)frames - got) * fb_);
            if (!eof_.load()) {
                underflows_.fetch_add(1);
                primed_ = false;
                curPrime_ = reprime_;
                probe_.add(P_ZFILL, (int64_t)(frames - got));
            }
        }
        const bool wantPre = got > 0 && (probeOn_.load(std::memory_order_relaxed) || (fmt_ == F32 && guard_.v[G_AUTO].load(std::memory_order_relaxed)));
        float preMean = 0.0f;
        bool preKept = false;
        if (wantPre) preKept = probeIn(o, (int)got, preMean);
        if (fmt_ == F32 && got > 0) {
            postFloat((float*)o, (int)got);
            guardCheck((float*)o, (int)got, preKept, preMean);
            safetyLimit((float*)o, (int)got);
        }
        else if (got > 0) {  // integer / raw streams are never modified; they only feed the analyser tap
            totBlocks_.fetch_add(1, std::memory_order_relaxed);
            lastBlockAltered_.store(false, std::memory_order_relaxed);
            if (vizInt_.load(std::memory_order_relaxed)) tapInt(o, (int)got);
        }
        if (preKept && probeOn_.load(std::memory_order_relaxed)) probeOut(o, (int)got);
        return (int)got;
    }

    // Test helper: number of ring frames needed before playback starts.
    size_t primeFrames() const { return prime_; }

private:
    // ---------------------------------------------------------------------------------------------
    // 10.9 Audio Lab: bit-perfect probe + DSP guard (audio thread only; relaxed atomics, no allocation)
    // ---------------------------------------------------------------------------------------------
    void resetDspState() {
        peq_.resetState(); geq_.resetState(); comp_.reset(); dyn_.resetState(); stereo_.resetState(); stage_.resetState(); eight_.resetState(); reverb_.resetState(); conv_.resetState();
        tpl_.reset(); safe_.reset(); nGain_ = normTarget_.load(std::memory_order_relaxed);
    }
    void probeEpoch() {
        int64_t ep = probe_.v[P_EPOCH].load(std::memory_order_relaxed);
        int64_t hwr = probe_.v[P_HWR].load(std::memory_order_relaxed), fwr = probe_.v[P_FWR].load(std::memory_order_relaxed);
        probe_.clear();
        probe_.v[P_EPOCH].store(ep + 1, std::memory_order_relaxed);
        probe_.hw = (uint64_t)hwr; probe_.fw = (uint64_t)fwr;   // the producer owns these; keep what it published
        probe_.pubProducer();
    }
    // Before processing: hash + integrity statistics of what came out of the ring, and a copy for the later comparison.
    bool probeIn(const uint8_t* o, int n, float& meanOut) {
        const size_t bps = (size_t)bytesPerSample(fmt_);
        const bool keep = (size_t)n <= preCap_;
        if (keep) std::memcpy(pre_.data(), o, (size_t)n * fb_); else probe_.add(P_SKIP, 1);
        if (!probeOn_.load(std::memory_order_relaxed)) {   // guard only: just the mean
            double s = 0; const float* f = (const float*)o;
            for (int i = 0; i < n * ch_; i++) s += f[i];
            meanOut = (float)(s / (double)(n * ch_));
            return keep;
        }
        probe_.hin = fnv1a(probe_.hin, o, (size_t)n * fb_);
        const float full = fmt_ == F32 ? 1.0f : 0.99996f;
        int64_t clip = 0, jumps = 0, zruns = 0;
        float peak = 0.f;
        const int64_t zthr = std::max(8, rate_ / 200);   // 5 ms
        double sumAll = 0;
        for (int i = 0; i < n; i++) {
            bool allZero = true;
            for (int c = 0; c < ch_; c++) {
                float x = labSample(o + ((size_t)i * ch_ + c) * bps, fmt_);
                if (x != x) { x = 0.f; }
                float ax = std::fabs(x);
                if (ax > peak) peak = ax;
                if (ax >= full) clip++;
                if (x != 0.f) allZero = false;
                if (c < 2) {
                    if (probe_.havePrev && std::fabs(x - probe_.prev[c]) > 1.2f) jumps++;
                    probe_.prev[c] = x;
                    if (c == 0) probe_.dcL += x; else probe_.dcR += x;
                }
                sumAll += x;
            }
            probe_.havePrev = true;
            if (allZero) {
                if (probe_.seenSound) { probe_.zrun++; if (probe_.zrun == zthr) zruns++; }
            } else { probe_.seenSound = true; probe_.zrun = 0; }
        }
        probe_.dcN += n;
        meanOut = (float)(sumAll / (double)(n * ch_));
        probe_.add(P_FRAMES, n); probe_.add(P_BLOCKS, 1);
        if (clip) probe_.add(P_CLIP, clip);
        if (jumps) probe_.add(P_JUMPS, jumps);
        if (zruns) probe_.add(P_ZRUNS, zruns);
        int64_t pk = (int64_t)((double)peak * 1e6);
        if (pk > probe_.v[P_PEAK].load(std::memory_order_relaxed)) probe_.v[P_PEAK].store(pk, std::memory_order_relaxed);
        probe_.v[P_HIN].store((int64_t)probe_.hin, std::memory_order_relaxed);
        probe_.v[P_DCL].store((int64_t)(probe_.dcL / (double)probe_.dcN * 1e6), std::memory_order_relaxed);
        probe_.v[P_DCR].store((int64_t)((ch_ > 1 ? probe_.dcR : probe_.dcL) / (double)probe_.dcN * 1e6), std::memory_order_relaxed);
        return keep;
    }
    // After processing: compare what is handed to the device with what came out of the ring.
    void probeOut(const uint8_t* o, int n) {
        const size_t bps = (size_t)bytesPerSample(fmt_);
        probe_.hout = fnv1a(probe_.hout, o, (size_t)n * fb_);
        const int64_t base = probe_.v[P_FRAMES].load(std::memory_order_relaxed) - n;   // index of the first frame of this block
        int64_t modF = 0, modS = 0, nonf = 0, first = -1;
        double maxd = 0;
        for (int i = 0; i < n; i++) {
            bool fm = false;
            const size_t off = (size_t)i * fb_;
            if (std::memcmp(o + off, pre_.data() + off, fb_) != 0) {
                for (int c = 0; c < ch_; c++) {
                    const size_t so = off + (size_t)c * bps;
                    if (std::memcmp(o + so, pre_.data() + so, bps) == 0) continue;
                    modS++; fm = true;
                    double a = labSample(o + so, fmt_), b = labSample(pre_.data() + so, fmt_);
                    double d = std::fabs(a - b);
                    if (fmt_ != F32) d *= (fmt_ == I16 ? 32768.0 : fmt_ == I24 ? 8388608.0 : 2147483648.0);
                    else d *= 1e9;
                    if (d == d && d > maxd) maxd = d;
                }
            }
            if (fm) { modF++; if (first < 0) first = base + i; }
            if (fmt_ == F32) { float x; std::memcpy(&x, o + off, 4); if (!std::isfinite(x)) nonf++; if (ch_ > 1) { std::memcpy(&x, o + off + 4, 4); if (!std::isfinite(x)) nonf++; } }
        }
        probe_.add(P_SAME, n - modF);
        if (modF) { probe_.add(P_MODF, modF); probe_.add(P_MODS, modS); }
        if (nonf) probe_.add(P_NONF, nonf);
        if (first >= 0 && probe_.v[P_FIRST].load(std::memory_order_relaxed) < 0) probe_.v[P_FIRST].store(first, std::memory_order_relaxed);
        if ((int64_t)maxd > probe_.v[P_MAXD].load(std::memory_order_relaxed)) probe_.v[P_MAXD].store((int64_t)maxd, std::memory_order_relaxed);
        probe_.v[P_HOUT].store((int64_t)probe_.hout, std::memory_order_relaxed);
    }
    // After the float chain: detect NaN / Inf / runaway / DC runaway; recover (replace the block by the unprocessed input, reset every stage).
    void guardCheck(float* d, int n, bool preKept, float preMean) {
        guard_.add(G_CHECKED, 1);
        const int cnt = n * ch_;
        bool nonf = false;
        float peak = 0.f;
        double sum = 0;
        for (int i = 0; i < cnt; i++) {
            float x = d[i];
            if (!std::isfinite(x)) { nonf = true; break; }
            float ax = std::fabs(x);
            if (ax > peak) peak = ax;
            sum += x;
        }
        int kind = 0;
        if (nonf) { kind = 1; guard_.add(G_NONF, 1); }
        else {
            int64_t pk = (int64_t)((double)peak * 1e6);
            if (pk > guard_.v[G_POST_PEAK].load(std::memory_order_relaxed)) guard_.v[G_POST_PEAK].store(pk, std::memory_order_relaxed);
            if (peak > 32.0f) { kind = 2; guard_.add(G_OVER, 1); }
            else {
                float mean = (float)(sum / (double)cnt);
                if (std::fabs(mean) > 0.5f && std::fabs(preMean) < 0.05f) { if (++guard_.dcStreak >= 3) { kind = 3; guard_.add(G_DC, 1); guard_.dcStreak = 0; } }
                else guard_.dcStreak = 0;
            }
        }
        if (!kind) return;
        guard_.v[G_LAST_KIND].store(kind, std::memory_order_relaxed);
        const int64_t nowMs = framesTotal_ * 1000 / rate_;
        guard_.v[G_LAST_MS].store(nowMs, std::memory_order_relaxed);
        if (!guard_.v[G_AUTO].load(std::memory_order_relaxed)) return;   // counting only
        if (preKept) std::memcpy(d, pre_.data(), (size_t)n * fb_); else std::memset(d, 0, (size_t)n * fb_);
        for (int i = 0; i < cnt; i++) if (!std::isfinite(d[i])) d[i] = 0.f;   // an input that was already broken must not pass either
        resetDspState();
        guard_.add(G_AUTO_RESETS, 1); guard_.add(G_BYPASSED, 1);
        guard_.evFrames[0] = guard_.evFrames[1]; guard_.evFrames[1] = guard_.evFrames[2]; guard_.evFrames[2] = framesTotal_;
        if (framesTotal_ - guard_.evFrames[0] < (int64_t)5 * rate_) { latched_ = true; guard_.v[G_LATCHED].store(1, std::memory_order_relaxed); }
    }

    void tapInt(const uint8_t* o, int n) {
        uint64_t w = vizWr_.load(std::memory_order_relaxed);
        for (int i = 0; i < n; i++) {
            float s = 0.0f;
            for (int c = 0; c < ch_; c++) {
                const uint8_t* p = o + ((size_t)i * ch_ + c) * (size_t)bytesPerSample(fmt_);
                if (fmt_ == I16) s += (float)(int16_t)(p[0] | (p[1] << 8)) * (1.0f / 32768.0f);
                else if (fmt_ == I24) { int32_t x = (int32_t)(((uint32_t)p[0] << 8) | ((uint32_t)p[1] << 16) | ((uint32_t)p[2] << 24)); s += (float)(x >> 8) * (1.0f / 8388608.0f); }
                else { int32_t x; std::memcpy(&x, p, 4); s += (float)x * (1.0f / 2147483648.0f); }
            }
            viz_[(size_t)((w + (uint64_t)i) & (VIZ - 1))] = s / (float)ch_;
        }
        vizWr_.store(w + (uint64_t)n, std::memory_order_release);
    }

    /**
     * og63 automatic safety limiter. Reverb, Stage, 8D and EQ boosts add level, and a float stream that goes over 1.0 is hard-clipped by the
     * audio device (the harsh "jhir jhir" crackle on loud tracks). Once any DSP has altered the signal, a transparent look-ahead true-peak
     * limiter (ceiling -0.3 dBFS, 1.5 ms) stays in the path for the rest of the stream. It is bit-exact while the signal is under the ceiling,
     * skipped in bit-perfect mode, and replaced by the user's own limiter when that is on. It runs AFTER guardCheck so the guard still sees
     * the raw chain output (a runaway filter must be detected and reset, not hidden by the limiter).
     */
    void safetyLimit(float* d, int n) {
        if (bitPerfect_.load(std::memory_order_relaxed) || latched_ || ch_ > 2 || tplOn_.load(std::memory_order_relaxed)) {
            safeOn_.store(false, std::memory_order_relaxed);
            return;
        }
        bool bad = false;
        for (int i = 0, cnt = n * ch_; i < cnt; i++) { if (!std::isfinite(d[i])) { bad = true; break; } }
        if (bad) { safeOn_.store(false, std::memory_order_relaxed); return; }
        if (lastAltered_ && !safeOn_.load(std::memory_order_relaxed)) { safe_.prime(d); safeOn_.store(true, std::memory_order_relaxed); }
        if (safeOn_.load(std::memory_order_relaxed)) {
            safe_.process(d, n);
            if (safe_.takeMinGain() < 1.0f) lastBlockAltered_.store(true, std::memory_order_relaxed);
        }
    }

    void postFloat(float* d, int n) {
        const bool bp = bitPerfect_.load(std::memory_order_relaxed);
        bool altered = false;
        if (!bp && !latched_) {
            // 10.0 documented order: Preamp / normalisation -> Graphic EQ -> Parametric EQ -> Convolution -> Crossfeed / stereo DSP -> Stage (3D room) -> 8D -> Reverb
            //                        -> Saturation -> Dynamic EQ -> Compressor -> True-peak limiter -> Volume (below) -> Output
            const float nt = normTarget_.load(std::memory_order_relaxed);
            if (nt != 1.0f || nGain_ != 1.0f) {   // smoothed normalisation gain (ReplayGain / R128)
                for (int i = 0; i < n; i++) {
                    nGain_ += (nt - nGain_) * gainK_;
                    for (int c = 0; c < ch_; c++) d[i * ch_ + c] *= nGain_;
                }
                if (std::fabs(nGain_ - nt) < 1e-6f) nGain_ = nt;
                altered = true;
            }
            if (geq_.active()) altered = true;
            geq_.process(d, n, ch_);
            if (peq_.active()) altered = true;
            peq_.process(d, n, ch_);
            if (ch_ == 2 && conv_.active()) { conv_.process(d, n); altered = true; }
            if (ch_ == 2 && stereo_.active()) { stereo_.process(d, n); altered = true; }
            if (ch_ == 2 && stage_.active()) { stage_.process(d, n); altered = true; }   // 15.4 Stage: 3D spatial room
            if (ch_ == 2 && eight_.active()) { eight_.process(d, n); altered = true; }   // 15.6 8D audio: orbiting source
            if (ch_ == 2 && reverb_.active()) { reverb_.process(d, n); altered = true; } // 15.6 Reverb (FDN)
            if (sat_.active()) { sat_.process(d, n * ch_); altered = true; }
            if (dyn_.active()) { dyn_.process(d, n, ch_); altered = true; }
            if (comp_.active()) { comp_.process(d, n, ch_); altered = true; }
            if (ch_ <= 2 && tplOn_.load(std::memory_order_relaxed)) {
                if (!tplWasOn_) { tpl_.reset(); tplWasOn_ = true; }
                tpl_.process(d, n);
                if (tpl_.takeMinGain() < 1.0f) altered = true;
            } else tplWasOn_ = false;
        }
        // visualiser tap (mono mix)
        uint64_t w = vizWr_.load(std::memory_order_relaxed);
        for (int i = 0; i < n; i++) {
            float s = 0.0f;
            for (int c = 0; c < ch_; c++) s += d[i * ch_ + c];
            viz_[(size_t)((w + (uint64_t)i) & (VIZ - 1))] = s / (float)ch_;
        }
        vizWr_.store(w + (uint64_t)n, std::memory_order_release);
        lastAltered_ = altered;   // DSP stages only (a fade or a volume below 1 cannot push the signal over full scale)
        // fades (pause / resume) and smoothed volume
        if (fadeReq_.exchange(false)) { fadeMode_ = 3; fadeG_ = 0.0f; }
        bool pr = pauseReq_.load(std::memory_order_relaxed);
        if (pr && fadeMode_ != 0 && fadeMode_ != 1) fadeMode_ = 1;
        if (!pr && (fadeMode_ == 1 || fadeMode_ == 0)) fadeMode_ = 3;
        const float step = 1.0f / (float)fadeFrames_;
        const float tg = bp ? 1.0f : target_.load(std::memory_order_relaxed);
        if (fadeMode_ != 2 || gain_ != 1.0f || tg != 1.0f) altered = true;
        for (int i = 0; i < n; i++) {
            if (fadeMode_ == 1) { fadeG_ -= step; if (fadeG_ <= 0.0f) { fadeG_ = 0.0f; fadeMode_ = 0; } }
            else if (fadeMode_ == 3) { fadeG_ += step; if (fadeG_ >= 1.0f) { fadeG_ = 1.0f; fadeMode_ = 2; } }
            gain_ += (tg - gain_) * gainK_;
            float g = gain_ * (fadeMode_ == 2 ? 1.0f : fadeG_);
            if (g == 1.0f) continue;
            for (int c = 0; c < ch_; c++) d[i * ch_ + c] *= g;
        }
        if (std::fabs(gain_ - tg) < 1e-6f) gain_ = tg;
        totBlocks_.fetch_add(1, std::memory_order_relaxed);
        if (altered) alteredBlocks_.fetch_add(1, std::memory_order_relaxed);
        lastBlockAltered_.store(altered, std::memory_order_relaxed);
    }

    LabProbe probe_;
    LabGuard guard_;
    std::vector<uint8_t> pre_;
    size_t preCap_ = 0;
    int64_t framesTotal_ = 0;
    bool latched_ = false;
    std::atomic<bool> probeOn_{true}, resetReq_{false}, probeResetReq_{false};
    std::atomic<int> poisonReq_{0};
    int rate_ = 48000, ch_ = 2, fmt_ = F32;
    size_t fb_ = 8, prime_ = 64, reprime_ = 64, curPrime_ = 64;
    ByteRing ring_;
    Peq peq_, geq_;
    Compressor comp_;
    DynEq dyn_;
    Saturator sat_;
    std::vector<float> viz_;
    std::atomic<uint64_t> vizWr_{0};
    std::atomic<int> vizDelay_{0};
    std::atomic<uint64_t> flushTarget_{0};
    std::atomic<uint32_t> flushGen_{0};
    uint32_t seenFlush_ = 0;
    std::atomic<bool> eof_{false}, running_{false}, pauseReq_{false}, silent_{false}, fadeReq_{false};
    std::atomic<uint32_t> underflows_{0};
    std::atomic<float> target_{1.0f};
    float gain_ = 1.0f, gainK_ = 0.01f;
    float fadeG_ = 0.0f;
    int fadeMode_ = 3;  // 0 = silent after fade-out, 1 = fading out, 2 = full, 3 = fading in
    int fadeFrames_ = 384;
    bool primed_ = false;
    // 9.5 state
    Convolver conv_;
    StereoDsp stereo_;
    StageDsp stage_;
    EightDsp eight_;
    ReverbDsp reverb_;
    TruePeakLimiter tpl_, safe_;
    std::atomic<bool> safeOn_{false};
    bool lastAltered_ = false;
    Spectrum spec_;
    std::vector<float> specBuf_;
    int specFft_ = 4096, specBands_ = 48, specRate_ = 0;
    std::atomic<bool> bitPerfect_{false}, tplOn_{false}, vizInt_{true}, lastBlockAltered_{false};
    bool tplWasOn_ = false;
    std::atomic<float> normTarget_{1.0f}, normDb_{0.0f};
    float nGain_ = 1.0f;
    std::atomic<uint32_t> cbCount_{0}, ringMin_{UINT32_MAX}, ringMax_{0}, totBlocks_{0}, alteredBlocks_{0};
    std::mutex irMu_;
    IrData irSrc_;
    int irStreamRate_ = 0;
    bool irNormalize_ = true;
    float irGainDb_ = 0.f;
    Convolver::Info convInfo_;
};

}  // namespace aura
