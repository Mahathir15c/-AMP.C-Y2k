// JNI bridge for com.aura.player.Nat. Every call is a thin wrapper; all state lives in aura::Engine.
#include <jni.h>
#include <string>
#include "aura_engine.h"
#include "aura_labtest.h"

using aura::Engine;
using aura::GraphicLayout;
using aura::CompParams;
using aura::SatParams;
using aura::DynEqParams;

#define FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_aura_player_Nat_##name
static inline Engine* E(jlong h) { return reinterpret_cast<Engine*>(h); }

FN(jlong, nCreate)(JNIEnv*, jclass) { return reinterpret_cast<jlong>(new Engine()); }
FN(void, nDestroy)(JNIEnv*, jclass, jlong h) { delete E(h); }

FN(jint, nOpen)(JNIEnv*, jclass, jlong h, jint rate, jint ch, jint fmt, jint dev, jint perf, jint sharing, jint ringMs, jboolean strict) {
    aura::OpenCfg c;
    c.rate = rate; c.channels = ch; c.fmt = fmt; c.deviceId = dev; c.perf = perf; c.sharing = sharing; c.ringMs = ringMs; c.strict = strict;
    return E(h)->open(c);
}
FN(jint, nStart)(JNIEnv*, jclass, jlong h) { return E(h)->start(); }
FN(jint, nPause)(JNIEnv*, jclass, jlong h, jboolean fade) { return E(h)->pause(fade); }
FN(void, nFlush)(JNIEnv*, jclass, jlong h) { E(h)->flush(); }
FN(void, nEof)(JNIEnv*, jclass, jlong h, jboolean e) { E(h)->markEof(e); }
FN(void, nClose)(JNIEnv*, jclass, jlong h) { E(h)->close(); }
FN(jint, nRecover)(JNIEnv*, jclass, jlong h) { return E(h)->recover(); }
FN(jboolean, nDisconnected)(JNIEnv*, jclass, jlong h) { return E(h)->disconnected(); }

// Non-blocking: copies as many whole frames as fit and returns the number of BYTES accepted.
FN(jint, nWriteFloats)(JNIEnv* env, jclass, jlong h, jfloatArray a, jint off, jint count) {
    Engine* e = E(h);
    size_t fb = e->core().frameBytes();
    jfloat* p = (jfloat*)env->GetPrimitiveArrayCritical(a, nullptr);
    if (!p) return -1;
    size_t frames = (size_t)count * sizeof(float) / fb;
    size_t n = e->core().writeFrames((const uint8_t*)(p + off), frames);
    env->ReleasePrimitiveArrayCritical(a, p, JNI_ABORT);
    return (jint)(n * fb);
}
// OG70: run the render chain without an Oboe stream (USB exclusive output with DSP).
FN(void, nConfigure)(JNIEnv*, jclass, jlong h, jint rate, jint ch) {
    E(h)->core().configure(rate, ch, aura::F32, 200);
    E(h)->core().setEof(true);                 // no priming wait: every block written is rendered at once
    E(h)->core().setRunning(true, false);
}
FN(void, nProcess)(JNIEnv* env, jclass, jlong h, jfloatArray a, jint count) {
    aura::Core& c = E(h)->core();
    const size_t ch = (size_t)c.channels();
    if (ch == 0 || count < 0 || count > env->GetArrayLength(a)) return;
    jfloat* p = env->GetFloatArrayElements(a, nullptr);
    if (!p) return;
    for (size_t at = 0, total = (size_t)count / ch; at < total;) {
        const size_t n = std::min<size_t>(total - at, 1024);
        const size_t w = c.writeFrames((const uint8_t*)(p + at * ch), n);
        if (w == 0) break;
        c.render(p + at * ch, (int)w);
        at += w;
    }
    env->ReleaseFloatArrayElements(a, p, 0);
}
FN(jint, nWriteBytes)(JNIEnv* env, jclass, jlong h, jbyteArray a, jint off, jint len) {
    Engine* e = E(h);
    size_t fb = e->core().frameBytes();
    jbyte* p = (jbyte*)env->GetPrimitiveArrayCritical(a, nullptr);
    if (!p) return -1;
    size_t n = e->core().writeFrames((const uint8_t*)(p + off), (size_t)len / fb);
    env->ReleasePrimitiveArrayCritical(a, p, JNI_ABORT);
    return (jint)(n * fb);
}

