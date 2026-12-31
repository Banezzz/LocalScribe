#include <jni.h>
#include <onnxruntime_c_api.h>
#include <sherpa-onnx/c-api/c-api.h>

#include <cmath>
#include <cstdint>
#include <limits>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <sys/stat.h>
#include <vector>

namespace {
constexpr int kSampleRate = 16000;
constexpr int kSplitLimit = 4 * kSampleRate;

bool readPath(JNIEnv* env, jbyteArray bytes, std::string& path) {
    if (!bytes) return false;
    const jsize count = env->GetArrayLength(bytes);
    path.resize(count);
    if (count) env->GetByteArrayRegion(bytes, 0, count, reinterpret_cast<jbyte*>(path.data()));
    return !env->ExceptionCheck() && path.find('\0') == std::string::npos;
}

bool regularFile(const std::string& path) {
    struct stat info{};
    return !path.empty() && stat(path.c_str(), &info) == 0 && S_ISREG(info.st_mode) && info.st_size > 0;
}

// Copy instead of pinning Java audio while the CPU model runs. Only these
// app-owned scratch buffers are writable; the caller owns the source samples.
struct Scratch {
    std::vector<float> values;
    ~Scratch() {
        for (volatile float& value : values) value = 0;
    }

    bool read(JNIEnv* env, jfloatArray pcm, int maxCount) {
        if (!pcm) return false;
        const jsize count = env->GetArrayLength(pcm);
        if (count <= 0 || count > maxCount) return false;
        values.resize(count);
        env->GetFloatArrayRegion(pcm, 0, count, values.data());
        if (env->ExceptionCheck()) return false;
        for (float sample : values) if (!std::isfinite(sample)) return false;
        return true;
    }
};

bool normalize(const float* vector, int size, Scratch& output) {
    if (!vector || size <= 0) return false;
    double squared = 0;
    for (int i = 0; i < size; ++i) squared += static_cast<double>(vector[i]) * vector[i];
    if (!(squared > 0) || !std::isfinite(squared)) return false;
    const double scale = 1.0 / std::sqrt(squared);
    output.values.resize(size);
    for (int i = 0; i < size; ++i) output.values[i] = static_cast<float>(vector[i] * scale);
    return true;
}

using Extractor = const SherpaOnnxSpeakerEmbeddingExtractor;
using Speaker = std::unique_ptr<Extractor, decltype(&SherpaOnnxDestroySpeakerEmbeddingExtractor)>;

jfloatArray embed(JNIEnv* env, Extractor* speaker, const std::vector<float>& audio) {
    using Stream = std::unique_ptr<const SherpaOnnxOnlineStream, decltype(&SherpaOnnxDestroyOnlineStream)>;
    Stream stream(SherpaOnnxSpeakerEmbeddingExtractorCreateStream(speaker), SherpaOnnxDestroyOnlineStream);
    if (!stream) return nullptr;
    SherpaOnnxOnlineStreamAcceptWaveform(stream.get(), kSampleRate, audio.data(), static_cast<int32_t>(audio.size()));
    SherpaOnnxOnlineStreamInputFinished(stream.get());
    if (!SherpaOnnxSpeakerEmbeddingExtractorIsReady(speaker, stream.get())) return nullptr;

    const int size = SherpaOnnxSpeakerEmbeddingExtractorDim(speaker);
    const auto release = SherpaOnnxSpeakerEmbeddingExtractorDestroyEmbedding;
    std::unique_ptr<const float, decltype(release)> vector(
        SherpaOnnxSpeakerEmbeddingExtractorComputeEmbedding(speaker, stream.get()), release);
    Scratch unit;
    if (!normalize(vector.get(), size, unit)) return nullptr;
    jfloatArray result = env->NewFloatArray(size);
    if (result) env->SetFloatArrayRegion(result, 0, size, unit.values.data());
    return env->ExceptionCheck() ? nullptr : result;
}

// Each ORT out-parameter is owned immediately, including on partial failures.
template<class T>
struct OrtOwner {
    T* value = nullptr;
    void (ORT_API_CALL *release)(T*);

