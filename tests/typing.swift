import Foundation

@main
struct TestTyping {
    @MainActor
    static func main() async throws {
        let dictionary = KeyboardLexicon(url: URL(fileURLWithPath: CommandLine.arguments[1]))
        var state = KeyboardComposition()
        @MainActor func lookup(_ state: KeyboardComposition) async -> [KeyboardComposition.Choice] {
            let query = state.request!
            return await withCheckedContinuation { result in
                dictionary.lookup(query.input, mode: query.mode.rawValue) { found in
                    result.resume(returning: found.map {
                        .init(text: $0.text, reading: $0.reading, consumed: $0.consumed)
                    })
                }
            }
        }

        for key in "ni'hao" { precondition(state.append(String(key), as: .pinyin)) }
        let request = state.request!
        let words = await lookup(state)
        state.replaceSuggestions(words, for: request)
        precondition(state.select(state.choices.firstIndex { $0.text == "你" }!) == "你")
        precondition(state.raw == "hao")
        state.replaceSuggestions(words, for: request)
        precondition(state.choices.isEmpty && state.delimiter(" ") == nil)
        let rest = await lookup(state)
        state.replaceSuggestions(rest, for: state.request!)
        precondition(state.delimiter("。") == "好。")
        precondition(!state.active)

        for key in "64426" { precondition(state.append(String(key), as: .nine)) }
        let nine = await lookup(state)
        state.replaceSuggestions(nine, for: state.request!)
        precondition(state.delimiter(" ") == "你好")
        let follow = await lookup(state)
        state.replaceSuggestions(follow, for: state.request!)
        precondition(state.select(0) == "吗")
        state.clear()

        // Switching fields invalidates both queued work and posted callbacks.
        dictionary.lookup("nihao", mode: 0) { _ in fatalError("stale candidate") }
        dictionary.close()
        for key in "Helo" { precondition(state.append(String(key), as: .english)) }
        let suggestion = await lookup(state)
        state.replaceSuggestions(suggestion, for: state.request!)
        var explicit = state
        precondition(explicit.select(0) == "Hello")
        precondition(state.delimiter(" ") == "Helo ")
        precondition(state.append("x", as: .pinyin) && state.erase() && !state.active)
        dictionary.close()

        checkTraceDelivery()
        checkGestureLayouts()
        try checkPreferences()

        var keyboard = TypingLayout()
        keyboard.chinese = .nine
        precondition(keyboard.rows()[0][1].action == .letter("2"))
        keyboard.field = .email
        precondition(keyboard.rows().last!.contains { $0.action == .write("@") })
        keyboard.field = .decimal
        precondition(keyboard.rows().joined().contains { $0.action == .write("0") })
        keyboard.field = .text
        keyboard.page = .emoji(1)
        precondition(keyboard.rows().joined().contains { $0.action == .write("👍") })
        print("Keyboard selection, field reset, layouts, gesture delivery and local preference checks passed")
    }

