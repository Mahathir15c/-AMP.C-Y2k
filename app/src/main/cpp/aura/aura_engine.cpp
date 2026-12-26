#include "aura_engine.h"
#include <android/log.h>
#include <chrono>
#include <sstream>
#include <thread>
#if defined(__x86_64__)
#include <xmmintrin.h>
#endif

#define TAG "AuraNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

namespace aura {

struct Engine::Cb : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
    Engine* e;
    explicit Cb(Engine* en) : e(en) {}
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* s, void* data, int32_t frames) override {
        auto t0 = std::chrono::steady_clock::now();
#if defined(__aarch64__)
        {   // og63: flush denormals to zero on the audio thread. Filter and reverb tails that decay into denormal numbers made the
            // CPU several times slower for a while (a late callback = an underrun = a crackle). Inaudible: below -750 dB.
            uint64_t fpcr;
            __asm__ volatile("mrs %0, fpcr" : "=r"(fpcr));
            if (!(fpcr & (1ull << 24))) { fpcr |= (1ull << 24); __asm__ volatile("msr fpcr, %0" : : "r"(fpcr)); }
        }
#elif defined(__x86_64__)
        _mm_setcsr(_mm_getcsr() | 0x8040);   // FTZ + DAZ
#endif
        e->core_.render(data, frames);
        if (e->tuner_) e->tuner_->tune();
        auto ns = std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now() - t0).count();
        int64_t avg = e->cbNsAvg_.load(std::memory_order_relaxed);
        avg += (ns - avg) / 16;
        e->cbNsAvg_.store(avg, std::memory_order_relaxed);
        double budget = 1e9 * (double)frames / (double)s->getSampleRate();
        if (ns > e->cbNsMax_.load(std::memory_order_relaxed)) e->cbNsMax_.store(ns, std::memory_order_relaxed);
        if ((double)ns > budget) e->cbLate_.fetch_add(1, std::memory_order_relaxed);
        e->loadPct_.store((int)(100.0 * (double)avg / budget), std::memory_order_relaxed);
        return oboe::DataCallbackResult::Continue;
    }
    bool onError(oboe::AudioStream*, oboe::Result r) override {
        LOGW("stream error: %s", oboe::convertToText(r));
        e->lastError_.store((int)r);
        if (r == oboe::Result::ErrorDisconnected) e->disconnected_.store(true);
        return false;  // let Oboe close the stream; the Java side decides what to do next
    }
};

static oboe::AudioFormat toOboe(int f) {
    switch (f) {
        case I16: return oboe::AudioFormat::I16;
        case I24: return oboe::AudioFormat::I24;
        case I32: return oboe::AudioFormat::I32;
        default: return oboe::AudioFormat::Float;
    }
}
static const char* fmtName(int f) { return f == I16 ? "16-bit PCM" : f == I24 ? "24-bit PCM" : f == I32 ? "32-bit PCM" : "float32"; }
static const char* perfName(oboe::PerformanceMode p) {
    return p == oboe::PerformanceMode::LowLatency ? "low latency" : p == oboe::PerformanceMode::PowerSaving ? "power saving" : "standard";
}

Engine::Engine() {}
Engine::~Engine() { std::lock_guard<std::mutex> g(ctl_); closeLocked(); }

