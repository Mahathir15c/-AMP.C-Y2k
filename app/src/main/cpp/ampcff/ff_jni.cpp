#include <jni.h>
#include <vector>
#include "ff_decoder.h"
#define FN(ret, name) extern "C" __attribute__((visibility("default"))) JNIEXPORT ret JNICALL Java_com_aura_player_FfDec_##name
struct H { ampcff::Decoder d; std::vector<float> tmp; };
static H* P(jlong h) { return reinterpret_cast<H*>(h); }

// info: long[5] = rate, channels, mask, atmos, durationMs. Returns 0 if the file cannot be decoded.
FN(jlong, nOpen)(JNIEnv* env, jclass, jint fd, jlongArray info) {
    H* h = new H();
    if (!h->d.open(nullptr, fd) || env->GetArrayLength(info) < 5) { delete h; return 0; }
    const jlong v[5] = {h->d.rate, h->d.channels, (jlong)h->d.mask, h->d.atmos ? 1 : 0, h->d.durationMs};
    env->SetLongArrayRegion(info, 0, 5, v);
    return reinterpret_cast<jlong>(h);
}
FN(jint, nRead)(JNIEnv* env, jclass, jlong h, jfloatArray out, jint frames) {
    H* p = P(h);
    if (!p || frames <= 0 || env->GetArrayLength(out) < (jsize)frames * p->d.channels) return 0;
    p->tmp.resize((size_t)frames * p->d.channels);
    const int n = p->d.read(p->tmp.data(), frames);
    if (n > 0) env->SetFloatArrayRegion(out, 0, n * p->d.channels, p->tmp.data());
    return n;
}
FN(jboolean, nSeek)(JNIEnv*, jclass, jlong h, jlong ms) { return h && P(h)->d.seek(ms) ? JNI_TRUE : JNI_FALSE; }
FN(void, nClose)(JNIEnv*, jclass, jlong h) { delete P(h); }

// Demux only: info = long[2] {rate, durationMs}
FN(jlong, nOpenDemux)(JNIEnv* env, jclass, jint fd, jlongArray info) {
    H* h = new H();
    if (!h->d.openDemux(nullptr, fd) || env->GetArrayLength(info) < 2) { delete h; return 0; }
    const jlong v[2] = {h->d.rate, h->d.durationMs};
    env->SetLongArrayRegion(info, 0, 2, v);
    return reinterpret_cast<jlong>(h);
}
FN(jint, nPacket)(JNIEnv* env, jclass, jlong h, jbyteArray out) {
    H* p = P(h);
    if (!p) return 0;
    const jsize cap = env->GetArrayLength(out);
    std::vector<uint8_t> tmp((size_t)cap);
    const int n = p->d.readPacket(tmp.data(), cap);
    if (n > 0) env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte*>(tmp.data()));
    return n;
}
FN(jboolean, nSeekDemux)(JNIEnv*, jclass, jlong h, jlong ms) { return h && P(h)->d.seekDemux(ms) ? JNI_TRUE : JNI_FALSE; }