    static func checkTraceDelivery() {
        typealias Mode = KeyboardComposition.Mode
        precondition(Mode.wubi.rawValue == 4 && Mode.glide.rawValue == 5 && Mode.handwriting.rawValue == 6)
        var state = KeyboardComposition()
        for key in "wqiy" { precondition(state.append(String(key), as: .wubi)) }
        precondition(!state.append("x", as: .wubi) && !state.append("'", as: .wubi))
        state.replaceSuggestions([.init(text: "人", reading: "", consumed: 1),
                                  .init(text: "你", reading: "", consumed: 4)], for: state.request!)
        precondition(state.delimiter(" ") == "你")
        precondition(!state.glide("heelo", shift: .lower) && !state.glide("ab", shift: .lower))
        precondition(state.glide("helo", shift: .once))
        precondition(state.request?.input == "helo")
        state.replaceSuggestions([.init(text: "he", reading: "", consumed: 2),
                                  .init(text: "hello", reading: "", consumed: 4)], for: state.request!)
        precondition(state.delimiter(" ") == nil && state.delimiter(".") == nil)
        var canceled = state
        precondition(canceled.literal() == "" && !canceled.active)
        precondition(state.select(0) == "Hello" && !state.active)
        precondition(!state.addStroke([]) && !state.addStroke([CGPoint(x: -1, y: 0)]))
        let bend = (0...100).map { CGPoint(x: Double($0) / 100, y: 0) } + [CGPoint(x: 1, y: 1)]
        precondition(state.addStroke(bend))
        let first = state.request!
        var sparse = Handwriting()
        precondition(sparse.add([CGPoint(x: 0, y: 0), CGPoint(x: 1, y: 0), CGPoint(x: 1, y: 1)]))
        precondition(sparse.encoded == first.input)
        precondition(first.input.hasPrefix("aa") && first.input.hasSuffix("zz") && (first.input.contains("ya") || first.input.contains("za")))
        precondition(state.addStroke([CGPoint(x: 0, y: 0)]) && state.request!.input.hasSuffix("/aa"))
        state.replaceSuggestions([.init(text: "旧", reading: "", consumed: first.input.count)], for: first)
        precondition(state.choices.isEmpty && state.erase() && state.request == first)
        precondition(state.delimiter("。") == nil)
        canceled = state
        precondition(canceled.literal(" ") == "" && canceled.ink.strokes.isEmpty)
        for _ in 1..<40 { precondition(state.addStroke(bend)) }
        let drawing = state.request!
        precondition(!state.addStroke([CGPoint(x: 0, y: 0)]) && drawing.input.utf8.count <= 1024)
        precondition(drawing.input.split(separator: "/").count == 40 && Mode.handwriting.accepts(drawing.input))
        for invalid in ["a", "/aa", "aa/", "aa//zz", "a0", String(repeating: "aa/", count: 40) + "aa"] {
            precondition(!Mode.handwriting.accepts(invalid))
        }
        state.replaceSuggestions([.init(text: "字", reading: "", consumed: drawing.input.count)], for: drawing)
        precondition(state.delimiter(" ") == nil && state.select(0) == "字" && state.ink.strokes.isEmpty)
    }

    static func checkGestureLayouts() {
        var keyboard = TypingLayout()
        keyboard.chinese = .wubi
        let wubi = keyboard.rows().joined().map(\.action)
        precondition(wubi.contains(.letter("w")) && !wubi.contains(.letter("'")))
        keyboard.chinese = .handwriting
        keyboard.composing = true
        let pad = keyboard.rows().joined().map(\.action)
        precondition(keyboard.handwriting && pad.contains(.undoStroke) && pad.contains(.discard))
        precondition(!pad.contains(.enter) && pad.contains(.language))
        keyboard.english = true
        keyboard.englishMode = .glide
        precondition(keyboard.gliding && !keyboard.handwriting)
        precondition(keyboard.rows().last?.last?.action == .discard)
        keyboard.field = .ascii
        precondition(!keyboard.gliding && !keyboard.handwriting)
        keyboard.field = .text
        keyboard.page = .symbols(false)
        precondition(!keyboard.gliding)

        for pitch: CGFloat in [27, 42, 83] {
            let row = Array("qwertyuiop")
            func key(_ point: CGPoint) -> String? {
                let column = Int(point.x / pitch)
                return row.indices.contains(column) ? String(row[column]) : nil
            }
            var loop = GlideTrace(key: "p", at: CGPoint(x: pitch * 9.5, y: 0), pitch: pitch)
            loop.move(to: CGPoint(x: pitch * 8.5, y: 0), keyAt: key)
            loop.move(to: CGPoint(x: pitch * 9.5, y: 0), keyAt: key)
            precondition(loop.result == .glide("pop"))
            var trace = GlideTrace(key: "Q", at: CGPoint(x: pitch / 2, y: 0), pitch: pitch)
            trace.move(to: CGPoint(x: pitch * 0.8, y: 2), keyAt: key)
            precondition(trace.result == .letter("Q"))
            trace.move(to: CGPoint(x: pitch * 1.5, y: 0), keyAt: key)
            precondition(trace.result == nil)
            trace.move(to: CGPoint(x: pitch * 4.5, y: 0), keyAt: key)
            precondition(trace.result == .glide("qwert"))
            trace.move(to: CGPoint(x: pitch * 2.5, y: 0), keyAt: key)
            precondition(trace.result == .glide("qwertre"))
            for _ in 0..<8 {
                trace.move(to: CGPoint(x: pitch * 9.5, y: 0), keyAt: key)
                trace.move(to: CGPoint(x: pitch / 2, y: 0), keyAt: key)
            }
            precondition(trace.result == nil)
        }
    }

