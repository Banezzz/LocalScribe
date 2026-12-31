#include "dual.h"
#include "whisper.h"
#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <memory>
#include "weights.h"
#if defined(__APPLE__)
#include <TargetConditionals.h>
#endif
#include <stdexcept>
#include <thread>

#ifdef LS_METAL
extern "C" int ls_metal_available(void);
#endif

namespace ls {
std::mutex &engineLock() {
    static std::mutex guard;
    return guard;
}
static Weights<whisper_context, whisper_free> model;
#if defined(__ANDROID__) || (defined(__APPLE__) && TARGET_OS_IPHONE)
static bool warm = false;
#else
static bool warm = true;
#endif
bool keepWarm() { return warm; }
void dropClassic() { model.clear(); dropOnnx(); }
void dropSpeech() { dropClassic(); dropDual(); }
#if defined(LS_GPU) && defined(__APPLE__) && !TARGET_OS_IPHONE
static bool gpu = true;
#else
static bool gpu = false;
#endif
bool accelerated() {
#ifdef LS_METAL
    static const bool available = ls_metal_available();
    return gpu && available;
#else
    return gpu;
#endif
}

// ggml initializes its GPU registry lazily. Register shutdown only AFTER a
// GPU-backed model has been created so the weights die before the registry.
void releaseBeforeBackendShutdown() {
    if (!accelerated()) return;
    static const int registered = std::atexit(ls_unload);
    (void)registered;
}

int output(const std::string &value, char **result) {
    if (value.empty()) return LS_SILENT;
    *result = static_cast<char *>(std::malloc(value.size() + 1));
    if (!*result) return LS_INFERENCE;
    std::memcpy(*result, value.c_str(), value.size() + 1);
    return LS_OK;
}

static int load(const char *file, const char *language = "auto") {
    if (!file || !*file) return LS_INVALID;
    dropDual();
    int kind = engineKind(file);
    if (kind < 0) { dropSpeech(); return LS_MODEL; }
    if (kind > 0) {
        model.clear();
        return prepareOnnx(file, kind, language);
    }
    dropOnnx();
    auto *weights = model.acquire(file, [](const char *name) {
        whisper_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
        auto options = whisper_context_default_params();
        options.use_gpu = accelerated();
        return whisper_init_from_file_with_params_no_state(name, options);
    });
    if (!weights) return LS_MODEL;
    releaseBeforeBackendShutdown();
    return LS_OK;
}
}

extern "C" int ls_prepare(const char *file) try {
    std::lock_guard<std::mutex> guard(ls::engineLock());
    return ls::load(file);
} catch (...) { return LS_MODEL; }

extern "C" void ls_free(char *result) { std::free(result); }

extern "C" void ls_unload() {
    std::lock_guard<std::mutex> guard(ls::engineLock());
    ls::dropSpeech();
    ls::dropWriter();
}

extern "C" void ls_set_warm(int enabled) {
    std::lock_guard<std::mutex> guard(ls::engineLock());
    ls::warm = enabled != 0;
    if (!ls::warm) {
        ls::dropSpeech();
        ls::dropWriter();
    }
}

extern "C" void ls_set_acceleration(int enabled) {
#ifdef LS_GPU
    std::lock_guard<std::mutex> guard(ls::engineLock());
    if (ls::gpu != (enabled != 0)) {
        ls::dropSpeech();
        ls::dropWriter();
        ls::gpu = enabled != 0;
    }
#else
    (void)enabled;
#endif
}

extern "C" int ls_transcribe(const char *file, const float *audio, int n,
                              const char *language, int mode, const char *dictionary, char **result) try {
    if (!result) return LS_INVALID;
    *result = nullptr;
    if (!audio || !language || !*language || n <= 0 || n > 16000 * 120 ||
        mode < LS_VERBATIM || mode > LS_ENGLISH) return LS_INVALID;

    // Reject digital silence and invalid buffers before doing any model work.
    double energy = 0;
    for (int i = 0; i < n; ++i) {
        if (!std::isfinite(audio[i]) || std::abs(audio[i]) > 1.01f) return LS_INVALID;
        energy += audio[i]*audio[i];
    }
    if (n < 3200 || energy/n < 1e-8) return LS_SILENT;
    ls::Dictionary words(dictionary ? dictionary : "");
    std::lock_guard<std::mutex> guard(ls::engineLock());
    if (int status = ls::load(file, language)) return status;

    auto *model = ls::model.get();
    if (!model) return ls::recognizeOnnx(audio, n, mode, words, result);
    const bool automatic = std::strcmp(language, "auto") == 0;
    if (!automatic && whisper_lang_id(language) < 0) return LS_LANGUAGE;
    if (!whisper_is_multilingual(model)) {
        if (mode == LS_ENGLISH || (!automatic && std::strcmp(language,"en") != 0)) return LS_LANGUAGE;
        language = "en";
    }

    // Only weights survive a call. Never carry audio, decoder state or prompts to the next request.
    std::unique_ptr<whisper_state, decltype(&whisper_free_state)> state(whisper_init_state(model), whisper_free_state);
    if (!state) return LS_INFERENCE;
    auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.language = language;
    params.n_threads = static_cast<int>(std::clamp(std::thread::hardware_concurrency(), 1u, 4u));
    params.translate = (mode == LS_ENGLISH);
    params.no_context = true;
    params.no_timestamps = true;
    params.print_progress = params.print_special = params.print_realtime = params.print_timestamps = false;
    params.temperature_inc = 0;
    params.greedy.best_of = 1;
    params.suppress_nst = true;
    if (mode != LS_VERBATIM && !words.prompt.empty()) params.initial_prompt = words.prompt.c_str();
    if (whisper_full_with_state(model, state.get(), params, audio, n)) return LS_INFERENCE;
    std::string raw;
    for (int i = 0; i < whisper_full_n_segments_from_state(state.get()); ++i) {
        if (auto *segment = whisper_full_get_segment_text_from_state(state.get(),i)) raw += segment;
    }
    return ls::output(ls::edit(raw, mode, words), result);
} catch (const std::invalid_argument &) { return LS_INVALID; }
  catch (...) { return LS_INFERENCE; }
