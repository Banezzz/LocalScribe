#include "dual.h"
#include "weights.h"
#include "sherpa-onnx/c-api/c-api.h"
#include "monocypher.h"
#include <algorithm>
#include <array>
#include <fstream>
#include <random>
#include <cstring>

namespace fs = std::filesystem;

namespace {
fs::path scratch;
using Recognizer = const SherpaOnnxOfflineRecognizer;
ls::Weights<Recognizer, SherpaOnnxDestroyOfflineRecognizer> recognizer;
int kind = 0;
std::string loadedLanguage;

struct Package {
    int id;
    uint32_t tokens, model;
    const char *digest;
};
constexpr Package profiles[] = {
    {1, 315894, 239233841, "5365c7c67dec6b6890286d5652c9046b3df5f84caf5ffc126f66ddc411cdc919"},
    {2, 75352, 81828675, "4feac82de1ade278fc4812fc0d84e19aef91d54a06b28655806f39174ff91445"}
};

// Sherpa reads a model path and token path when constructing its session.
// Only public model assets enter this private staging area, never speech.
struct Staging {
    fs::path directory;
    fs::path tokens, model;
    Staging() {
        auto parent = scratch.empty() ? fs::temp_directory_path() : scratch;
        std::random_device random;
        directory = parent / ("ls-asr-" + std::to_string(random()) + "-" + std::to_string(random()));
        if (!fs::create_directory(directory)) throw std::runtime_error("cache");
        tokens = directory / "tokens.txt";
        model = directory / "model.int8.onnx";
    }
    ~Staging() {
        std::error_code ec;
        fs::remove(tokens, ec);
        fs::remove(model, ec);
        fs::remove(directory, ec);
    }
};

uint32_t le32(const uint8_t *p) {
    return p[0] | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
}

bool extract(const char *file, const Staging &staged, int engine) {
    const auto &profile = profiles[engine-1];
    std::ifstream input(fs::u8path(file), std::ios::binary);
    uint8_t header[13];
    if (!input.read(reinterpret_cast<char *>(header), sizeof header) ||
        std::memcmp(header,"LSA1",4) || header[4] != profile.id ||
        le32(header+5) != profile.tokens || le32(header+9) != profile.model) return false;
    crypto_blake2b_ctx digest;
    crypto_blake2b_init(&digest,32);
    crypto_blake2b_update(&digest,header,sizeof header);
    std::vector<char> buffer(256 * 1024);
    for (int i = 0; i < 2; ++i) {
        size_t remaining = i ? profile.model : profile.tokens;
        std::ofstream out(i ? staged.model : staged.tokens, std::ios::binary);
        while (remaining) {
            size_t n = std::min(buffer.size(), remaining);
            if (!input.read(buffer.data(), n) || !out.write(buffer.data(), n)) return false;
            crypto_blake2b_update(&digest, reinterpret_cast<uint8_t *>(buffer.data()), n);
            remaining -= n;
        }
        out.close();
        if (!out) return false;
    }
    uint8_t bytes[32];
    crypto_blake2b_final(&digest, bytes);
    std::string hex;
    for (auto byte : bytes) {
        constexpr char table[] = "0123456789abcdef";
        hex += table[byte >> 4];
        hex += table[byte & 15];
    }
    return input.peek() == EOF && hex == profile.digest;
}
}

extern "C" int ls_cache_directory(const char *path) try {
    std::lock_guard<std::mutex> guard(ls::engineLock());
    auto dir = path && *path ? fs::u8path(path) : fs::temp_directory_path();
    if (!dir.is_absolute() || !fs::is_directory(dir)) return LS_INVALID;
    scratch = std::move(dir);
    return LS_OK;
} catch (...) { return LS_INVALID; }

namespace ls {
fs::path speechCache() { return scratch.empty() ? fs::temp_directory_path() : scratch; }
int engineKind(const char *path) {
    if (!path || !*path) return -1;
    std::ifstream input(fs::u8path(path), std::ios::binary);
    char magic[5];
    if (!input.read(magic, 5)) return -1;
    if (!std::memcmp(magic, "LSA1", 4)) return magic[4] == 1 || magic[4] == 2 ? magic[4] : -1;
    return !std::memcmp(magic, "lmgg", 4) ? 0 : -1;
}

void dropOnnx() {
    recognizer.clear();
    kind = 0;
    loadedLanguage.clear();
}

int prepareOnnx(const char *path, int engine, const std::string &language) {
    if (language != "auto" && language != "zh" &&
        (engine == 2 || (language != "en" && language != "ja" && language != "ko" && language != "yue")))
        return LS_LANGUAGE;
    if (kind != engine || loadedLanguage != language) dropOnnx();
    auto *model = recognizer.acquire(path, [&](const char *name) -> Recognizer * {
        Staging stage;
        if (!extract(name, stage, engine)) return nullptr;
        auto filename = stage.model.u8string(), tokens = stage.tokens.u8string();
        SherpaOnnxOfflineRecognizerConfig config{};
        config.feat_config.sample_rate = 16000;
        config.feat_config.feature_dim = 80;
        auto &cfg = config.model_config;
        cfg.tokens = tokens.c_str();
        cfg.num_threads = 2;
        cfg.provider = "cpu";
        if (engine == 1) {
            cfg.sense_voice.model = filename.c_str();
            cfg.sense_voice.language = language.c_str();
            cfg.sense_voice.use_itn = 1;
        } else cfg.paraformer.model = filename.c_str();
        config.decoding_method = "greedy_search";
        return SherpaOnnxCreateOfflineRecognizer(&config);
    });
    if (!model) return LS_MODEL;
    kind = engine;
    loadedLanguage = language;
    return LS_OK;
}

int recognizeOnnx(const float *pcm, int n, int mode, const Dictionary &words, char **result) {
    if (mode == LS_ENGLISH) return LS_LANGUAGE;
    using Stream = const SherpaOnnxOfflineStream;
    using Result = const SherpaOnnxOfflineRecognizerResult;
    std::unique_ptr<Stream, decltype(&SherpaOnnxDestroyOfflineStream)> stream(
        SherpaOnnxCreateOfflineStream(recognizer.get()), SherpaOnnxDestroyOfflineStream);
    if (!stream) return LS_INFERENCE;
    SherpaOnnxAcceptWaveformOffline(stream.get(),16000,pcm,n);
    SherpaOnnxDecodeOfflineStream(recognizer.get(), stream.get());
    std::unique_ptr<Result, decltype(&SherpaOnnxDestroyOfflineRecognizerResult)> decoded(
        SherpaOnnxGetOfflineStreamResult(stream.get()), SherpaOnnxDestroyOfflineRecognizerResult);
    if (!decoded || !decoded->text) return LS_INFERENCE;
    return output(edit(decoded->text, mode, words), result);
}
}
