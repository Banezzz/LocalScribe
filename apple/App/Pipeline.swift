import Foundation

struct Failure: LocalizedError {
    let message: String
    init(_ message: String) { self.message = message }
    var errorDescription: String? { message }
}

enum ModelKind: String, Identifiable {
    case speech = "bin", editor = "gguf"
    case preview = "x.lsasr", small = "q06.lsasr", large = "q17.lsasr"
    var id: String { rawValue }
    var label: String {
        switch self {
        case .speech: return "经典语音模型"
        case .editor: return "文字优化 · GGUF"
        case .preview: return "X-ASR · 160 或 480 ms"
        case .small: return "Qwen3-ASR · 0.6B"
        case .large: return "Qwen3-ASR · 1.7B"
        }
    }

    static func speechSlot(for code: Int32) -> Self? {
        switch code {
        case 0...2: return .speech
        case 3, 4: return .preview
        case 5: return .small
        case 6: return .large
        default: return nil
        }
    }
    static func encoder(for model: URL) -> URL {
        model.deletingLastPathComponent().appendingPathComponent(
            model.deletingPathExtension().lastPathComponent + "-encoder.mlmodelc", isDirectory: true)
    }
    var key: String { "model." + rawValue }

    // Keep imported weights outside the group shared with the keyboard.
    var file: URL {
        let root = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return root.appendingPathComponent("LocalScribe/active." + rawValue)
    }

    var installed: Bool { FileManager.default.fileExists(atPath: file.path) }
    func install(from url: URL, paired: Bool = false) throws {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let manager = FileManager.default
        var root = file.deletingLastPathComponent()
        try manager.createDirectory(at: root, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try root.setResourceValues(values)
        guard url.isFileURL, try url.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile == true else {
            throw Failure("请选择本机模型文件")
        }
        let source = try FileHandle(forReadingFrom: url)
        defer { try? source.close() }
        let header = String(decoding: try source.read(upToCount: 4) ?? Data(), as: UTF8.self)
        guard self == .editor ? header == "GGUF" : ["lmgg", "LSA1", "LSA2"].contains(header) else {
            throw Failure("模型格式不匹配，请选择兼容的语音或文字模型")
        }
        let folder = root.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try manager.createDirectory(at: folder, withIntermediateDirectories: false)
        var rollbackNeeded = false
        defer { if !rollbackNeeded { try? manager.removeItem(at: folder) } }
        let stage = folder.appendingPathComponent(file.lastPathComponent)
        try manager.copyItem(at: url, to: stage)
        if self != .editor {
            // Verify the exact staged bytes, without loading the package in Swift.
            guard let slot = Self.speechSlot(for: ls_package_kind(stage.path, 1)) else {
                throw Failure("模型包无效或校验失败，已保留原模型")
            }
            guard self == slot else { throw Failure("模型类型不匹配，请导入到「" + slot.label + "」") }
            guard !paired || self == .speech else { throw Failure("只有经典 Whisper 可配对导入") }
        }
        if self == .speech {
            let incoming = Self.encoder(for: stage)
            if paired {
                let encoder = Self.encoder(for: url)
                guard header == "lmgg", let metadata = try? encoder.resourceValues(forKeys: [.isDirectoryKey, .isSymbolicLinkKey]),
                      metadata.isDirectory == true, metadata.isSymbolicLink == false else {
                    throw Failure("请选择 Whisper .bin 以及同目录下同名的 -encoder.mlmodelc")
                }
                try manager.copyItem(at: encoder, to: incoming)
            }
            guard ls_prepare(stage.path) == 0 else { throw Failure("无法载入该语音模型") }
            ls_unload()
            // Move any old encoder first. Even interrupted installs cannot
            // pair the new speech model with an encoder for another model.
            let active = Self.encoder(for: file)
            let oldEncoder = folder.appendingPathComponent("prior-encoder.mlmodelc")
            let oldModel = folder.appendingPathComponent("prior.bin")
            rollbackNeeded = true
            do {
                if manager.fileExists(atPath: active.path) { try manager.moveItem(at: active, to: oldEncoder) }
                if installed { try manager.moveItem(at: file, to: oldModel) }
                try manager.moveItem(at: stage, to: file)
                if paired { try manager.moveItem(at: incoming, to: active) }
            } catch {
                if !manager.fileExists(atPath: stage.path) && installed {
                    try manager.moveItem(at: file, to: stage)
                }
                if manager.fileExists(atPath: oldModel.path) { try manager.moveItem(at: oldModel, to: file) }
                if manager.fileExists(atPath: oldEncoder.path) { try manager.moveItem(at: oldEncoder, to: active) }
                rollbackNeeded = false
                throw error
            }
            rollbackNeeded = false
        } else if installed {
            _ = try manager.replaceItemAt(file, withItemAt: stage)
        } else {
            try manager.moveItem(at: stage, to: file)
        }
        UserDefaults.standard.set(url.lastPathComponent, forKey: key)
    }
}

enum Engine: Int, CaseIterable {
    case plain, device, server
    var title: String { ["仅转录", "本机 LLM", "自托管"][rawValue] }
}

struct Recipe {
    var speech = SpeechProfile.classic
    var language = "auto"
    var mode = 1
    var dictionary = ""
    var style = ""
    var engine = Engine.plain
    var preset = 1
    var custom = ""
    var url = ""
    var model = "localscribe"
    var token = ""

