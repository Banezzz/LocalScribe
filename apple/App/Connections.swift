import SwiftUI

struct SyncRules {
    let dictionary: String
    let style: String

    func encrypted(_ passphrase: String) throws -> Data {
        guard style.utf8.count <= 512, !style.contains("\0"), !dictionary.contains("\0") else {
            throw Failure("词典格式无效或风格超过 512 字节")
        }
        let blob = try Recipe.native { ls_seal(passphrase, dictionary, style, $0) }
        return Data(blob.utf8)
    }

    static func decrypt(_ data: Data, _ passphrase: String) throws -> Self {
        var words: UnsafeMutablePointer<CChar>?
        var prefs: UnsafeMutablePointer<CChar>?
        defer { ls_free(words); ls_free(prefs) }
        guard let blob = String(data: data, encoding: .utf8), !blob.contains("\0"),
              ls_unseal(passphrase, blob, &words, &prefs) == 0,
              let words, let prefs, let dictionary = String(validatingUTF8: words),
              let style = String(validatingUTF8: prefs), style.utf8.count <= 512 else {
            throw Failure("解密失败，请核对同步口令和服务数据")
        }
        return Self(dictionary: dictionary, style: style)
    }

    // Only the settings payload and the bearer credential cross this boundary.
    static func transfer(_ url: String, _ token: String, _ passphrase: String,
                         _ upload: Self?, _ revision: String?) async throws -> (Self?, String) {
        guard let endpoint = URL(string: url), let host = endpoint.host, !host.isEmpty,
              endpoint.user == nil, endpoint.password == nil, endpoint.query == nil,
              endpoint.fragment == nil, endpoint.path == "/v1/sync",
              endpoint.scheme == "https" || (endpoint.scheme == "http" &&
                ["127.0.0.1", "localhost", "[::1]"].contains(host)) else {
            throw Failure("请填写完整 HTTPS 地址，路径须为 /v1/sync")
        }
        guard !token.isEmpty, token.utf8.allSatisfy({ (33...126).contains($0) }),
              !passphrase.contains("\0"), passphrase.count >= 12, token != passphrase else {
            throw Failure("请分别填写访问凭据和至少 12 个字符的独立同步口令")
        }
        var request = URLRequest(url: endpoint)
        request.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
        request.setValue("no-store", forHTTPHeaderField: "Cache-Control")
        if let upload {
            request.httpMethod = "PUT"
            request.setValue("text/plain", forHTTPHeaderField: "Content-Type")
            request.setValue(revision ?? "*", forHTTPHeaderField: revision == nil ? "If-None-Match" : "If-Match")
            request.httpBody = try upload.encrypted(passphrase)
        }
        try Task.checkCancellation()
        let (body, response) = try await Remote.requestData(request, limit: 1_048_576)
        if response.statusCode == 412 { throw Failure("远端已有新版本，未覆盖。请先拉取核对") }
        guard response.statusCode == 200 || (upload != nil && response.statusCode == 201),
              let tag = response.value(forHTTPHeaderField: "ETag"),
              tag.count <= 256, tag.hasPrefix("\""), tag.hasSuffix("\""), tag.count >= 3,
              tag.dropFirst().dropLast().utf8.allSatisfy({ (33...126).contains($0) && $0 != 34 }) else {
            throw Failure("同步响应无效，请检查权限、服务地址及版本标记")
        }
        try Task.checkCancellation()
        return (upload == nil ? try decrypt(body, passphrase) : nil, tag)
    }
}

@MainActor
private final class SyncModel: ObservableObject {
    @Published var address = ""
    @Published var token = ""
    @Published var passphrase = ""
    @Published var revision: String?
    @Published var incoming: (SyncRules, String)?
    @Published var progress = ""
    @Published var current = UUID()
    @Published var job: Task<Void, Never>?

    func reset() {
        current = UUID()
        job?.cancel()
        job = nil
        revision = nil
        incoming = nil
        progress = ""
    }

    func transfer(upload: Bool, studio: Studio) {
        let id = UUID()
        current = id
        progress = upload ? "加密并上传…" : "拉取并解密…"
        let snapshot = upload ? SyncRules(dictionary: studio.recipe.dictionary, style: studio.recipe.style) : nil
        job = Task {
            defer { if current == id { job = nil } }
            do {
                let (data, tag) = try await SyncRules.transfer(address, token, passphrase, snapshot, revision)
                guard current == id && !Task.isCancelled else { return }
                if let data {
                    incoming = (data, tag)
                    progress = "已解密，尚未修改本机设置"
                } else {
                    revision = tag
                    progress = "已上传加密设置"
                }
            } catch {
                if current == id { progress = (error as? Failure)?.message ?? "连接失败，请稍后重试" }
            }
        }
    }

}