    explicit OrtOwner(void (ORT_API_CALL *fn)(T*)) : release(fn) {}
    OrtOwner(const OrtOwner&) = delete;
    OrtOwner& operator=(const OrtOwner&) = delete;
    ~OrtOwner() { if (value) release(value); }
};

void ORT_API_CALL quiet(void*, OrtLoggingLevel, const char*, const char*, const char*, const char*) {}

class Separator {
    const OrtApi& api;
    OrtOwner<OrtEnv> runtime;
    OrtOwner<OrtMemoryInfo> memory;
    OrtOwner<OrtSession> session;

    bool ok(OrtStatus* status) const {
        if (!status) return true;
        api.ReleaseStatus(status);
        return false;
    }

    // Reject mismatched tensor types or shapes before interpreting a data pointer.
    bool channel(OrtValue* value, int length, const float*& samples, int& count) const {
        OrtOwner<OrtTensorTypeAndShapeInfo> info(api.ReleaseTensorTypeAndShapeInfo);
        ONNXTensorElementDataType type{};
        size_t rank = 0;
        int64_t dims[2]{};
        void* data = nullptr;
        if (!value || !ok(api.GetTensorTypeAndShape(value, &info.value)) || !info.value ||
            !ok(api.GetTensorElementType(info.value, &type)) || type != ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT ||
            !ok(api.GetDimensionsCount(info.value, &rank)) || rank != 2 ||
            !ok(api.GetDimensions(info.value, dims, 2)) || dims[0] != 1 || dims[1] <= 0 || dims[1] > length ||
            !ok(api.GetTensorMutableData(value, &data)) || !data) return false;
        samples = static_cast<const float*>(data);
        count = static_cast<int>(dims[1]);
        for (int i = 0; i < count; ++i) if (!std::isfinite(samples[i])) return false;
        return true;
    }

public:
    explicit Separator(const OrtApi& library)
        : api(library), runtime(api.ReleaseEnv), memory(api.ReleaseMemoryInfo), session(api.ReleaseSession) {}

    bool load(const std::string& path) {
        OrtOwner<OrtSessionOptions> options(api.ReleaseSessionOptions);
        // Sherpa can already own the shared environment. Also silence this session directly.
        return ok(api.CreateEnvWithCustomLogger(quiet, nullptr, ORT_LOGGING_LEVEL_FATAL, "LocalScribe", &runtime.value))
            && ok(api.DisableTelemetryEvents(runtime.value))
            && ok(api.CreateSessionOptions(&options.value))
            && ok(api.SetUserLoggingFunction(options.value, quiet, nullptr))
            && ok(api.SetSessionLogSeverityLevel(options.value, ORT_LOGGING_LEVEL_FATAL))
            && ok(api.SetIntraOpNumThreads(options.value, 2))
            && ok(api.SetInterOpNumThreads(options.value, 1))
            && ok(api.DisableCpuMemArena(options.value))
            && ok(api.DisableMemPattern(options.value))
            && ok(api.CreateCpuMemoryInfo(OrtDeviceAllocator, OrtMemTypeDefault, &memory.value))
            && ok(api.CreateSession(runtime.value, path.c_str(), options.value, &session.value));
    }

