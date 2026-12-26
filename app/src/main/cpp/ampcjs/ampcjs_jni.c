/*
 * AMP.C 14: JNI bridge to QuickJS-ng (MIT, vendored in ../quickjs). One Ext = one isolated JS runtime + context.
 * The context has the ECMAScript built-ins only: no file system, no os, no std module, no network. The only way out is
 * the single host function __host(name, data), which JsEngine.host() in Java answers after its permission checks.
 * Limits per runtime: memory (JS_SetMemoryLimit), stack, and a wall-clock deadline checked by the interrupt handler.
 */
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "quickjs.h"

typedef struct {
    JSRuntime *rt;
    JSContext *ctx;
    JNIEnv *env;
    jobject host;
    jmethodID host_mid;
    int64_t deadline;
    int interrupted;
} Ext;

static int64_t now_ms(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (int64_t) t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

static int interrupt_cb(JSContext *c, void *opaque) {
    Ext *x = (Ext *) opaque;
    (void) c;
    if (x->deadline && now_ms() > x->deadline) {
        x->interrupted = 1;
        return 1;
    }
    return 0;
}

static void throw_java(JNIEnv *env, const char *msg) {
    jclass c = (*env)->FindClass(env, "com/aura/player/JsEngine$JsException");
    if (c) {
        (*env)->ThrowNew(env, c, msg);
    }
}

/* __host(name, data) -> string. Both arguments are converted to UTF-16 so no encoding is lost on the way to Java. */
static JSValue js_host(JSContext *ctx, JSValueConst this_val, int argc, JSValueConst *argv) {
    Ext *x = (Ext *) JS_GetContextOpaque(ctx);
    size_t ln = 0, ld = 0;
    const uint16_t *n, *d;
    jstring jn, jd, jr;
    JSValue out;
    (void) this_val;
    if (!x || !x->host || argc < 2) {
        return JS_ThrowTypeError(ctx, "__host(name, data) is not available");
    }
    n = JS_ToCStringLenUTF16(ctx, &ln, argv[0]);
    if (!n) {
        return JS_EXCEPTION;
    }
    d = JS_ToCStringLenUTF16(ctx, &ld, argv[1]);
    if (!d) {
        JS_FreeCStringUTF16(ctx, n);
        return JS_EXCEPTION;
    }
    JNIEnv *env = x->env;
    jn = (*env)->NewString(env, (const jchar *) n, (jsize) ln);
    jd = (*env)->NewString(env, (const jchar *) d, (jsize) ld);
    JS_FreeCStringUTF16(ctx, n);
    JS_FreeCStringUTF16(ctx, d);
    if (!jn || !jd) {
        (*env)->ExceptionClear(env);
        return JS_ThrowOutOfMemory(ctx);
    }
    jr = (jstring) (*env)->CallObjectMethod(env, x->host, x->host_mid, jn, jd);
    (*env)->DeleteLocalRef(env, jn);
    (*env)->DeleteLocalRef(env, jd);
    if ((*env)->ExceptionCheck(env)) {
        jthrowable ex = (*env)->ExceptionOccurred(env);
        char buf[600] = "host error";
        (*env)->ExceptionClear(env);
        if (ex) {
            jclass tc = (*env)->FindClass(env, "java/lang/Throwable");
            jmethodID gm = (*env)->GetMethodID(env, tc, "getMessage", "()Ljava/lang/String;");
            jstring m = (jstring) (*env)->CallObjectMethod(env, ex, gm);
            if ((*env)->ExceptionCheck(env)) {
                (*env)->ExceptionClear(env);
            } else if (m) {
                const char *u = (*env)->GetStringUTFChars(env, m, NULL);
                if (u) {
                    strncpy(buf, u, sizeof(buf) - 1);
                    buf[sizeof(buf) - 1] = 0;
                    (*env)->ReleaseStringUTFChars(env, m, u);
                }
                (*env)->DeleteLocalRef(env, m);
            }
            (*env)->DeleteLocalRef(env, ex);
        }
        return JS_ThrowInternalError(ctx, "%s", buf);
    }
    if (!jr) {
        return JS_UNDEFINED;
    }
    {
        jsize n2 = (*env)->GetStringLength(env, jr);
        const jchar *c = (*env)->GetStringChars(env, jr, NULL);
        out = c ? JS_NewStringUTF16(ctx, (const uint16_t *) c, (size_t) n2) : JS_ThrowOutOfMemory(ctx);
        if (c) {
            (*env)->ReleaseStringChars(env, jr, c);
        }
    }
    (*env)->DeleteLocalRef(env, jr);
    return out;
}

JNIEXPORT jlong JNICALL Java_com_aura_player_JsEngine_nCreate(JNIEnv *env, jclass cls, jlong memLimit, jlong stack) {
    Ext *x = (Ext *) calloc(1, sizeof(Ext));
    JSValue g, f;
    (void) cls;
    (void) env;
    if (!x) {
        return 0;
    }
    x->rt = JS_NewRuntime();
    if (!x->rt) {
        free(x);
        return 0;
    }
    JS_SetMemoryLimit(x->rt, (size_t) memLimit);
    JS_SetMaxStackSize(x->rt, (size_t) stack);
    JS_SetInterruptHandler(x->rt, interrupt_cb, x);
    x->ctx = JS_NewContext(x->rt);
    if (!x->ctx) {
        JS_FreeRuntime(x->rt);
        free(x);
        return 0;
    }
    JS_SetContextOpaque(x->ctx, x);
    g = JS_GetGlobalObject(x->ctx);
    f = JS_NewCFunction(x->ctx, js_host, "__host", 2);
    JS_SetPropertyStr(x->ctx, g, "__host", f);
    JS_FreeValue(x->ctx, g);
    return (jlong) (intptr_t) x;
}

JNIEXPORT void JNICALL Java_com_aura_player_JsEngine_nDestroy(JNIEnv *env, jclass cls, jlong h) {
    Ext *x = (Ext *) (intptr_t) h;
    (void) env;
    (void) cls;
    if (x) {
        JS_FreeContext(x->ctx);
        JS_FreeRuntime(x->rt);
        free(x);
    }
}

/* Message of the pending exception, "Name: message", or "TIMEOUT: ..." when the deadline stopped the script. */
static void fail(JNIEnv *env, Ext *x, JSValue exc) {
    JSContext *ctx = x->ctx;
    char buf[1200];
    const char *s;
    if (x->interrupted) {
        throw_java(env, "TIMEOUT: the extension ran for too long and was stopped");
        JS_FreeValue(ctx, exc);
        return;
    }
    s = JS_ToCString(ctx, exc);
    snprintf(buf, sizeof(buf), "%s", s ? s : "script error");
    if (s) {
        JS_FreeCString(ctx, s);
    }
    JS_FreeValue(ctx, exc);
    throw_java(env, buf);
}

JNIEXPORT jstring JNICALL Java_com_aura_player_JsEngine_nRun(JNIEnv *env, jclass cls, jlong h, jstring jsrc, jstring jname,
                                                             jlong timeoutMs, jobject host) {
    Ext *x = (Ext *) (intptr_t) h;
    JSContext *ctx;
    JSValue v, res;
    const char *src, *name;
    jclass hc;
    jstring ret = NULL;
    int guard = 0;
    (void) cls;
    if (!x) {
        throw_java(env, "the extension runtime is closed");
        return NULL;
    }
    ctx = x->ctx;
    hc = (*env)->GetObjectClass(env, host);
    x->host_mid = (*env)->GetMethodID(env, hc, "host", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
    if (!x->host_mid) {
        return NULL;
    }
    x->env = env;
    x->host = host;
    x->interrupted = 0;
    x->deadline = timeoutMs > 0 ? now_ms() + timeoutMs : 0;
    JS_UpdateStackTop(x->rt);
    src = (*env)->GetStringUTFChars(env, jsrc, NULL);
    name = (*env)->GetStringUTFChars(env, jname, NULL);
    v = JS_Eval(ctx, src, strlen(src), name, JS_EVAL_TYPE_GLOBAL);
    (*env)->ReleaseStringUTFChars(env, jsrc, src);
    (*env)->ReleaseStringUTFChars(env, jname, name);
    if (JS_IsException(v)) {
        fail(env, x, JS_GetException(ctx));
        goto done;
    }
    for (;;) {
        JSContext *jc;
        int r;
        while ((r = JS_ExecutePendingJob(x->rt, &jc)) > 0) {
        }
        if (r < 0) {
            fail(env, x, JS_GetException(jc));
            JS_FreeValue(ctx, v);
            goto done;
        }
        if (!JS_IsPromise(v)) {
            res = v;
            break;
        }
        {
            JSPromiseStateEnum st = JS_PromiseState(ctx, v);
            if (st == JS_PROMISE_FULFILLED) {
                res = JS_PromiseResult(ctx, v);
                JS_FreeValue(ctx, v);
                break;
            }
            if (st == JS_PROMISE_REJECTED) {
                JSValue e = JS_PromiseResult(ctx, v);
                JS_FreeValue(ctx, v);
                fail(env, x, e);
                goto done;
            }
        }
        /* pending: run the next timer from the JS prelude; when there is none the promise can never settle */
        {
            JSValue g = JS_GetGlobalObject(ctx), p = JS_GetPropertyStr(ctx, g, "__pump"), pr;
            int ran = 0;
            JS_FreeValue(ctx, g);
            if (JS_IsFunction(ctx, p)) {
                pr = JS_Call(ctx, p, JS_UNDEFINED, 0, NULL);
                if (JS_IsException(pr)) {
                    JS_FreeValue(ctx, p);
                    JS_FreeValue(ctx, v);
                    fail(env, x, JS_GetException(ctx));
                    goto done;
                }
                ran = JS_ToBool(ctx, pr);
                JS_FreeValue(ctx, pr);
            }
            JS_FreeValue(ctx, p);
            if (!ran && !JS_IsJobPending(x->rt)) {
                JS_FreeValue(ctx, v);
                throw_java(env, "the extension never finished (a promise stayed pending)");
                goto done;
            }
        }
        if (++guard > 100000) {
            JS_FreeValue(ctx, v);
            throw_java(env, "TIMEOUT: too many timer rounds");
            goto done;
        }
    }
    {
        size_t n = 0;
        const uint16_t *u = JS_ToCStringLenUTF16(ctx, &n, res);
        if (u) {
            ret = (*env)->NewString(env, (const jchar *) u, (jsize) n);
            JS_FreeCStringUTF16(ctx, u);
        } else {
            fail(env, x, JS_GetException(ctx));
        }
        JS_FreeValue(ctx, res);
    }
done:
    x->host = NULL;
    x->env = NULL;
    return ret;
}
