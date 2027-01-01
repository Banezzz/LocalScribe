import Foundation

// Only the current keyboard's uncommitted keystrokes enter this buffer. A correction
// is an explicit choice, never a request to delete text in the host application.
struct KeyboardComposition {
    enum Mode: Int {
        case pinyin, nine, english, continuation, wubi, glide, handwriting

        var requiresTap: Bool { self == .glide || self == .handwriting }
        var wholeInput: Bool { self == .english || self == .wubi || requiresTap }

        func accepts(_ input: String) -> Bool {
            let bytes = input.utf8
            guard !bytes.isEmpty, !bytes.contains(0) else { return false }
            switch self {
            case .wubi:
                return bytes.count <= 4 && bytes.allSatisfy { (97...122).contains($0) }
            case .glide:
                return (3...64).contains(bytes.count) && bytes.allSatisfy { (97...122).contains($0) }
                    && !zip(bytes, bytes.dropFirst()).contains(where: ==)
            case .handwriting:
                guard bytes.count <= 1024 else { return false }
                let strokes = bytes.split(separator: 47, omittingEmptySubsequences: false)
                return strokes.count <= 40 && strokes.allSatisfy {
                    !$0.isEmpty && $0.count.isMultiple(of: 2) && $0.allSatisfy { (97...122).contains($0) }
                }
            case .continuation: return bytes.count <= 256
            default: return bytes.count <= 64
            }
        }
    }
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
    private(set) var ink = Handwriting()
    private(set) var continuation = ""
    var active: Bool { !raw.isEmpty || !continuation.isEmpty }
    var request: Request? {
        guard active else { return nil }
        return Request(input: mode == .continuation ? continuation : raw.lowercased(), mode: mode)
    }

    mutating func clear() { self = Self() }

    mutating func append(_ key: String, as next: Mode) -> Bool {
        guard !next.requiresTap, next != .continuation, raw.isEmpty || mode == next,
              key.count == 1, next.accepts(raw + key) else { return false }
        if key == "'" && (raw.isEmpty || raw.hasSuffix("'")) { return false }
        mode = next
        raw += key
        continuation = ""
        choices.removeAll()
        return true
    }

    mutating func glide(_ letters: String, shift: TypingLayout.Shift) -> Bool {
        guard raw.isEmpty, Mode.glide.accepts(letters) else { return false }
        clear()
        mode = .glide
        switch shift {
        case .lower: raw = letters
        case .once: raw = letters.prefix(1).uppercased() + letters.dropFirst()
        case .locked: raw = letters.uppercased()
        }
        return true
    }

    mutating func addStroke(_ points: [CGPoint]) -> Bool {
        guard raw.isEmpty || mode == .handwriting, ink.add(points) else { return false }
        continuation = ""
        mode = .handwriting
        raw = ink.encoded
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
            if mode.wholeInput && item.consumed != raw.count { return nil }
            guard mode == .english || mode == .glide else { return item }
            let word = caps ? item.text.uppercased() :
                (uppercase ? item.text.prefix(1).uppercased() + String(item.text.dropFirst()) : item.text)
            return Choice(text: word, reading: item.reading, consumed: item.consumed)
        }
        if mode == .continuation && choices.isEmpty { clear() }
    }

    mutating func select(_ index: Int) -> String? {
        guard choices.indices.contains(index) else { return nil }
        let item = choices[index]
        let wasEnglish = mode == .english || mode == .glide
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
        // No escape hatch (including Return) can insert a pen or finger path.
        guard !mode.requiresTap else { clear(); return "" }
        let text = raw + suffix
        clear()
        return text
    }

    mutating func erase() -> Bool {
        guard !raw.isEmpty else { clear(); return false }
        switch mode {
        case .glide: clear()
        case .handwriting:
            ink.undo()
            raw = ink.encoded
        default: raw.removeLast()
        }
        choices.removeAll()
        if raw.isEmpty { clear() }
        return true
    }

    // A space accepts one Chinese candidate. Punctuation never swallows a
    // partially matched suffix, and English delimiters always preserve spelling.
    mutating func delimiter(_ key: String) -> String? {
        guard !mode.requiresTap else { return nil }
        guard !raw.isEmpty, mode != .english else { return literal(key) }
        guard let first = choices.first else { return nil }
        if key == " " { return select(0) }
        guard first.consumed == raw.count else { return nil }
        clear()
        return first.text + key
    }
}

// Points are relative to the writing rectangle. Keep the shape for redraw and
// undo. Recompute the wire budget across all strokes, including separators.
struct Handwriting {
    private(set) var strokes: [[CGPoint]] = []

    mutating func add(_ points: [CGPoint]) -> Bool {
        guard strokes.count < 40, !points.isEmpty, points.count <= 512,
              points.allSatisfy({ (0...1).contains($0.x) && (0...1).contains($0.y) }) else { return false }
        strokes.append(points)
        return true
    }

    mutating func undo() { _ = strokes.popLast() }

    var encoded: String {
        guard !strokes.isEmpty else { return "" }
        let limit = min(48, (1025 - strokes.count) / (2 * strokes.count))
        func code(_ value: CGFloat) -> UInt8 { 97 + UInt8((value * 25).rounded()) }
        return strokes.map { stroke in
            var bytes: [UInt8] = []
            for point in Self.sample(stroke, limit: limit) {
                let x = code(point.x), y = code(point.y)
                if bytes.count >= 2 && bytes[bytes.count - 2] == x && bytes.last == y { continue }
                bytes += [x, y]
            }
            return String(decoding: bytes, as: UTF8.self)
        }.joined(separator: "/")
    }

    // Sample by distance along the polyline, independent of event frequency.
    static func sample(_ points: [CGPoint], limit: Int) -> [CGPoint] {
        guard points.count > limit else { return points }
        let lengths = zip(points, points.dropFirst()).map { a, b in hypot(b.x - a.x, b.y - a.y) }
        let total = lengths.reduce(0, +)
        guard total > 0 else { return [points[0]] }
        var result = [points[0]]
        var start: CGFloat = 0, segment = 0
        for index in 1..<(limit - 1) {
            let target = total * CGFloat(index) / CGFloat(limit - 1)
            while segment < lengths.count - 1 && start + lengths[segment] < target {
                start += lengths[segment]
                segment += 1
            }
            let a = points[segment], b = points[segment + 1]
            let fraction = (target - start) / lengths[segment]
            result.append(CGPoint(x: a.x + fraction * (b.x - a.x), y: a.y + fraction * (b.y - a.y)))
        }
        result.append(points.last!)
        return result
    }
}
