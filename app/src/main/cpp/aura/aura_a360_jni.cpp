// JNI bridge for AMP360 (see aura_amp360.h). Decode thread only.
#include <jni.h>
#include <vector>
#include "aura_amp360.h"
#include "aura_sofa.h"
#define FN(ret, name) extern "C" __attribute__((visibility("default"))) JNIEXPORT ret JNICALL Java_com_aura_player_Nat_##name
using aura::a360::Renderer;

struct A360 { Renderer r; int ch; int rate; std::vector<float> in, out; };
static A360* A(jlong h) { return reinterpret_cast<A360*>(h); }

FN(jlong, nA360New)(JNIEnv*, jclass, jint rate, jint ch, jint mask) {
    if (rate < 8000 || rate > 768000 || ch < 1 || ch > 128) return 0;
    A360* a = new A360();
    a->ch = ch;
    a->rate = rate;
    a->r.init(rate, ch, (uint32_t)mask);
    return reinterpret_cast<jlong>(a);
}
FN(void, nA360Free)(JNIEnv*, jclass, jlong h) { delete A(h); }
FN(void, nA360Reset)(JNIEnv*, jclass, jlong h) { if (h) A(h)->r.reset(); }
FN(void, nA360Params)(JNIEnv*, jclass, jlong h, jfloat immersion, jfloat room, jfloat bassDb) {
    if (!h) return;
    aura::a360::Params p; p.immersion = immersion; p.room = room; p.bassDb = bassDb;
    A(h)->r.setParams(p);
}
// float[ch * 6] = x, y, z, gain, size, lfe
FN(void, nA360Sources)(JNIEnv* env, jclass, jlong h, jfloatArray arr) {
    if (!h) return;
    const int ch = A(h)->ch;
    if (env->GetArrayLength(arr) < ch * 6) return;
    std::vector<float> v((size_t)ch * 6);
    env->GetFloatArrayRegion(arr, 0, ch * 6, v.data());
    for (int c = 0; c < ch; c++) {
        aura::a360::Source s;
        s.x = v[c * 6]; s.y = v[c * 6 + 1]; s.z = v[c * 6 + 2]; s.gain = v[c * 6 + 3]; s.size = v[c * 6 + 4]; s.lfe = v[c * 6 + 5] > 0.5f;
        A(h)->r.setSource(c, s);
    }
}
FN(void, nA360Process)(JNIEnv* env, jclass, jlong h, jfloatArray in, jfloatArray out, jint frames) {
    if (!h || frames <= 0) return;
    A360* a = A(h);
    if (env->GetArrayLength(in) < (jsize)frames * a->ch || env->GetArrayLength(out) < frames * 2) return;
    a->in.resize((size_t)frames * a->ch);
    a->out.resize((size_t)frames * 2);
    env->GetFloatArrayRegion(in, 0, frames * a->ch, a->in.data());
    a->r.process(a->in.data(), a->out.data(), frames);
    env->SetFloatArrayRegion(out, 0, frames * 2, a->out.data());
}
FN(jboolean, nA360Sofa)(JNIEnv* env, jclass, jlong h, jstring path) {
    if (!h || !path) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(path, nullptr);
    if (!p) return JNI_FALSE;
    const bool ok = aura::a360::loadSofa(A(h)->r, p, A(h)->rate);
    env->ReleaseStringUTFChars(path, p);
    return ok ? JNI_TRUE : JNI_FALSE;
}
FN(void, nA360Space)(JNIEnv*, jclass, jlong h, jint distance, jfloat reverb, jfloat size, jfloat absorption, jfloat yaw) {
    if (!h) return;
    aura::a360::Space s; s.distance = distance; s.reverb = reverb; s.size = size; s.absorption = absorption;
    A(h)->r.setSpace(s);
    A(h)->r.setYaw(yaw);
}
FN(void, nA360Levels)(JNIEnv* env, jclass, jlong h, jfloatArray out) {
    if (!h || env->GetArrayLength(out) < 12) return;
    float v[12];
    A(h)->r.levels(v);
    env->SetFloatArrayRegion(out, 0, 12, v);
}