int Engine::openOnce(const OpenCfg& c, std::string& tried) {
    oboe::AudioStreamBuilder b;
    b.setDirection(oboe::Direction::Output)
        ->setSampleRate(c.rate)
        ->setChannelCount(c.channels)
        ->setFormat(toOboe(c.fmt))
        ->setUsage(oboe::Usage::Media)
        ->setContentType(oboe::ContentType::Music)
        ->setPerformanceMode(c.perf == 0 ? oboe::PerformanceMode::LowLatency
                              : c.perf == 2 ? oboe::PerformanceMode::PowerSaving
                                            : oboe::PerformanceMode::None)
        ->setSharingMode(c.sharing == 1 ? oboe::SharingMode::Exclusive : oboe::SharingMode::Shared)
        // Aura never lets Oboe convert behind its back: what is opened is what is written.
        ->setFormatConversionAllowed(false)
        ->setChannelConversionAllowed(false)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::None);
    if (c.deviceId > 0) b.setDeviceId(c.deviceId);
    cb_ = std::make_shared<Cb>(this);
    b.setDataCallback(cb_);
    b.setErrorCallback(cb_);
    std::shared_ptr<oboe::AudioStream> s;
    oboe::Result r = b.openStream(s);
    std::ostringstream t;
    t << (c.perf == 0 ? "LowLatency" : c.perf == 2 ? "PowerSaving" : "Standard") << "+" << (c.sharing ? "Exclusive" : "Shared")
      << (c.deviceId > 0 ? "+dev" : "+default") << ": " << oboe::convertToText(r) << "; ";
    tried += t.str();
    if (r != oboe::Result::OK || !s) return (int)(r == oboe::Result::OK ? oboe::Result::ErrorInternal : r);
    // Verify what was granted. Anything different from the request is refused (the caller falls back).
    bool ok = s->getFormat() == toOboe(c.fmt) && s->getChannelCount() == c.channels && s->getSampleRate() == c.rate;
    if (c.deviceId > 0 && s->getDeviceId() != c.deviceId) ok = false;
    if (!ok) {
        std::ostringstream m;
        m << "granted rate " << s->getSampleRate() << " ch " << s->getChannelCount() << " dev " << s->getDeviceId() << "; ";
        tried += m.str();
        s->close();
        return ERR_MISMATCH;
    }
    stream_ = s;
    return 0;
}

int Engine::open(const OpenCfg& c) {
    std::lock_guard<std::mutex> g(ctl_);
    closeLocked();
    req_ = c;
    disconnected_.store(false);
    lastError_.store(0);
    attempts_.clear();
    cbNsMax_.store(0); cbLate_.store(0);
    core_.configure(c.rate, c.channels, c.fmt, c.ringMs);
    // Attempt ladder: what was asked, then (unless strict) the same without exclusive, then standard performance mode.
    OpenCfg a = c;
    int rc = openOnce(a, attempts_);
    if (rc != 0 && !c.strict) {
        if (a.sharing == 1) { a.sharing = 0; rc = openOnce(a, attempts_); }
        if (rc != 0 && a.perf == 0) { a.perf = 1; rc = openOnce(a, attempts_); }
        if (rc != 0 && a.deviceId > 0) { a.deviceId = 0; rc = openOnce(a, attempts_); }
    }
    if (rc != 0) { LOGW("open failed (%d): %s", rc, attempts_.c_str()); return rc; }
    cfg_ = a;
    core_.setVizDelay(stream_->getBufferSizeInFrames());
    tuner_.reset();
    if (stream_->getAudioApi() == oboe::AudioApi::AAudio && cfg_.perf == 0 && stream_->isXRunCountSupported())
        tuner_ = std::make_unique<oboe::LatencyTuner>(*stream_);
    LOGI("opened: %s", attempts_.c_str());
    return 0;
}

int Engine::start() {
    std::lock_guard<std::mutex> g(ctl_);
    if (!stream_) return ERR_NOT_OPEN;
    core_.setRunning(true, true);
    oboe::Result r = stream_->requestStart();
    return (int)r;
}

