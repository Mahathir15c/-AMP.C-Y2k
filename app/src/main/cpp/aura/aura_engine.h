// AuraPlayer native output engine: owns one Oboe output stream and the Core (ring + EQ + render).
#pragma once
#include <cstring>  // Oboe headers rely on this being included transitively
#include <oboe/Oboe.h>
#include <memory>
#include <mutex>
#include <string>
#include "aura_render.h"

namespace aura {

struct OpenCfg {
    int rate = 48000;
    int channels = 2;
    int fmt = F32;       // aura::Fmt
    int deviceId = 0;    // 0 = system default routing
    int perf = 0;        // 0 low latency, 1 none (standard), 2 power saving
    int sharing = 0;     // 0 shared, 1 exclusive (request only; the granted mode is reported)
    int ringMs = 200;    // size of the PCM queue between the decoder and the audio callback
    bool strict = false; // true: no fallback attempts (used for bit-perfect streams)
};

class Engine {
public:
    Engine();
    ~Engine();
    int open(const OpenCfg& c);       // 0 = ok, otherwise an oboe::Result code (negative) or a positive AURA_ERR_*
    int start();
    int pause(bool fade);
    void flush();
    void markEof(bool e) { core_.setEof(e); }
    void close();
    int recover();                    // re-open on the default route after a disconnect (float streams only)
    std::string info();
    Core& core() { return core_; }
    bool disconnected() const { return disconnected_.load(); }
    bool isOpen() const { return stream_ != nullptr; }
    int xruns();
    // 10.9: {status (0 ok, -1 not available, else oboe::Result), framePosition, monotonic nanos, framesWritten, framesRead}; never blocks
    void timestamp(int64_t* out5);

    static constexpr int ERR_NOT_OPEN = 1001;
    static constexpr int ERR_MISMATCH = 1002;
    static constexpr int ERR_RAW_RECOVER = 1003;

private:
    struct Cb;
    int openOnce(const OpenCfg& c, std::string& tried);
    void closeLocked();

    std::mutex ctl_;
    Core core_;
    std::shared_ptr<oboe::AudioStream> stream_;
    std::shared_ptr<Cb> cb_;
    std::unique_ptr<oboe::LatencyTuner> tuner_;
    OpenCfg cfg_, req_;
    std::string attempts_;
    std::atomic<bool> disconnected_{false};
    std::atomic<int> lastError_{0};
    std::atomic<int> loadPct_{0};
    std::atomic<int64_t> cbNsAvg_{0}, cbNsMax_{0};
    std::atomic<uint32_t> cbLate_{0};   // callbacks that took longer than the time they had (frames / rate)
};

}  // namespace aura