FN(jlong, nPlayed)(JNIEnv*, jclass, jlong h) { return (jlong)E(h)->core().played(); }
FN(jlong, nWritten)(JNIEnv*, jclass, jlong h) { return (jlong)E(h)->core().written(); }
FN(jint, nBuffered)(JNIEnv*, jclass, jlong h) { return (jint)E(h)->core().buffered(); }
FN(jint, nUnderflows)(JNIEnv*, jclass, jlong h) { return (jint)E(h)->core().underflows(); }
FN(jint, nXruns)(JNIEnv*, jclass, jlong h) { return E(h)->xruns(); }
FN(void, nVolume)(JNIEnv*, jclass, jlong h, jfloat v) { E(h)->core().setVolume(v); }

FN(void, nPeq)(JNIEnv* env, jclass, jlong h, jint n, jintArray ty, jfloatArray fr, jfloatArray gn, jfloatArray qq,
               jfloat preLin, jboolean on, jboolean lim, jboolean reset) {
    Engine* e = E(h);
    int cnt = n < 0 ? 0 : (n > 32 ? 32 : n);
    int t[32] = {0}; float f[32] = {0}, g[32] = {0}, q[32] = {0};
    if (cnt > 0) {
        env->GetIntArrayRegion(ty, 0, cnt, t);
        env->GetFloatArrayRegion(fr, 0, cnt, f);
        env->GetFloatArrayRegion(gn, 0, cnt, g);
        env->GetFloatArrayRegion(qq, 0, cnt, q);
    }
    e->core().peq().set(cnt, t, f, g, q, preLin, on, lim, reset, e->core().rate());
}

// ---- 10.0: graphic EQ (10 / 15 / 31 bands), compressor, saturation, dynamic EQ ----
FN(void, nGeq)(JNIEnv* env, jclass, jlong h, jint mode, jfloatArray gains, jfloat preDb, jboolean on) {
    Engine* e = E(h);
    const int cnt = GraphicLayout::count(mode);
    float g[31] = {0};
    jsize len = gains ? env->GetArrayLength(gains) : 0;
    if (len > 0) env->GetFloatArrayRegion(gains, 0, len < cnt ? len : cnt, g);
    int t[32] = {0}; float f[32] = {0}, gg[32] = {0}, q[32] = {0};
    const float* fr = GraphicLayout::freqs(mode);
    int n = 0;
    for (int i = 0; i < cnt; i++) {
        if (g[i] == 0.f) continue;             // flat bands cost nothing
        t[n] = 0; f[n] = fr[i]; gg[n] = g[i]; q[n] = GraphicLayout::q(mode); n++;
    }
    if (n == 0 && preDb != 0.f) { t[0] = 0; f[0] = 1000.f; gg[0] = 0.f; q[0] = 1.f; n = 1; }   // keeps the pre-amp alive
    e->core().geq().set(n, t, f, gg, q, std::pow(10.f, preDb / 20.f), on, false, false, e->core().rate());
}
FN(void, nComp)(JNIEnv*, jclass, jlong h, jboolean on, jfloat thr, jfloat ratio, jfloat knee, jfloat att, jfloat rel, jfloat makeup, jboolean autoMk) {
    CompParams p; p.on = on; p.thrDb = thr; p.ratio = ratio; p.kneeDb = knee; p.attMs = att; p.relMs = rel; p.makeupDb = makeup; p.autoMakeup = autoMk;
    E(h)->core().comp().set(p);
}
FN(void, nSat)(JNIEnv*, jclass, jlong h, jboolean on, jfloat drive, jfloat mix) {
    SatParams p; p.on = on; p.driveDb = drive; p.mix = mix;
    E(h)->core().sat().set(p);
}
// bands: 9 floats per band = on, f, q, thr, ratio, range, att, rel, mode
FN(void, nDynEq)(JNIEnv* env, jclass, jlong h, jboolean on, jint n, jfloatArray bands) {
    DynEqParams p; p.on = on;
    n = n < 0 ? 0 : (n > 4 ? 4 : n);
    float v[36] = {0};
    jsize len = bands ? env->GetArrayLength(bands) : 0;
    if (len > 36) len = 36;
    if (len > 0) env->GetFloatArrayRegion(bands, 0, len, v);
    p.n = (int)std::min<jsize>(n, len / 9);
    for (int i = 0; i < p.n; i++) {
        const float* b = v + 9 * i;
        p.b[i].on = b[0] != 0.f; p.b[i].f = b[1]; p.b[i].q = b[2]; p.b[i].thrDb = b[3]; p.b[i].ratio = b[4];
        p.b[i].rangeDb = b[5]; p.b[i].attMs = b[6]; p.b[i].relMs = b[7]; p.b[i].mode = (int)b[8];
    }
    E(h)->core().dynEq().set(p);
}
// live readings since the last call: {compressor max reduction dB (<=0), dyn-EQ min gain dB, dyn-EQ max gain dB}
FN(jfloatArray, nFxStats)(JNIEnv* env, jclass, jlong h) {
    float v[3] = {E(h)->core().comp().takeMaxReductionDb(), E(h)->core().dynEq().takeMinGainDb(), E(h)->core().dynEq().takeMaxGainDb()};
    jfloatArray a = env->NewFloatArray(3);
    env->SetFloatArrayRegion(a, 0, 3, v);
    return a;
}

