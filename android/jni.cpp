#include "localscribe.h"
#include <jni.h>
#include <cstring>
#include <string>

namespace {
// JNI's modified UTF-8 would corrupt supplementary-plane characters.
// Exchange UTF-8 bytes directly and return [status, ...text].
std::string bytes(JNIEnv* env, jbyteArray array) {
    std::string value(env->GetArrayLength(array), '\0');
    env->GetByteArrayRegion(array, 0, static_cast<jsize>(value.size()),
                            reinterpret_cast<jbyte*>(value.data()));
    return value;
}

jbyteArray response(JNIEnv* env, int code, char* result) {
    const auto size = result ? static_cast<jsize>(std::strlen(result)) : 0;
    jbyteArray answer = env->NewByteArray(size + 1);
    if (answer) {
        const auto status = static_cast<jbyte>(code);
        env->SetByteArrayRegion(answer, 0, 1, &status);
        if (size) env->SetByteArrayRegion(answer, 1, size, reinterpret_cast<jbyte*>(result));
    }
    if (result) ls_free(result);
    return answer;
}
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_localscribe_Session_transcribe(JNIEnv* env, jclass, jbyteArray model,
        jfloatArray pcm, jint count, jbyteArray language, jint mode, jbyteArray dictionary) {
    if (count < 1 || count > env->GetArrayLength(pcm)) return response(env, 1, nullptr);
    auto path = bytes(env, model);
    auto lang = bytes(env, language);
    auto terms = bytes(env, dictionary);
    auto* samples = env->GetFloatArrayElements(pcm, nullptr);
    if (!samples) return nullptr;
    char* result = nullptr;
    int status = ls_transcribe(path.c_str(), samples, count, lang.c_str(), mode, terms.c_str(), &result);
    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    return response(env, status, result);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_localscribe_Session_rewrite(JNIEnv* env, jclass, jbyteArray model, jbyteArray text,
                                    jbyteArray instruction) {
    char* result = nullptr;
    int status = ls_rewrite(bytes(env, model).c_str(), bytes(env, text).c_str(),
                            bytes(env, instruction).c_str(), &result);
    return response(env, status, result);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_localscribe_Session_instruction(JNIEnv* env, jclass, jint preset, jbyteArray custom) {
    char* result = nullptr;
    int status = ls_instruction(preset, bytes(env, custom).c_str(), &result);
    return response(env, status, result);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_localscribe_Session_simplify(JNIEnv* env, jclass, jbyteArray text) {
    char* result = nullptr;
    int status = ls_simplify(bytes(env, text).c_str(), &result);
    return response(env, status, result);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_localscribe_Session_snippet(JNIEnv* env, jclass, jbyteArray dictionary, jbyteArray text) {
    char* result = nullptr;
    int status = ls_snippet(bytes(env, dictionary).c_str(), bytes(env, text).c_str(), &result);
    // Only the explicit no-match sentinel may continue to a network editor.
    if (status == LS_OK && result && !*result) status = LS_INVALID;
    return response(env, status, result);
}

extern "C" JNIEXPORT jint JNICALL
Java_org_localscribe_Session_review(JNIEnv* env, jclass, jbyteArray source, jbyteArray candidate) {
    return ls_review(bytes(env, source).c_str(), bytes(env, candidate).c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_org_localscribe_Session_warm(JNIEnv*, jclass, jboolean enabled) {
    ls_set_warm(enabled ? 1 : 0);
}

extern "C" JNIEXPORT void JNICALL
Java_org_localscribe_Session_unload(JNIEnv*, jclass) {
    ls_unload();
}
