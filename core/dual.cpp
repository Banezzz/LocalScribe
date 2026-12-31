#include "dual.h"
#include <stdexcept>
#include "weights.h"
#include "sherpa-onnx/c-api/c-api.h"
#include <algorithm>
#include <array>
#include <cstdlib>
#include <set>
#include <cmath>
#include <cstring>
#include <future>
#include <stdexcept>

namespace {
using Online = const SherpaOnnxOnlineRecognizer;
using Offline = const SherpaOnnxOfflineRecognizer;
using Stream = const SherpaOnnxOnlineStream;

struct Models {
    ls::DualAssets files;
    std::shared_ptr<Online> online;
    std::shared_ptr<Offline> offline;

    Models(const std::filesystem::path &root, const char *path, int kind) : files(root) {
        if (!files.unpack(path, kind)) throw std::runtime_error("invalid speech pack");
        auto enc = files.path("encoder.int8.onnx");
        if (kind == LS_X160 || kind == LS_X480) {
            auto dec = files.path("decoder.onnx");
            auto join = files.path("joiner.int8.onnx");
            auto vocabulary = files.path("tokens.txt");
            SherpaOnnxOnlineRecognizerConfig config{};
            config.feat_config.sample_rate = 16000;
            config.feat_config.feature_dim = 80;
            config.model_config.transducer.encoder = enc.c_str();
            config.model_config.transducer.decoder = dec.c_str();
            config.model_config.transducer.joiner = join.c_str();
            config.model_config.tokens = vocabulary.c_str();
            config.model_config.provider = "cpu";
            config.model_config.num_threads = 2;
            config.decoding_method = "greedy_search";
            config.enable_endpoint = 1;
            config.rule1_min_trailing_silence = 2.4f;
            config.rule2_min_trailing_silence = 0.9f;
            config.rule3_min_utterance_length = 15.f;
            online.reset(SherpaOnnxCreateOnlineRecognizer(&config), SherpaOnnxDestroyOnlineRecognizer);
            if (!online) throw std::runtime_error("streaming model failed");
        } else {
            auto dec = files.path("decoder.int8.onnx");
            auto conv = files.path("conv_frontend.onnx");
            auto tokenizer = files.path("tokenizer");
            SherpaOnnxOfflineRecognizerConfig config{};
            config.decoding_method = "greedy_search";
            config.model_config.num_threads = 3;
            config.model_config.provider = "cpu";
            auto &q = config.model_config.qwen3_asr;
            q.encoder = enc.c_str();
            q.conv_frontend = conv.c_str();
            q.decoder = dec.c_str();
            q.tokenizer = tokenizer.c_str();
            q.max_total_len = 1024;
            q.max_new_tokens = 256;
            q.temperature = 0.000001f;
            q.top_p = 0.8f;
            q.seed = 42;
            offline.reset(SherpaOnnxCreateOfflineRecognizer(&config), SherpaOnnxDestroyOfflineRecognizer);
            if (!offline) throw std::runtime_error("verifier model failed");
        }
    }
};

// The cache retains only model resources. Every utterance has fresh stream
// objects. Never share a recognizer between simultaneous decode sessions.
struct Slot {
    std::shared_ptr<Models> weights;
    ls::FileIdentity identity;
    uint64_t generation = 0;
    std::once_flag shutdown;

    void reset() {
        ++generation;
        weights.reset();
    }