FN(jboolean, nViz)(JNIEnv* env, jclass, jlong h, jfloatArray dst) {
    jsize len = env->GetArrayLength(dst);
    if (len <= 0 || len > 16384) return JNI_FALSE;
    float tmp[16384];
    if (!E(h)->core().copyViz(tmp, len)) return JNI_FALSE;
    env->SetFloatArrayRegion(dst, 0, len, tmp);
    return JNI_TRUE;
}

// ---- 9.5: DSP, bit-perfect bypass, spectrum, loudness ----
FN(void, nBitPerfect)(JNIEnv*, jclass, jlong h, jboolean on) { E(h)->core().setBitPerfect(on); }
FN(void, nNormGain)(JNIEnv*, jclass, jlong h, jfloat db) { E(h)->core().setNormGainDb(db); }
FN(void, nLimiter)(JNIEnv*, jclass, jlong h, jboolean on, jfloat ceilDb, jfloat relMs) { E(h)->core().setLimiter(on, ceilDb, relMs); }
FN(void, nStereo)(JNIEnv*, jclass, jlong h, jfloat preDb, jfloat bal, jfloat width, jfloat xfeed, jboolean mono, jboolean swap, jboolean invL, jboolean invR) {
    aura::StereoParams p;
    p.preDb = preDb; p.balance = bal; p.width = width; p.crossfeed = xfeed;
    p.mono = mono; p.swap = swap; p.invL = invL; p.invR = invR;
    E(h)->core().stereo().set(p);
}
// 15.4 Stage: float[9 + 6 * 5] = [on, room, size, damp, spatial, listener x, y, z, yaw] + (x, y, z, gain, on) per source
FN(void, nStage)(JNIEnv* env, jclass, jlong h, jfloatArray arr) {
    float a[aura::StageParams::FLOATS];
    jsize n = env->GetArrayLength(arr);
    if (n < aura::StageParams::FLOATS) return;
    env->GetFloatArrayRegion(arr, 0, aura::StageParams::FLOATS, a);
    E(h)->core().stage().set(aura::StageParams::fromArray(a, aura::StageParams::FLOATS));
}
// 15.6 Reverb: float[13] = [on, mix, preMs, decay, size, damp, lowRt, diff, mod, early, width, lowCut, highCut]
FN(void, nReverb)(JNIEnv* env, jclass, jlong h, jfloatArray arr) {
    float a[aura::ReverbParams::FLOATS];
    if (env->GetArrayLength(arr) < aura::ReverbParams::FLOATS) return;
    env->GetFloatArrayRegion(arr, 0, aura::ReverbParams::FLOATS, a);
    E(h)->core().reverb().set(aura::ReverbParams::fromArray(a, aura::ReverbParams::FLOATS));
}
// 15.6 8D: float[9] = [on, mode, period, radius, elev, amount, spread, dir, bassKeep]
FN(void, nEight)(JNIEnv* env, jclass, jlong h, jfloatArray arr) {
    float a[aura::EightParams::FLOATS];
    if (env->GetArrayLength(arr) < aura::EightParams::FLOATS) return;
    env->GetFloatArrayRegion(arr, 0, aura::EightParams::FLOATS, a);
    E(h)->core().eight().set(aura::EightParams::fromArray(a, aura::EightParams::FLOATS));
}
FN(void, nVizInt)(JNIEnv*, jclass, jlong h, jboolean on) { E(h)->core().setVizInt(on); }
FN(void, nSpecCfg)(JNIEnv*, jclass, jlong h, jint fft, jint bands) { E(h)->core().configureSpectrum(fft, bands); }

