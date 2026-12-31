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
            guard !input.isEmpty, (0...3).contains(mode), !input.utf8.contains(0),
                  input.utf8.count <= (mode == 3 ? 256 : 64) else { return [] }
            if mapping == nil, let path { mapping = path.withCString { ls_keys_open($0) } }
            guard let mapping,
                  let bytes = input.withCString({ ls_keys_lookup(mapping, $0, Int32(mode), 96) }),
                  let data = String(validatingUTF8: bytes) else { return [] }
            return data.split(separator: "\n").compactMap { row -> Candidate? in
                let cols = row.split(separator: "\t", maxSplits: 2, omittingEmptySubsequences: false)
                guard cols.count == 3, let used = Int(cols[0]), !cols[1].isEmpty,
                      mode == 3 ? used == 0 : used > 0 && used <= input.utf8.count,
                      mode != 2 || used == input.utf8.count else { return nil }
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