    static func checkPreferences() throws {
        typealias Choice = KeyboardComposition.Choice
        typealias Setting = LearningField.Setting
        func allowed(_ correction: Setting?, spelling: Setting? = .standard,
                     prediction: Setting? = .standard, secure: Bool? = false,
                     ordinary: Bool = true, unmarked: Bool = true) -> Bool {
            LearningField(ordinaryText: ordinary, secure: secure, unmarked: unmarked, correction: correction,
                          spelling: spelling, prediction: prediction).permitsRanking
        }
        precondition(allowed(.yes) && allowed(.standard, prediction: .yes))
        precondition(!allowed(.standard) && !allowed(nil) && !allowed(.yes, prediction: nil))
        precondition(!allowed(.yes, spelling: .no) && !allowed(.no, prediction: .yes))
        precondition(!allowed(.yes, prediction: .no) && !allowed(.yes, secure: nil))
        precondition(!allowed(.yes, secure: true) && !allowed(.yes, ordinary: false) && !allowed(.yes, unmarked: false))

        let root = URL(fileURLWithPath: CommandLine.arguments[0]).deletingLastPathComponent()
            .appendingPathComponent(UUID().uuidString)
        let files = FileManager.default
        try files.createDirectory(at: root, withIntermediateDirectories: false)
        defer { try? files.removeItem(at: root) }
        func snapshots() throws -> [URL] { try files.contentsOfDirectory(at: root, includingPropertiesForKeys: nil) }
        let preferences = LocalWordPreferences(directory: root)
        let items = [Choice(text: "你好", reading: "nihao", consumed: 5),
                     Choice(text: "你", reading: "ni", consumed: 2),
                     Choice(text: "拟好", reading: "nihao", consumed: 5)]
        try preferences.recordTap(items[2], allowed: true)
        precondition(!preferences.enabled && preferences.ranked(items, allowed: true) == items)
        try preferences.setEnabled(true)
        try preferences.recordTap(items[2], allowed: false)
        var state = KeyboardComposition()
        for c in "nihao" { precondition(state.append(String(c), as: .pinyin)) }
        state.replaceSuggestions(preferences.ranked(items, allowed: true), for: state.request!)
        precondition(state.delimiter(" ") == "你好")
        let beforeTap = try snapshots()
        precondition(beforeTap.isEmpty)
        try preferences.recordTap(items[2], allowed: true)
        try preferences.recordTap(items[1], allowed: true)
        try preferences.recordTap(items[1], allowed: true)
        preferences.unload()
        precondition(preferences.ranked(items, allowed: false) == items)
        precondition(preferences.ranked(items, allowed: true) == [items[2], items[1], items[0]])
        let file = try snapshots().first!
        let data = try Data(contentsOf: file)
        for literal in ["你", "拟好", "nihao"] { precondition(data.range(of: Data(literal.utf8)) == nil) }
        for index in 0..<270 {
            try preferences.recordTap(Choice(text: "word-\(index)", reading: "", consumed: 5), allowed: true)
        }
        let bytes = try Data(contentsOf: file)
        let stored = try JSONSerialization.jsonObject(with: bytes) as! [String: Any]
        precondition(bytes.count <= 16384 && (stored["counts"] as! [String: Int]).count == 256)
        try preferences.clear()
        precondition(!files.fileExists(atPath: file.path) && preferences.ranked(items, allowed: true) == items)
        try preferences.recordTap(items[2], allowed: true)
        try preferences.setEnabled(false)
        precondition(!preferences.enabled && !files.fileExists(atPath: file.path))
        precondition(preferences.ranked(items, allowed: true) == items)
    }
}
