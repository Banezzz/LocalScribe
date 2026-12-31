import Foundation

struct SpeechResult {
    let text: String
    let initial: String
    let flags: Int32

    var reason: String? { Recipe.review(flags: flags, speech: true) }
    var alternative: String { flags & 16 == 0 ? text : "" }
}

// State and native handles are accessed exclusively on the speech queue.
// The owner submits at most one preview and one terminal chunk at a time.
final class DictationStream: @unchecked Sendable {
    private var state: UnsafeMutableRawPointer?
    private var error: Failure?
    private var closed = false

    init(_ recipe: Recipe, accelerated: Bool) {
        let language = recipe.language, mode = Int32(recipe.mode), dictionary = recipe.dictionary
        let profile = recipe.speech
        ModelCache.queue.async {
            if let issue = profile.memoryIssue {
                self.error = Failure(issue)
                return
            }
            ls_set_acceleration(accelerated ? 1 : 0)
            let status: Int32
            if profile == .classic {
                status = ls_stream_open(ModelKind.speech.file.path, language, mode, dictionary, &self.state)
            } else {
                status = ls_stream_open_dual(ModelKind.preview.file.path, profile.verifier?.file.path ?? "",
                                             language, mode, dictionary, &self.state)
            }
            if status != 0 || self.state == nil { self.error = Self.failure(status) }
        }
    }

    private static func failure(_ status: Int32) -> Failure {
        let code = Int(status)
        return Failure(code > 0 && Recipe.errors.indices.contains(code) ? Recipe.errors[code] : "转录未返回有效结果")
    }

    private func release() {
        if let state { ls_stream_close(state) }
        state = nil
        closed = true
    }

    func cancel() { ModelCache.queue.async { self.release() } }

    func feed(_ chunk: [Float], final: Bool) async throws -> SpeechResult? {
        try await withCheckedThrowingContinuation { continuation in
            ModelCache.queue.async {
                defer { if final || self.error != nil { self.release() } }
                guard !self.closed, self.error == nil, let state = self.state else {
                    continuation.resume(throwing: self.error ?? Failure("转录已结束"))
                    return
                }
                var result: UnsafeMutablePointer<CChar>?
                defer { ls_free(result) }
                let status = chunk.withUnsafeBufferPointer {
                    ls_stream_feed(state, $0.isEmpty ? nil : $0.baseAddress, Int32($0.count), final ? 1 : 0, &result)
                }
                if status != 0 {
                    let error = Self.failure(status)
                    self.error = error
                    continuation.resume(throwing: error)
                    return
                }
                // Copy both owned strings and inspect the stream before the
                // terminal close. An empty X transcript can still have a Q draft.
                var original: UnsafeMutablePointer<CChar>?
                defer { ls_free(original) }
                let flags = final ? ls_stream_review(state, &original) : 0
                let text = result.flatMap { String(validatingUTF8: $0) } ?? ""
                let initial = flags & 16 != 0 ? text : (original.flatMap { String(validatingUTF8: $0) } ?? "")
                guard !text.isEmpty || !initial.isEmpty else {
                    continuation.resume(returning: nil)
                    return
                }
                continuation.resume(returning: SpeechResult(text: text, initial: initial, flags: flags))
            }
        }
    }
}