    std::shared_ptr<Models> load(const std::string &file, int kind) {
        ls::FileIdentity key;
        if (!key.read(file.c_str())) throw std::runtime_error("missing model");
        std::filesystem::path cache;
        uint64_t stamp;
        {
            std::lock_guard<std::mutex> guard(ls::engineLock());
            if (ls::keepWarm() && weights && key == identity && weights.use_count() == 1) return weights;
            reset();
            stamp = generation;
            cache = ls::speechCache();
        }
        auto next = std::make_shared<Models>(cache, file.c_str(), kind);
        // ONNX Runtime initializes process state on first model creation. Release
        // warm sessions before its static mutexes are destroyed at process exit.
        std::call_once(shutdown, [] { std::atexit(ls_unload); });
        {
            std::lock_guard<std::mutex> guard(ls::engineLock());
            if (stamp == generation && ls::keepWarm()) {
                identity = key;
                weights = next;
            }
        }
        return next;
    }
};
Slot xCache, qCache;

using Verifier = std::shared_future<std::shared_ptr<Models>>;

std::string revise(const Verifier &model, const std::vector<float> &pcm,
                   const std::string &language, const std::string &hotwords) {
    auto recognizer = model.get()->offline.get();
    using Input = const SherpaOnnxOfflineStream;
    using Result = const SherpaOnnxOfflineRecognizerResult;
    std::unique_ptr<Input, decltype(&SherpaOnnxDestroyOfflineStream)> input(
        SherpaOnnxCreateOfflineStream(recognizer), SherpaOnnxDestroyOfflineStream);
    if (!input) throw std::runtime_error("verifier stream");
    if (language != "auto") {
        SherpaOnnxOfflineStreamSetOption(input.get(), "language", language == "zh" ? "Chinese" : "English");
    }
    if (!hotwords.empty()) SherpaOnnxOfflineStreamSetOption(input.get(), "hotwords", hotwords.c_str());
    SherpaOnnxAcceptWaveformOffline(input.get(), 16000, pcm.data(), static_cast<int>(pcm.size()));
    SherpaOnnxDecodeOfflineStream(recognizer, input.get());
    std::unique_ptr<Result, decltype(&SherpaOnnxDestroyOfflineRecognizerResult)> out(
        SherpaOnnxGetOfflineStreamResult(input.get()), SherpaOnnxDestroyOfflineRecognizerResult);
    if (!out || !out->text || !*out->text) throw std::runtime_error("empty verification");
    return out->text;
}

void join(std::string &all, const std::string &next) {
    if (next.empty()) return;
    if (!all.empty() && static_cast<unsigned char>(all.back()) < 128 &&
        static_cast<unsigned char>(next.front()) < 128 && all.back() != ' ' && next.front() != ' ')
        all += ' ';
    all += next;
}

// Compare acronyms without penalizing a change in letter case alone.
bool changedTerms(const std::string &a, const std::string &b) {
    std::set<std::string> terms;
    auto scan = [&](const std::string &s) {
        std::multiset<std::string> words;
        for (size_t i = 0; i < s.size();) {
            std::string word;
            size_t capitals = 0;
            while (i < s.size()) {
                char c = s[i];
                if (c >= 'A' && c <= 'Z') { ++capitals; word += char(c+'a'-'A'); }
                else if (c >= 'a' && c <= 'z') word += c;
                else break;
                ++i;
            }
            if (!word.empty()) words.insert(word);
            if (capitals >= 2 && word.size() <= 24) terms.insert(word);
            if (i < s.size()) ++i;
        }
        return words;
    };
    auto left = scan(a);
    auto right = scan(b);
    for (const auto &term : terms) if (left.count(term) != right.count(term)) return true;
    return false;
}

class Live final : public ls::Dual {
    static constexpr int rate = 16000;
    std::shared_ptr<Models> x;
    Verifier q;
    std::unique_ptr<Stream, decltype(&SherpaOnnxDestroyOnlineStream)> stream{nullptr, SherpaOnnxDestroyOnlineStream};
    std::string language, dictionary;
    int mode;
    ls::Dictionary words;
    int received = 0, inSegment = 0, flags = 0;
    bool ended = false;
    double energy = 0;
    std::vector<float> segment;
    std::string baseline, verified, lastPreview, reference;
    std::future<std::string> pending;

    void drain() {
        auto *recognizer = x->online.get();
        while (SherpaOnnxIsOnlineStreamReady(recognizer, stream.get()))
            SherpaOnnxDecodeOnlineStream(recognizer, stream.get());
    }

    std::string text() {
        using Result = const SherpaOnnxOnlineRecognizerResult;
        std::unique_ptr<Result, decltype(&SherpaOnnxDestroyOnlineRecognizerResult)> out(
            SherpaOnnxGetOnlineStreamResult(x->online.get(), stream.get()),
            SherpaOnnxDestroyOnlineRecognizerResult);
        if (!out || !out->text) throw std::runtime_error("preview failed");
        return out->text;
    }

    void collect() {
        if (!pending.valid()) return;
        try {
            auto revised = pending.get();
            auto length = [](const std::string &s) {
                return std::count_if(s.begin(), s.end(), [](unsigned char ch) { return (ch & 0xc0) != 0x80; });
            };
            auto a = length(reference), b = length(revised);
            if (a == 0 || b > 2*a + 10 || a > 2*b + 10) flags |= LS_DIVERGED;
            join(verified, revised);
        } catch (...) { flags |= LS_REFINEMENT_FAILED; }
    }

    void finishPart() {
        if (!stream) return;
        if (inSegment >= 3200 && energy / inSegment >= 1e-8) {
            static const std::array<float, 9600> padding{};
            SherpaOnnxOnlineStreamAcceptWaveform(stream.get(), rate, padding.data(),
                                               static_cast<int>(padding.size()));
            SherpaOnnxOnlineStreamInputFinished(stream.get());
            drain();
            auto first = text();
            join(baseline, first);
            if (q.valid()) {
                // Bound the backlog to one segment. Decoding the previous one
                // overlaps capture and online decoding of the next one.
                collect();
                if (!(flags & LS_REFINEMENT_FAILED)) {
                    try {
                        reference = first;
                        auto hints = mode == LS_VERBATIM ? std::string() : words.segmentHints(ls::simplified(first));
                        pending = std::async(std::launch::async, revise, q, std::move(segment),
                                             language, std::move(hints));
                    } catch (...) { flags |= LS_REFINEMENT_FAILED; }
                }
            }
        }
        stream.reset();
        segment.clear();
        energy = 0;
        inSegment = 0;
    }

