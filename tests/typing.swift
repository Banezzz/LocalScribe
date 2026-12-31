import Foundation

@main
struct TestTyping {
    @MainActor
    static func main() async {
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

        var keyboard = TypingLayout()
        keyboard.nine = true
        precondition(keyboard.rows()[0][1].action == .letter("2"))
        keyboard.field = .email
        precondition(keyboard.rows().last!.contains { $0.action == .write("@") })
        keyboard.field = .decimal
        precondition(keyboard.rows().joined().contains { $0.action == .write("0") })
        keyboard.field = .text
        keyboard.page = .emoji(1)
        precondition(keyboard.rows().joined().contains { $0.action == .write("👍") })
        print("Keyboard selection, field reset, typography and completion checks passed")
    }
}
