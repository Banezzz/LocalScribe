import Foundation
#if os(iOS)
import os
#endif

enum SpeechProfile: String, CaseIterable {
    case classic, fast, balanced, accurate

    var title: String {
        switch self {
        case .classic: return "经典"
        case .fast: return "极速"
        case .balanced: return "均衡"
        case .accurate: return "精准"
        }
    }

    var detail: String {
        switch self {
        case .classic: return "轻量听写，支持 Whisper、SenseVoice 或 Paraformer。"
        case .fast: return "X-ASR 实时识别，不做二次校对。建议可用内存 0.8 GB。"
        case .balanced: return "X-ASR 实时识别，Qwen3-ASR 0.6B 校对。建议可用内存 3 GB。"
        case .accurate: return "X-ASR 实时识别，Qwen3-ASR 1.7B 校对。建议可用内存 4.5 GB。"
        }
    }

    var verifier: ModelKind? {
        switch self {
        case .balanced: return .small
        case .accurate: return .large
        default: return nil
        }
    }

    var requirements: [ModelKind] {
        if self == .classic { return [.speech] }
        if let verifier { return [.preview, verifier] }
        return [.preview]
    }

    func configurationIssue(language: String, mode: Int) -> String? {
        guard self != .classic else { return nil }
        if !["auto", "zh", "en"].contains(language) { return "X-ASR 仅支持自动识别、中文和英语" }
        if mode == 3 { return "X-ASR 不支持「译成英语」初步处理，请选择原文、轻度清理或分句列表" }
        return nil
    }

    func memoryIssue(available: UInt64) -> String? {
        // Estimated weight + X-ASR + working memory. Check the process budget,
        // not total physical RAM. Revisit these estimates after device profiling.
        let minimum: UInt64
        switch self {
        case .fast: minimum = 800_000_000
        case .balanced: minimum = 3_000_000_000
        case .accurate: minimum = 4_500_000_000
        default: return nil
        }
        guard available < minimum else { return nil }
        return title + "模式可用内存不足，" + (self == .fast ? "请释放内存或选择经典小模型" : "请切换到极速")
    }

    var memoryIssue: String? {
        #if os(iOS)
        return memoryIssue(available: UInt64(os_proc_available_memory()))
        #else
        return nil
        #endif
    }
}
