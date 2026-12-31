#include "dual.h"
#include <stdexcept>
#include <algorithm>
#include <cmath>
#include <memory>

namespace {
constexpr int rate = 16000, maximum = 30 * 60 * rate;
constexpr int previewInterval = rate * 3 / 2;
constexpr int lookback = 12 * rate, hardBoundary = 22 * rate;

// Prefer a pause. For continuous speech take the quietest 200 ms near the
// end of a bounded window. The suffix stays in pending and is never replayed
// as part of a committed segment.
size_t boundary(const std::vector<float> &samples) {
    constexpr size_t step = rate / 20;
    const auto end = std::min(samples.size(), size_t(hardBoundary));
    if (end < lookback + 4 * step) return 0;
    double energy = 0, best = 2;
    size_t selected = 0;
    for (size_t j = lookback; j < end; ++j) {
        energy += double(samples[j]) * samples[j];
        if (j >= lookback + 4 * step) {
            double previous = samples[j-4*step];
            energy -= previous * previous;
        }
        if ((j+1) % step || j+1 < lookback+4*step) continue;
        double mean = energy / (4*step);
        if (mean <= best) { best = mean; selected = j+1 - 2*step; }
    }
    return best < 0.000004 || end == hardBoundary ? selected : 0;
}

void append(std::string &text, const std::string &tail, int mode) {
    if (tail.empty()) return;
    if (!text.empty()) {
        auto a = static_cast<unsigned char>(text.back());
        auto b = static_cast<unsigned char>(tail.front());
        if (mode == LS_LIST) text += '\n';
        else if (a < 128 && b < 128) text += ' ';
    }
    text += tail;
}

struct Recording {
    std::unique_ptr<ls::Dual> dual;
    std::string model, language, dictionary;
    int mode;
    int received = 0;
    bool ended = false;
    size_t previewed = 0;
    std::vector<float> pending;
    std::string committed, provisional;

    Recording(const char *file, const char *lang, int formatting, const char *terms)
        : model(file), language(lang), dictionary(terms ? terms : ""), mode(formatting) {}

    int decode(size_t count, std::string &text) {
        if (count == previewed && count != 0) { text = provisional; return LS_OK; }
        char *p = nullptr;
        int code = ls_transcribe(model.c_str(), pending.data(), static_cast<int>(count),
                                 language.c_str(), mode, dictionary.c_str(), &p);
        std::unique_ptr<char, decltype(&ls_free)> result(p, ls_free);
        if (code != LS_OK && code != LS_SILENT) return code;
        text = p ? p : "";
        return LS_OK;
    }

    int feed(const float *pcm, int n, bool finish, char **result) {
        if (dual) return dual->feed(pcm, n, finish, result);
        if (ended || n < 0 || n > 30*rate || n > maximum-received || (n && !pcm)) return LS_INVALID;
        for (int i = 0; i < n; ++i) {
            if (!std::isfinite(pcm[i]) || std::abs(pcm[i]) > 1.01f) return LS_INVALID;
        }
        received += n;
        ended = finish;
        if (n) pending.insert(pending.end(), pcm, pcm+n);
        if (!finish && pending.size() < previewed + previewInterval) return LS_OK;

        while (auto end = boundary(pending)) {
            std::string text;
            int code = decode(end, text);
            if (code) return code;
            append(committed, text, mode);
            pending.erase(pending.begin(), pending.begin()+end);
            previewed = 0;
            provisional.clear();
        }
        if (!pending.empty()) {
            int code = decode(pending.size(), provisional);
            if (code) return code;
            previewed = pending.size();
        }
        std::string current = committed;
        append(current, provisional, mode);
        if (current.empty() && !finish) return LS_OK;
        return ls::output(current, result);
    }
};
}

extern "C" int ls_stream_open(const char *model, const char *language, int mode,
                               const char *dictionary, void **state) try {
    if (!state) return LS_INVALID;
    *state = nullptr;
    if (!model || !*model || !language || !*language || mode < LS_VERBATIM || mode > LS_ENGLISH)
        return LS_INVALID;
    *state = new Recording(model, language, mode, dictionary);
    return LS_OK;
} catch (...) { return LS_INFERENCE; }

extern "C" int ls_stream_open_dual(const char *file, const char *verifier, const char *language,
                                    int mode, const char *dictionary, void **state) try {
    if (!state) return LS_INVALID;
    *state = nullptr;
    if (!file || !*file || !language || !*language || mode < LS_VERBATIM || mode > LS_ENGLISH)
        return LS_INVALID;
    auto stream = std::make_unique<Recording>(file, language, mode, dictionary);
    int status = ls::startDual(file, verifier, language, mode, dictionary, stream->dual);
    if (status != LS_OK) return status;
    *state = stream.release();
    return LS_OK;
} catch (const std::invalid_argument &) { return LS_INVALID; }
  catch (...) { return LS_MODEL; }

extern "C" int ls_stream_review(void *state, char **original) try {
    if (!original) return LS_EMPTY;
    *original = nullptr;
    if (!state) return LS_EMPTY;
    const auto &dual = static_cast<Recording *>(state)->dual;
    return dual ? dual->review(original) : 0;
} catch (...) { return LS_REFINEMENT_FAILED; }

extern "C" int ls_stream_feed(void *state, const float *pcm, int n, int final, char **result) try {
    if (!result) return LS_INVALID;
    *result = nullptr;
    if (!state || (final != 0 && final != 1)) return LS_INVALID;
    return static_cast<Recording *>(state)->feed(pcm, n, final != 0, result);
} catch (...) { return LS_INFERENCE; }

extern "C" void ls_stream_close(void *state) {
    delete static_cast<Recording *>(state);
}