    int complete(char **result) {
        finishPart();
        collect();
        baseline = ls::edit(baseline, mode, words);
        if (!q.valid() || (flags & LS_REFINEMENT_FAILED)) return ls::output(baseline, result);
        verified = ls::edit(verified, mode, words);
        if (verified.empty()) {
            flags = LS_REFINEMENT_FAILED;
            return ls::output(baseline, result);
        }
        flags |= ls_review(baseline.c_str(), verified.c_str());
        if (changedTerms(baseline, verified)) flags |= LS_ACRONYM;
        // If only one engine recognized a private trigger, keep both drafts
        // inside the review UI, before any optional external editor runs.
        if (baseline != verified && dictionary.find("::") != std::string::npos) {
            auto matches = [&](const std::string &s) {
                char *value = nullptr;
                int status = ls_snippet(dictionary.c_str(), s.c_str(), &value);
                bool hit = status != LS_OK || value != nullptr;
                ls_free(value);
                return hit;
            };
            if (matches(baseline) != matches(verified)) flags |= LS_REFINEMENT_FAILED;
        }
        return ls::output(flags & LS_REFINEMENT_FAILED ? baseline : verified, result);
    }

public:
    Live(const char *preview, int xKind, const char *verifier, int qKind,
         const char *lang, int formatting, const char *terms)
        : language(lang), dictionary(terms ? terms : ""), mode(formatting), words(dictionary) {
        {
            std::lock_guard<std::mutex> guard(ls::engineLock());
            ls::dropClassic();
            if (!ls::keepWarm()) ls::dropWriter();
            if (!qKind) qCache.reset();
        }
        x = xCache.load(preview, xKind);
        if (qKind) {
            q = std::async(std::launch::async, [path = std::string(verifier), qKind] {
                return qCache.load(path, qKind);
            }).share();
        }
    }

    int feed(const float *pcm, int count, bool final, char **result) override {
        if (ended || count < 0 || count > 30*rate || received > 1800*rate-count ||
            (count && !pcm)) return LS_INVALID;
        for (int i = 0; i < count; ++i)
            if (!std::isfinite(pcm[i]) || std::abs(pcm[i]) > 1.01f) return LS_INVALID;
        received += count;
        ended = final;
        int offset = 0;
        while (offset < count) {
            if (!stream) {
                stream.reset(SherpaOnnxCreateOnlineStream(x->online.get()));
                if (!stream) return LS_INFERENCE;
            }
            int n = std::min({count-offset, rate/10, rate*16-inSegment});
            for (int i = 0; i < n; ++i) energy += double(pcm[offset+i])*pcm[offset+i];
            if (q.valid()) segment.insert(segment.end(), pcm+offset, pcm+offset+n);
            SherpaOnnxOnlineStreamAcceptWaveform(stream.get(), rate, pcm+offset, n);
            inSegment += n;
            offset += n;
            drain();
            if (inSegment >= 16*rate || SherpaOnnxOnlineStreamIsEndpoint(x->online.get(), stream.get()))
                finishPart();
        }
        if (final) return complete(result);
        std::string preview = baseline;
        if (stream) join(preview, text());
        if (preview.empty() || preview == lastPreview) return LS_OK;
        lastPreview = preview;
        return ls::output(preview, result);
    }

    int review(char **original) const override {
        if (!ended) return LS_EMPTY;
        if (flags && !baseline.empty() && ls::output(baseline, original) != LS_OK)
            return LS_REFINEMENT_FAILED;
        return flags;
    }
};
}

namespace ls {
void dropDual() {
    xCache.reset();
    qCache.reset();
}

int startDual(const char *preview, const char *verifier, const char *language, int mode,
              const char *dictionary, std::unique_ptr<Dual> &session) {
    int xKind = ls_package_kind(preview, 0);
    int qKind = verifier && *verifier ? ls_package_kind(verifier, 0) : 0;
    if ((xKind != LS_X160 && xKind != LS_X480) || (verifier && *verifier && qKind != LS_Q06 && qKind != LS_Q17))
        return LS_MODEL;
    if (mode == LS_ENGLISH || (std::strcmp(language,"zh") && std::strcmp(language,"en") &&
        std::strcmp(language,"auto"))) return LS_LANGUAGE;
    session = std::make_unique<Live>(preview, xKind, verifier, qKind, language, mode, dictionary);
    return LS_OK;
}
}