    jfloatArray split(JNIEnv* env, std::vector<float>& audio) {
        const int length = static_cast<int>(audio.size());
        const int64_t shape[] = {1, length};
        OrtOwner<OrtValue> input(api.ReleaseValue);
        if (!ok(api.CreateTensorWithDataAsOrtValue(memory.value, audio.data(), audio.size() * sizeof(float),
                shape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &input.value))) return nullptr;

        const char* names[] = {"inputs"};
        const OrtValue* inputs[] = {input.value};
        const char* outputs[] = {"spk0", "spk1"};
        OrtValue* values[2]{};
        const bool ran = ok(api.Run(session.value, nullptr, names, inputs, 1, outputs, 2, values));
        std::unique_ptr<OrtValue, decltype(api.ReleaseValue)> first(values[0], api.ReleaseValue);
        std::unique_ptr<OrtValue, decltype(api.ReleaseValue)> second(values[1], api.ReleaseValue);
        const float *left = nullptr, *right = nullptr;
        int n0 = 0, n1 = 0;
        if (!ran || !channel(first.get(), length, left, n0) || !channel(second.get(), length, right, n1))
            return nullptr;

        // JNI arrays start at zero. Keep a fixed stride even when the decoder
        // drops a few tail samples on a non-aligned input.
        jfloatArray result = env->NewFloatArray(2 * length);
        if (!result) return nullptr;
        env->SetFloatArrayRegion(result, 0, n0, left);
        if (env->ExceptionCheck()) return nullptr;
        env->SetFloatArrayRegion(result, length, n1, right);
        return env->ExceptionCheck() ? nullptr : result;
    }
};

struct Voice {
    Speaker speaker{nullptr, SherpaOnnxDestroySpeakerEmbeddingExtractor};
    std::string path;
    std::unique_ptr<Separator> separator;

    bool loadSeparator() {
        if (separator) return true;
        if (!regularFile(path)) return false;
        const OrtApiBase* base = OrtGetApiBase();
        const OrtApi* api = base ? base->GetApi(ORT_API_VERSION) : nullptr;
        if (!api) return false;
        auto model = std::make_unique<Separator>(*api);
        if (!model->load(path)) return false;
        separator = std::move(model);
        return true;
    }
};

// Java serializes each engine. Opaque IDs avoid returning process addresses
// and let stale calls after close fail without dereferencing released memory.
std::mutex handlesLock;
std::map<jlong, std::shared_ptr<Voice>> handles;
jlong nextHandle = 0;

std::shared_ptr<Voice> findVoice(jlong handle) {
    std::lock_guard<std::mutex> lock(handlesLock);
    const auto found = handles.find(handle);
    return found == handles.end() ? nullptr : found->second;
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_org_localscribe_VoiceEngine_open(JNIEnv* env, jclass, jbyteArray speakerPath, jbyteArray separatorPath) try {
    auto voice = std::make_shared<Voice>();
    std::string speaker;
    if (!readPath(env, speakerPath, speaker) || !regularFile(speaker) ||
        !readPath(env, separatorPath, voice->path)) return 0;
    SherpaOnnxSpeakerEmbeddingExtractorConfig config{};
    config.model = speaker.c_str();
    config.num_threads = 2;
    config.provider = "cpu";
    voice->speaker.reset(SherpaOnnxCreateSpeakerEmbeddingExtractor(&config));
    if (!voice->speaker || SherpaOnnxSpeakerEmbeddingExtractorDim(voice->speaker.get()) <= 0) return 0;

    std::lock_guard<std::mutex> lock(handlesLock);
    if (nextHandle == std::numeric_limits<jlong>::max()) return 0;
    const jlong id = ++nextHandle;
    handles.emplace(id, std::move(voice));
    return id;
} catch (...) { return 0; }

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_localscribe_VoiceEngine_embed(JNIEnv* env, jclass, jlong handle, jfloatArray samples) try {
    auto voice = findVoice(handle);
    Scratch pcm;
    if (!voice || !pcm.read(env, samples, std::numeric_limits<int32_t>::max())) return nullptr;
    return embed(env, voice->speaker.get(), pcm.values);
} catch (...) { return nullptr; }

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_localscribe_VoiceEngine_split(JNIEnv* env, jclass, jlong handle, jfloatArray samples) try {
    auto voice = findVoice(handle);
    Scratch pcm;
    if (!voice || voice->path.empty() || !pcm.read(env, samples, kSplitLimit) || !voice->loadSeparator())
        return nullptr;
    return voice->separator->split(env, pcm.values);
} catch (...) { return nullptr; }

extern "C" JNIEXPORT void JNICALL
Java_org_localscribe_VoiceEngine_close(JNIEnv*, jclass, jlong handle) try {
    std::lock_guard<std::mutex> lock(handlesLock);
    handles.erase(handle);
} catch (...) {}