int Engine::pause(bool fade) {
    std::lock_guard<std::mutex> g(ctl_);
    if (!stream_) return ERR_NOT_OPEN;
    if (fade && core_.isFloat()) {
        core_.requestPauseFade();
        for (int i = 0; i < 30 && !core_.silent(); i++) std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    oboe::Result r = stream_->requestPause();
    core_.setRunning(false, false);
    return (int)r;
}

void Engine::flush() {
    std::lock_guard<std::mutex> g(ctl_);
    core_.flush();
    if (stream_ && stream_->getState() == oboe::StreamState::Paused) stream_->requestFlush();  // also clear what the device already holds
}

void Engine::closeLocked() {
    // The stream must be closed first: close() waits for a running callback, which may still use tuner_.
    if (stream_) {
        stream_->requestStop();
        stream_->close();
        stream_.reset();
    }
    tuner_.reset();
    cb_.reset();
}

void Engine::close() { std::lock_guard<std::mutex> g(ctl_); closeLocked(); }

int Engine::recover() {
    std::lock_guard<std::mutex> g(ctl_);
    if (req_.fmt != F32) return ERR_RAW_RECOVER;  // raw / DoP words must never be played on another device
    closeLocked();
    OpenCfg c = req_;
    c.deviceId = 0;
    c.sharing = 0;
    c.strict = false;
    attempts_.clear();
    core_.configure(c.rate, c.channels, c.fmt, c.ringMs);
    int rc = openOnce(c, attempts_);
    if (rc != 0 && c.perf == 0) { c.perf = 1; rc = openOnce(c, attempts_); }
    if (rc != 0) return rc;
    cfg_ = c;
    disconnected_.store(false);
    core_.setVizDelay(stream_->getBufferSizeInFrames());
    core_.setRunning(true, true);
    return (int)stream_->requestStart();
}

int Engine::xruns() {
    std::lock_guard<std::mutex> g(ctl_);
    if (!stream_ || !stream_->isXRunCountSupported()) return 0;
    auto v = stream_->getXRunCount();
    return v ? v.value() : 0;
}

void Engine::timestamp(int64_t* out) {
    for (int i = 0; i < 5; i++) out[i] = 0;
    std::unique_lock<std::mutex> g(ctl_, std::try_to_lock);
    if (!g.owns_lock() || !stream_) { out[0] = -1; return; }
    auto ts = stream_->getTimestamp(CLOCK_MONOTONIC);
    if (!ts) { out[0] = (int64_t)ts.error(); } else { out[1] = ts.value().position; out[2] = ts.value().timestamp; }
    out[3] = stream_->getFramesWritten();
    out[4] = stream_->getFramesRead();
}

std::string Engine::info() {
    std::lock_guard<std::mutex> g(ctl_);
    std::ostringstream o;
    o << "version=" << oboe::getVersionText() << ";";
    if (!stream_) { o << "open=0;tried=" << attempts_ << ";"; return o.str(); }
    oboe::AudioStream* s = stream_.get();
    o << "open=1;api=" << (s->getAudioApi() == oboe::AudioApi::AAudio ? "AAudio" : "OpenSL ES")
      << ";rate=" << s->getSampleRate()
      << ";hw=" << s->getHardwareSampleRate()
      << ";ch=" << s->getChannelCount()
      << ";fmt=" << fmtName(cfg_.fmt)
      << ";dev=" << s->getDeviceId()
      << ";perf=" << perfName(s->getPerformanceMode())
      << ";share=" << (s->getSharingMode() == oboe::SharingMode::Exclusive ? "exclusive" : "shared")
      << ";reqshare=" << (req_.sharing ? "exclusive" : "shared")
      << ";mmap=" << (s->getAudioApi() == oboe::AudioApi::AAudio && oboe::OboeExtensions::isMMapUsed(s) ? 1 : 0)
      << ";burst=" << s->getFramesPerBurst()
      << ";buf=" << s->getBufferSizeInFrames()
      << ";cap=" << s->getBufferCapacityInFrames()
      << ";ring=" << core_.ringFrames()
      << ";xr=" << (s->isXRunCountSupported() ? (s->getXRunCount() ? s->getXRunCount().value() : 0) : -1)
      << ";uf=" << core_.underflows()
      << ";load=" << loadPct_.load()
      << ";cbavg=" << cbNsAvg_.load() / 1000 << ";cbmax=" << cbNsMax_.load() / 1000 << ";late=" << cbLate_.load()
      << ";cbs=" << core_.callbacks() << ";rmin=" << core_.ringMinFrames() << ";rmax=" << core_.ringMaxFrames()
      << ";tot=" << core_.totalBlocks() << ";alt=" << core_.alteredBlocks() << ";lastalt=" << (core_.lastBlockAltered() ? 1 : 0)
      << ";bp=" << (core_.bitPerfect() ? 1 : 0) << ";lim=" << (core_.limiterOn() ? 1 : 0) << ";dlat=" << core_.dspLatencyFrames()
      << ";norm=" << core_.normGainDb() << ";conv=" << (core_.conv().active() ? 1 : 0)
      << ";disc=" << (disconnected_.load() ? 1 : 0)
      << ";err=" << lastError_.load() << ";";
    auto lat = s->calculateLatencyMillis();
    if (lat) o << "lat=" << lat.value() << ";";
    o << "tried=" << attempts_ << ";";
    return o.str();
}

}  // namespace aura
