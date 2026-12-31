import Foundation
import CryptoKit

struct CatalogItem: Identifiable, Decodable {
    let id, kind, name, note, sha256: String
    let bytes: Int64
    let url: URL
    var type: ModelKind { kind == "speech" ? .speech : .editor }
    var size: String { ByteCountFormatter.string(fromByteCount: bytes, countStyle: .decimal) }

    static let all: [CatalogItem] = {
        guard let file = Bundle.main.url(forResource: "catalog", withExtension: "json"),
              let data = try? Data(contentsOf: file) else { return [] }
        return (try? JSONDecoder().decode([CatalogItem].self, from: data)) ?? []
    }()

    func fetch() async throws {
        guard url.scheme == "https", url.host == "huggingface.co" else { throw Failure("下载地址无效") }
        let options = URLSessionConfiguration.ephemeral
        options.urlCache = nil
        options.httpCookieStorage = nil
        options.urlCredentialStorage = nil
        let session = URLSession(configuration: options)
        defer { session.invalidateAndCancel() }
        let (staged, response) = try await session.download(from: url)
        defer { try? FileManager.default.removeItem(at: staged) }
        guard let http = response as? HTTPURLResponse, http.statusCode == 200,
              http.url?.scheme == "https" else { throw Failure("模型下载失败，请稍后重试") }
        let file = try FileHandle(forReadingFrom: staged)
        defer { try? file.close() }
        var digest = SHA256()
        var received: Int64 = 0
        while let chunk = try file.read(upToCount: 1024 * 1024), !chunk.isEmpty {
            try Task.checkCancellation()
            received += Int64(chunk.count)
            digest.update(data: chunk)
        }
        let actual = digest.finalize().map { String(format: "%02x", $0) }.joined()
        guard received == bytes, actual == sha256 else { throw Failure("下载校验失败，保留原模型") }
        try Task.checkCancellation()
        try type.install(from: staged)
        UserDefaults.standard.set(name, forKey: type.key)
    }
}