struct SyncCard: View {
    @ObservedObject var studio: Studio
    @StateObject private var sync = SyncModel()
    var body: some View {
        DisclosureGroup("端到端加密同步") {
            VStack(alignment: .leading, spacing: 10) {
                Text("仅手动同步词典、短语和风格。同步口令留在本机，连接信息不保存。")
                    .font(.caption).foregroundStyle(.secondary)
                Group {
                    TextField("https://主机/v1/sync", text: $sync.address)
                        .onChange(of: sync.address) { _, _ in sync.reset(); sync.token = "" }
                    SecureField("同步服务 Bearer 凭据", text: $sync.token)
                        .onChange(of: sync.token) { _, _ in sync.reset() }
                    SecureField("独立同步口令，至少 12 个字符", text: $sync.passphrase)
                        .onChange(of: sync.passphrase) { _, _ in sync.reset() }
                }.autocorrectionDisabled().textFieldStyle(.roundedBorder)
                    .disabled(sync.job != nil)
                if !sync.progress.isEmpty { Text(sync.progress).font(.callout) }
                if let (remote, tag) = sync.incoming {
                    ScrollView {
                        Text("远端词典\n" + remote.dictionary + "\n\n远端风格\n" + remote.style)
                            .frame(maxWidth: .infinity, alignment: .leading).font(.callout)
                    }.frame(height: 130)
                    Text("应用会替换当前词典和风格。需要保留到下次启动时，再点保存到本机。")
                        .font(.caption).foregroundStyle(.orange)
                    HStack {
                        Button("应用远端设置") {
                            studio.applyPreferences(dictionary: remote.dictionary, style: remote.style)
                            sync.revision = tag
                            sync.incoming = nil
                            sync.progress = "已应用到当前会话"
                        }
                        Button("保留本机") {
                            sync.revision = tag
                            sync.incoming = nil
                            sync.progress = "已保留本机设置。再次上传会替换刚核对的远端版本。"
                        }
                    }
                } else {
                    HStack {
                        if sync.job == nil {
                            Button("拉取") { sync.transfer(upload: false, studio: studio) }
                            Button("加密上传") { sync.transfer(upload: true, studio: studio) }
                        }
                        Button("断开并清除") { sync.reset(); sync.address = ""; sync.token = ""; sync.passphrase = "" }
                    }
                }
            }.padding(.top, 10)
        }.onDisappear { sync.reset(); sync.token = ""; sync.passphrase = "" }
    }
}

@MainActor
final class ReleaseMonitor: ObservableObject {
    @Published var note = ""
    private var job: Task<Void, Never>?
    private struct Release: Decodable { let tag_name: String; let draft: Bool }

    func check() {
        job?.cancel()
        note = "正在检查版本…"
        job = Task {
            do {
                let url = URL(string: "https://api.github.com/repos/Banezzz/LocalScribe/releases?per_page=20")!
                let (data, response) = try await Remote.requestData(URLRequest(url: url), limit: 2_097_152)
                guard response.statusCode == 200 else { throw Failure("GitHub 暂不可用") }
                let items = try JSONDecoder().decode([Release].self, from: data)
                let info = Bundle.main.infoDictionary
                let currentTag = (info?["LSReleaseVersion"] ?? info?["CFBundleShortVersionString"]) as? String
                guard let current = ReleaseVersion(currentTag ?? "") else { throw Failure("版本信息无效") }
                let latest = items.compactMap { release -> (String, ReleaseVersion)? in
                    var tag = release.tag_name
                    #if os(iOS)
                    if tag.hasPrefix("mobile-v") { tag.removeFirst("mobile-".count) }
                    #endif
                    guard !release.draft, let version = ReleaseVersion(tag), version > current else {
                        return nil
                    }
                    return (release.tag_name, version)
                }.max { $0.1 < $1.1 }
                if !Task.isCancelled { note = latest.map { "发现新版本 " + $0.0 } ?? "未发现更新" }
            } catch {
                if !Task.isCancelled { note = "无法检查版本，请稍后重试" }
            }
        }
    }

    func cancel() { job?.cancel(); note = "" }
}