    static let languages = [("auto","自动识别"), ("zh","中文"), ("en","英语"), ("ja","日语"),
                            ("ko","韩语"), ("de","德语"), ("fr","法语"), ("es","西班牙语"),
                            ("it","意大利语"), ("pt","葡萄牙语"), ("ru","俄语"), ("yue","粤语")]
    static let modes = ["原文", "轻度清理", "分句列表", "译成英语"]
    static let presets = ["自然整理", "精简表达", "工作邮件", "行动清单", "译成英语", "译成简体中文", "自定义"]
    static let errors = ["完成", "输入过长或格式不符", "模型无法加载，检查文件和可用内存", "未检测到有效语音",
                         "语音模型不支持所选语言", "推理失败或超出长度限制", "此版本没有改写引擎"]

    static func native(_ perform: (UnsafeMutablePointer<UnsafeMutablePointer<CChar>?>) -> Int32) throws -> String {
        var address: UnsafeMutablePointer<CChar>?
        let status = Int(perform(&address))
        defer { ls_free(address) }
        guard status == 0, let address, let value = String(validatingUTF8: address), !value.isEmpty else {
            throw Failure(status > 0 && errors.indices.contains(status) ? errors[status] : "未获得有效结果")
        }
        return value
    }

    func expansion(_ text: String) throws -> String? {
        var address: UnsafeMutablePointer<CChar>?
        let status = ls_snippet(dictionary, text, &address)
        defer { ls_free(address) }
        guard status == 0 else { throw Failure("短语匹配失败，未发送文字") }
        guard let address else { return nil }
        guard let value = String(validatingUTF8: address), !value.isEmpty else {
            throw Failure("短语内容无效，未发送文字")
        }
        return value
    }

    static func review(_ source: String, _ candidate: String) -> String? {
        review(flags: ls_review(source, candidate))
    }

    static func review(flags: Int32, speech: Bool = false) -> String? {
        guard flags != 0 else { return nil }
        if flags & 16 != 0 { return "校对失败，请确认 X-ASR 原稿" }
        var changes: [String] = []
        if flags & 1 != 0 { changes.append("数字、时间或金额") }
        if flags & 2 != 0 { changes.append("否定或方向词") }
        if flags & 4 != 0 { changes.append("链接或邮箱") }
        if flags & 32 != 0 { changes.append("英文缩写") }
        if flags & 64 != 0 { changes.append("语段长度") }
        if flags & 8 != 0 { return speech ? "两次识别中有空结果，请核对" : "改写结果为空" }
        return changes.isEmpty ? "请核对改写结果" : changes.joined(separator: " / ") + "有变化"
    }

    func edit(_ text: String) async throws -> String {
        try Task.checkCancellation()
        if engine == .plain { return text }
        let base = try Self.native { ls_instruction(Int32(preset), preset == 7 ? custom : text, $0) }
        guard style.utf8.count <= 512, !style.contains("\0") else { throw Failure("风格最多 512 字节") }
        let instruction = style.isEmpty ? base : try Self.native { ls_style(base, style, $0) }
        let edited: String
        if engine == .device {
            edited = try Self.native { ls_rewrite(ModelKind.editor.file.path, text, instruction, $0) }
        } else {
            edited = try await Remote.complete(self, instruction, text)
        }
        if preset == 6 { return try Self.native { ls_simplify(edited, $0) } }
        return edited
    }
}

final class Remote: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }

    static func complete(_ config: Recipe, _ instruction: String, _ text: String) async throws -> String {
        guard let url = URL(string: config.url), let host = url.host, !host.isEmpty,
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil,
              url.path.hasSuffix("/v1/chat/completions"),
              url.scheme == "https" || (url.scheme == "http" && ["127.0.0.1", "localhost", "[::1]"].contains(host)),
              !config.model.isEmpty else { throw Failure("请输入完整的 HTTPS 接口地址和模型名") }
        var request = URLRequest(url: url, timeoutInterval: 30)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if !config.token.isEmpty {
            guard config.token.utf8.allSatisfy({ (33...126).contains($0) }) else { throw Failure("请检查访问凭据") }
            request.setValue("Bearer " + config.token, forHTTPHeaderField: "Authorization")
        }
        let messages = [["role": "system", "content": instruction], ["role": "user", "content": text]]
        request.httpBody = try JSONSerialization.data(withJSONObject: [
            "model": config.model, "messages": messages, "stream": false, "temperature": 0
        ])
        let (data, http) = try await requestData(request)
        guard http.statusCode == 200 else {
            throw Failure("自托管服务拒绝请求，请检查地址、凭据和模型")
        }
        struct Response: Decodable {
            struct Choice: Decodable {
                let finish_reason: String?
                struct Message: Decodable { let content: String }
                let message: Message
            }
            let choices: [Choice]
        }
        guard let choice = try JSONDecoder().decode(Response.self, from: data).choices.first,
              choice.finish_reason == nil || choice.finish_reason == "stop" else { throw Failure("服务未返回完整结果") }
        let output = choice.message.content
        guard case let value = output.trimmingCharacters(in: .whitespacesAndNewlines),
              !value.contains("\0"), value.utf8.count <= 65536 else { throw Failure("未获得有效的改写结果") }
        return value
    }

    static func requestData(_ request: URLRequest, limit: Int = 262144) async throws -> (Data, HTTPURLResponse) {
        let options = URLSessionConfiguration.ephemeral
        options.requestCachePolicy = .reloadIgnoringLocalCacheData
        options.httpShouldSetCookies = false
        options.urlCache = nil
        options.httpCookieStorage = nil
        options.urlCredentialStorage = nil
        options.timeoutIntervalForResource = 35
        let session = URLSession(configuration: options, delegate: Remote(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        try Task.checkCancellation()
        let (bytes, response) = try await session.bytes(for: request)
        guard let http = response as? HTTPURLResponse else { throw Failure("服务响应格式无效") }
        var data = Data()
        for try await byte in bytes {
            guard data.count < limit else { throw Failure("服务返回内容过大") }
            data.append(byte)
        }
        return (data, http)
    }
}
