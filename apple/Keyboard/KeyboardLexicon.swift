import CryptoKit
import Foundation

// A private serial queue owns the mapping. Canceled requests never publish
// candidates to a new document after the keyboard has switched input targets.
@MainActor
final class KeyboardLexicon {
    struct Candidate: Equatable {
        let text: String
        let reading: String
        let consumed: Int
    }

    private final class Store: @unchecked Sendable {
        private let path: String?
        private var mapping: UnsafeMutableRawPointer?

        init(url: URL?) { path = url?.path }
        func close() {
            if let mapping { ls_keys_close(mapping) }
            mapping = nil
        }
        deinit { close() }

        func query(_ input: String, _ mode: Int) -> [Candidate] {
            guard let kind = KeyboardComposition.Mode(rawValue: mode), kind.accepts(input) else { return [] }
            if mapping == nil, let path { mapping = path.withCString { ls_keys_open($0) } }
            guard let mapping,
                  let bytes = input.withCString({ ls_keys_lookup(mapping, $0, Int32(mode), 96) }),
                  let data = String(validatingUTF8: bytes) else { return [] }
            return data.split(separator: "\n").compactMap { row -> Candidate? in
                let cols = row.split(separator: "\t", maxSplits: 2, omittingEmptySubsequences: false)
                guard cols.count == 3, let used = Int(cols[0]), !cols[1].isEmpty,
                      kind == .continuation ? used == 0 : used > 0 && used <= input.utf8.count,
                      !kind.wholeInput || used == input.utf8.count else { return nil }
                return Candidate(text: String(cols[1]), reading: String(cols[2]), consumed: used)
            }
        }
    }

    private let store: Store
    private let queue = DispatchQueue(label: "org.localscribe.keyboard.lexicon", qos: .userInitiated)
    private var revision: UInt64 = 0
    private var pending: DispatchWorkItem?

    init(url: URL? = Bundle.main.url(forResource: "mobile", withExtension: "lex")) {
        store = Store(url: url)
    }

    func lookup(_ input: String, mode: Int, completion: @escaping ([Candidate]) -> Void) {
        cancel()
        let ticket = revision
        let item = DispatchWorkItem { [weak self, store] in
            let values = store.query(input, mode)
            DispatchQueue.main.async { [weak self] in
                guard let self, self.revision == ticket else { return }
                self.pending = nil
                completion(values)
            }
        }
        pending = item
        queue.async(execute: item)
    }

    func cancel() {
        revision &+= 1
        pending?.cancel()
        pending = nil
    }

    func close() {
        cancel()
        queue.async { [store] in store.close() }
    }
}

// Missing traits, default-only settings and explicit opt-outs are all
// insufficient. A secure or semantically marked field never uses this table.
struct LearningField {
    enum Setting { case standard, yes, no }
    let ordinaryText: Bool
    let secure: Bool?
    let unmarked: Bool
    let correction: Setting?
    let spelling: Setting?
    let prediction: Setting?

    var permitsRanking: Bool {
        guard ordinaryText, secure == false, unmarked, let correction, let spelling, let prediction,
              correction != .no, spelling != .no, prediction != .no else { return false }
        return correction == .yes || prediction == .yes
    }
}

// Only opaque word IDs and saturated counts, never a spelling, path, order
// or timestamp. The per-table key rotates on clear. This is pseudonymization,
// not encryption. Caches is extension-private, purgeable and excluded from backup.
final class LocalWordPreferences {
    typealias Choice = KeyboardComposition.Choice
    private struct Table: Codable {
        let key: Data
        var counts: [String: UInt8] = [:]

        init() {
            key = SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) }
        }

        func id(_ item: Choice) -> String {
            let digest = HMAC<SHA256>.authenticationCode(for: Data(item.text.lowercased().utf8),
                                                         using: SymmetricKey(data: key))
            return Data(digest.prefix(16)).base64EncodedString()
        }
    }

    private static let capacity = 256
    private let file: URL?
    private var table: Table?
    private(set) var enabled: Bool

    init(enabled: Bool = false, directory: URL? = FileManager.default.urls(for: .cachesDirectory,
                                                                          in: .userDomainMask).first) {
        self.enabled = enabled
        file = directory?.appendingPathComponent("word-picks-v1")
    }

    func unload() { table = nil }

    private func missing(_ error: Error) -> Bool {
        let ns = error as NSError
        guard ns.domain == NSCocoaErrorDomain else { return false }
        let code = CocoaError.Code(rawValue: ns.code)
        return code == .fileNoSuchFile || code == .fileReadNoSuchFile
    }

    func clear() throws {
        unload()
        guard let file else { throw CocoaError(.fileNoSuchFile) }
        do { try FileManager.default.removeItem(at: file) }
        catch where missing(error) { }
    }

    func setEnabled(_ value: Bool) throws {
        guard value != enabled else { return }
        enabled = false
        try clear()
        enabled = value
    }

    private func load() throws -> Table {
        if let table { return table }
        guard let file else { throw CocoaError(.fileNoSuchFile) }
        let limit = 16_384
        var value: Table
        do {
            let handle = try FileHandle(forReadingFrom: file)
            defer { try? handle.close() }
            let data = try handle.read(upToCount: limit + 1) ?? Data()
            guard data.count <= limit else { throw CocoaError(.fileReadTooLarge) }
            value = try JSONDecoder().decode(Table.self, from: data)
            guard value.key.count == 32, value.counts.count <= Self.capacity,
                  value.counts.keys.allSatisfy({ Data(base64Encoded: $0)?.count == 16 }) else {
                throw CocoaError(.fileReadCorruptFile)
            }
        } catch where missing(error) {
            value = Table()
        }
        table = value
        return value
    }

    // Reorder only within the same consumed-length slots. A learned prefix
    // must not displace the whole phrase accepted by the space key.
    func ranked(_ items: [Choice], allowed: Bool) -> [Choice] {
        guard enabled, allowed, items.count > 1,
              let table = try? load(), !table.counts.isEmpty else { return items }
        var result = items
        for slots in Dictionary(grouping: items.indices, by: { items[$0].consumed }).values where slots.count > 1 {
            let scored = slots.map { (items[$0], table.counts[table.id(items[$0])] ?? 0) }
            for (slot, item) in zip(slots, scored.sorted(by: { $0.1 > $1.1 })) { result[slot] = item.0 }
        }
        return result
    }

    func recordTap(_ item: Choice, allowed: Bool) throws {
        guard enabled, allowed else { return }
        guard let file else { throw CocoaError(.fileNoSuchFile) }
        var value = try load()
        let id = value.id(item)
        if value.counts[id] == nil && value.counts.count >= Self.capacity,
           let least = value.counts.min(by: { $0.value < $1.value }) {
            value.counts.removeValue(forKey: least.key)
        }
        guard value.counts[id] != UInt8.max else { return }
        value.counts[id, default: 0] += 1
        let bytes = try JSONEncoder().encode(value)
        try bytes.write(to: file, options: [.atomic, .completeFileProtection])
        table = value
    }
}