// bars / peaks: float[bands] each (bands <= 128). Returns false when no audio has been played yet.
FN(jboolean, nSpectrum)(JNIEnv* env, jclass, jlong h, jfloat dt, jfloatArray bars, jfloatArray peaks) {
    jsize nb = env->GetArrayLength(bars), np = env->GetArrayLength(peaks);
    if (nb < 4 || np < nb || nb > aura::Spectrum::MAXBANDS) return JNI_FALSE;
    Engine* e = E(h);
    if (e->core().spectrumEngine().bands() != nb) e->core().configureSpectrum(e->core().spectrumEngine().fftSize() ? e->core().spectrumEngine().fftSize() : 4096, nb);
    float b[aura::Spectrum::MAXBANDS], p[aura::Spectrum::MAXBANDS];
    if (!e->core().spectrum(dt, b, p)) return JNI_FALSE;
    env->SetFloatArrayRegion(bars, 0, e->core().spectrumEngine().bands(), b);
    env->SetFloatArrayRegion(peaks, 0, e->core().spectrumEngine().bands(), p);
    return JNI_TRUE;
}
// Centre frequency (Hz) of every band of the current spectrum configuration, for axis labels.
FN(jboolean, nSpecAxis)(JNIEnv* env, jclass, jlong h, jfloatArray hz) {
    aura::Spectrum& sp = E(h)->core().spectrumEngine();
    jsize n = env->GetArrayLength(hz);
    if (sp.bands() == 0 || n < sp.bands()) return JNI_FALSE;
    float f[aura::Spectrum::MAXBANDS];
    for (int i = 0; i < sp.bands(); i++) f[i] = sp.bandCenter(i);
    env->SetFloatArrayRegion(hz, 0, sp.bands(), f);
    return JNI_TRUE;
}

// Impulse response (WAV bytes). Returns "ok=1;..." or "ok=0;err=...". Not real-time: call from a worker thread.
FN(jstring, nConvLoad)(JNIEnv* env, jclass, jlong h, jbyteArray wav, jboolean normalize, jfloat gainDb) {
    jsize n = env->GetArrayLength(wav);
    std::vector<uint8_t> buf((size_t)n);
    env->GetByteArrayRegion(wav, 0, n, (jbyte*)buf.data());
    aura::Convolver::Info i = E(h)->core().loadIr(buf.data(), buf.size(), normalize, gainDb);
    char t[256];
    snprintf(t, sizeof t, "ok=%d;err=%s;irrate=%d;irframes=%d;used=%d;parts=%d;gain=%.2f;resampled=%d;truncated=%d;lat=%d;",
             i.ok ? 1 : 0, i.ok ? "" : i.text.c_str(), i.irRate, i.irFrames, i.usedFrames, i.partitions, i.gainDb, i.resampled ? 1 : 0, i.truncated ? 1 : 0, aura::Convolver::BLOCK);
    return env->NewStringUTF(t);
}
FN(void, nConvEnable)(JNIEnv*, jclass, jlong h, jboolean on) { E(h)->core().conv().setEnabled(on); }
FN(void, nConvClear)(JNIEnv*, jclass, jlong h) { E(h)->core().clearIr(); }

