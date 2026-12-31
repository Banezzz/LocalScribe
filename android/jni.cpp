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

extern "C" JNIEXPORT jlong JNICALL
Java_org_localscribe_AudioStream_open(JNIEnv* env, jclass, jbyteArray cache, jbyteArray model,
        jbyteArray verifier, jbyteArray language, jint mode, jbyteArray dictionary) {
    if (ls_cache_directory(bytes(env, cache).c_str()) != LS_OK) return 0;
    void* state = nullptr;
    auto preview = bytes(env, model);
    auto lang = bytes(env, language);
    auto terms = bytes(env, dictionary);
    // null selects the classic recognizer. An empty verifier means X-ASR only.
    int status = verifier
        ? ls_stream_open_dual(preview.c_str(), bytes(env, verifier).c_str(), lang.c_str(),
                              mode, terms.c_str(), &state)
        : ls_stream_open(preview.c_str(), lang.c_str(), mode, terms.c_str(), &state);
    return status == LS_OK ? reinterpret_cast<jlong>(state) : 0;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_localscribe_AudioStream_feed(JNIEnv* env, jclass, jlong state, jfloatArray pcm,
                                     jint count, jboolean finalFrame) {
    if (!state || count < 0 || count > 480000 || count > env->GetArrayLength(pcm))
        return response(env, LS_INVALID, nullptr);
    auto* samples = count ? env->GetFloatArrayElements(pcm, nullptr) : nullptr;
    if (count && !samples) return nullptr;
    char* result = nullptr;
    int status = ls_stream_feed(reinterpret_cast<void*>(state), samples, count, finalFrame, &result);
    if (samples) env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    return response(env, status, result);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_localscribe_AudioStream_review(JNIEnv* env, jclass, jlong state) {
    char* original = nullptr;
    int flags = ls_stream_review(reinterpret_cast<void*>(state), &original);
    // All seven result bits fit in the status byte. Unknown flags must fail closed.
    if (flags < 0 || flags > 127) flags = LS_REFINEMENT_FAILED;
    return response(env, flags, original);
}

extern "C" JNIEXPORT void JNICALL
Java_org_localscribe_AudioStream_close(JNIEnv*, jclass, jlong state) {
    ls_stream_close(reinterpret_cast<void*>(state));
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

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_localscribe_Session_correction(JNIEnv* env, jclass, jbyteArray before, jbyteArray after) {
    char* result = nullptr;
    int status = ls_correction(bytes(env, before).c_str(), bytes(env, after).c_str(), &result);
    return response(env, status, result);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_localscribe_Session_style(JNIEnv* env, jclass, jbyteArray prompt, jbyteArray preference) {
    char* result = nullptr;
    int status = ls_style(bytes(env, prompt).c_str(), bytes(env, preference).c_str(), &result);
    return response(env, status, result);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_localscribe_Connections_seal(JNIEnv* env, jclass, jbyteArray password,
                                     jbyteArray terms, jbyteArray style) {
    char* result = nullptr;
    auto secret = bytes(env, password);
    int status = ls_seal(secret.c_str(), bytes(env, terms).c_str(), bytes(env, style).c_str(), &result);
    for (volatile char& c : secret) c = 0;
    return response(env, status, result);
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_org_localscribe_Connections_unseal(JNIEnv* env, jclass, jbyteArray password, jbyteArray payload) {
    char* terms = nullptr;
    char* style = nullptr;
    auto secret = bytes(env, password);
    int status = ls_unseal(secret.c_str(), bytes(env, payload).c_str(), &terms, &style);
    for (volatile char& c : secret) c = 0;
    if (status != LS_OK) {
        if (terms) ls_free(terms);
        if (style) ls_free(style);
        return nullptr;
    }
    jobjectArray output = env->NewObjectArray(2, env->FindClass("[B"), nullptr);
    if (output) {
        env->SetObjectArrayElement(output, 0, response(env, status, terms));
        env->SetObjectArrayElement(output, 1, response(env, status, style));
    } else {
        if (terms) ls_free(terms);
        if (style) ls_free(style);
    }
    return output;
}

extern "C" JNIEXPORT jint JNICALL
Java_org_localscribe_Session_packageKind(JNIEnv* env, jclass, jbyteArray path) {
    return ls_package_kind(bytes(env, path).c_str(), 1);
}
