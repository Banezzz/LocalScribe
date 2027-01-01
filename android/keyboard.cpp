#include <jni.h>
#include <array>
#include <cstring>
#include "../keyboard/engine.h"

// The private KeyboardLexicon client owns one mapping per serial worker.
// The native decoder has no editor, microphone, or network APIs.
extern "C" JNIEXPORT jlong JNICALL
Java_org_localscribe_KeyboardLexicon_mapAsset(JNIEnv*, jclass, jint fd, jlong start, jlong length) {
    return reinterpret_cast<jlong>(ls_keys_open_region(fd, start, length));
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_localscribe_KeyboardLexicon_candidates(JNIEnv* env, jclass, jlong token, jbyteArray input, jint mode) {
    if (!token || !input || mode < 0 || mode > 6) return nullptr;
    auto length = env->GetArrayLength(input);
    const int maxBytes = mode == 6 ? 1024 : mode == 4 ? 4 : mode == 3 ? 256 : 64;
    if (length < (mode == 5 ? 3 : 1) || length > maxBytes) return nullptr;
    std::array<char,1025> key{};
    env->GetByteArrayRegion(input, 0, length, reinterpret_cast<jbyte*>(key.data()));
    if (env->ExceptionCheck() || std::memchr(key.data(), 0, length)) return nullptr;
    auto text = ls_keys_lookup(reinterpret_cast<void*>(token), key.data(), mode, 96);
    if (!text) return nullptr;
    const auto n = static_cast<jsize>(std::strlen(text));
    auto result = env->NewByteArray(n);
    if (result && n) env->SetByteArrayRegion(result, 0, n, reinterpret_cast<const jbyte*>(text));
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_org_localscribe_KeyboardLexicon_release(JNIEnv*, jclass, jlong token) {
    ls_keys_close(reinterpret_cast<void*>(token));
}