// Offline loudness of an interleaved float buffer: {integrated LUFS, short-term LUFS, true peak dBTP, LRA LU}.
FN(jfloatArray, nLoudness)(JNIEnv* env, jclass, jfloatArray pcm, jint frames, jint ch, jint rate) {
    jfloatArray out = env->NewFloatArray(4);
    if (!out || ch < 1 || ch > 2 || frames <= 0 || rate < 8000 || env->GetArrayLength(pcm) < frames * ch) return out;
    std::vector<float> buf((size_t)frames * ch);
    env->GetFloatArrayRegion(pcm, 0, frames * ch, buf.data());
    aura::Loudness m; m.init(rate, ch); m.push(buf.data(), frames);
    float r[4] = {(float)m.integrated(), (float)m.shortTerm(), (float)m.truePeakDb(), (float)m.range()};
    env->SetFloatArrayRegion(out, 0, 4, r);
    return out;
}

// ---- 10.9 Audio Lab ----
static jlongArray labArr(JNIEnv* env, const int64_t* v, int n) {
    jlongArray a = env->NewLongArray(n);
    if (a) { jlong t[32]; for (int i = 0; i < n && i < 32; i++) t[i] = (jlong)v[i]; env->SetLongArrayRegion(a, 0, n, t); }
    return a;
}
FN(jlongArray, nProbe)(JNIEnv* env, jclass, jlong h) { int64_t v[aura::P_COUNT]; E(h)->core().probeSnapshot(v); return labArr(env, v, aura::P_COUNT); }
FN(void, nProbeReset)(JNIEnv*, jclass, jlong h) { E(h)->core().probeReset(); }
FN(void, nProbeEnable)(JNIEnv*, jclass, jlong h, jboolean on) { E(h)->core().setProbeEnabled(on); }
FN(jlongArray, nGuard)(JNIEnv* env, jclass, jlong h) { int64_t v[aura::G_COUNT]; E(h)->core().guardSnapshot(v); return labArr(env, v, aura::G_COUNT); }
FN(void, nGuardConfig)(JNIEnv*, jclass, jlong h, jboolean autoRecover) { E(h)->core().setAutoRecover(autoRecover); }
FN(void, nResetDsp)(JNIEnv*, jclass, jlong h) { E(h)->core().requestDspReset(); }
FN(jlongArray, nTimestamp)(JNIEnv* env, jclass, jlong h) { int64_t v[5]; E(h)->timestamp(v); return labArr(env, v, 5); }
FN(jlongArray, nProbeSelfTest)(JNIEnv* env, jclass) { int64_t v[24] = {0}; aura::labtest::probeSelfTest(v, 24); return labArr(env, v, 24); }
FN(jlongArray, nGuardSelfTest)(JNIEnv* env, jclass) { int64_t v[24] = {0}; aura::labtest::guardSelfTest(v, 24); return labArr(env, v, 24); }

FN(jstring, nInfo)(JNIEnv* env, jclass, jlong h) { return env->NewStringUTF(E(h)->info().c_str()); }
FN(jstring, nErrText)(JNIEnv* env, jclass, jint code) {
    std::string s;
    if (code == Engine::ERR_MISMATCH) s = "stream granted a different rate / channel count / device than requested";
    else if (code == Engine::ERR_NOT_OPEN) s = "stream not open";
    else if (code == Engine::ERR_RAW_RECOVER) s = "raw / DoP stream cannot move to another device";
    else s = oboe::convertToText((oboe::Result)code);
    return env->NewStringUTF(s.c_str());
}
FN(jstring, nVersion)(JNIEnv* env, jclass) { return env->NewStringUTF(oboe::getVersionText()); }
