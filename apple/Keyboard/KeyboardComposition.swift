import Foundation

// Only the current keyboard's uncommitted keystrokes enter this buffer. A correction
// is an explicit choice, never a request to delete text in the host application.
struct KeyboardComposition {
    enum Mode: Int { case pinyin, nine, english, continuation }
    struct Choice: Equatable {
        let text: String
        let reading: String
        let consumed: Int
    }
    struct Request: Equatable {
        let input: String
        let mode: Mode
    }

    private(set) var raw = ""
    private(set) var mode: Mode = .pinyin
    private(set) var choices: [Choice] = []
    private(set) var continuation = ""
    var active: Bool { !raw.isEmpty || !continuation.isEmpty }
    var request: Request? {
        guard active else { return nil }
        return Request(input: mode == .continuation ? continuation : raw.lowercased(), mode: mode)
    }

    mutating func clear() { self = Self() }

    mutating func append(_ key: String, as next: Mode) -> Bool {
        guard next != .continuation, raw.isEmpty || mode == next, raw.count < 64 else { return false }
        if key == "'" && (raw.isEmpty || raw.hasSuffix("'")) { return false }
        mode = next
        raw += key
        continuation = ""
        choices.removeAll()
        return true
    }

    mutating func replaceSuggestions(_ items: [Choice], for query: Request) {
        guard request == query else { return }
        let uppercase = raw.first?.isUppercase == true
        let caps = uppercase && raw.count > 1 && raw.uppercased() == raw
        choices = items.prefix(96).compactMap { item in
            guard !item.text.isEmpty, !item.text.contains(where: { $0.isNewline }) else { return nil }
            if mode == .continuation {
                guard item.consumed == 0 else { return nil }
            } else {
                guard item.consumed > 0, item.consumed <= raw.count else { return nil }
            }
            guard mode == .english else { return item }
            guard item.consumed == raw.count else { return nil }
            let word = caps ? item.text.uppercased() :
                (uppercase ? item.text.prefix(1).uppercased() + String(item.text.dropFirst()) : item.text)
            return Choice(text: word, reading: item.reading, consumed: item.consumed)
        }
        if mode == .continuation && choices.isEmpty { clear() }
    }

    mutating func select(_ index: Int) -> String? {
        guard choices.indices.contains(index) else { return nil }
        let item = choices[index]
        let wasEnglish = mode == .english
        raw = String(raw.dropFirst(item.consumed).drop(while: { $0 == "'" }))
        choices.removeAll()
        if raw.isEmpty {
            clear()
            if !wasEnglish {
                mode = .continuation
                continuation = String(item.text.suffix(64))
            }
        }
        return item.text
    }

    mutating func literal(_ suffix: String = "") -> String {
        let text = raw + suffix
        clear()
        return text
    }

    mutating func erase() -> Bool {
        guard !raw.isEmpty else { clear(); return false }
        raw.removeLast()
        choices.removeAll()
        if raw.isEmpty { clear() }
        return true
    }

    // A space accepts one Chinese candidate. Punctuation never swallows a
    // partially matched suffix, and English delimiters always preserve spelling.
    mutating func delimiter(_ key: String) -> String? {
        guard !raw.isEmpty, mode != .english else { return literal(key) }
        guard let first = choices.first else { return nil }
        if key == " " { return select(0) }
        guard first.consumed == raw.count else { return nil }
        clear()
        return first.text + key
    }
}
