import CoreGraphics
import Foundation

struct TypingLayout: Equatable {
    enum Field { case text, ascii, url, email, numeric, decimal, phone }
    enum Page: Equatable { case letters, symbols(Bool), emoji(Int) }
    enum Chinese: String, CaseIterable {
        case pinyin = "拼音", nine = "九键", wubi = "五笔", handwriting = "手写"
        var mode: KeyboardComposition.Mode {
            switch self {
            case .pinyin: return .pinyin
            case .nine: return .nine
            case .wubi: return .wubi
            case .handwriting: return .handwriting
            }
        }
    }
    enum English: String, CaseIterable {
        case completion = "补全", direct = "直输", glide = "滑行"
    }
    enum Shift { case lower, once, locked }
    enum Action: Equatable {
        case letter(String), write(String), shift, backspace, space, enter
        case language, page(Page)
        case pen([CGPoint]), undoStroke, discard, glide(String)
    }

    struct Key {
        let title: String
        let action: Action
        let weight: Double
        let label: String
        init(_ title: String, _ action: Action, _ weight: Double = 1, spoken: String? = nil) {
            self.title = title
            self.action = action
            self.weight = weight
            self.label = spoken ?? title
        }
    }

    var field: Field = .text
    var page: Page = .letters
    var shift: Shift = .lower
    var english = false
    var chinese: Chinese = .pinyin
    var englishMode: English = .completion
    var composing = false
    var returnLabel = "换行"

    var numeric: Bool { field == .numeric || field == .decimal || field == .phone }
    var latin: Bool { english || field != .text }
    var keypad: Bool { chinese == .nine && !latin }
    var handwriting: Bool { !latin && page == .letters && chinese == .handwriting }
    var gliding: Bool { english && field == .text && page == .letters && englishMode == .glide }
    var name: String { english ? englishMode.rawValue : chinese.rawValue }
    private var back: Key { Key("⌫", .backspace, 1.4, spoken: "退格，长按连续删除") }
    private var enter: Key {
        if composing && (handwriting || gliding) { return Key("取消", .discard, 1.65) }
        return Key(composing ? "原样" : returnLabel, .enter, 1.65,
                   spoken: composing ? "插入原始拼写" : returnLabel)
    }

    private func characters(_ text: String) -> [Key] {
        text.map { Key(String($0), .write(String($0))) }
    }

    private var bottom: [Key] {
        let symbols = Key("123", .page(.symbols(false)), 1.25, spoken: "数字和符号")
        let letters = Key(latin ? "ABC" : chinese.rawValue, .page(.letters), 1.25, spoken: "返回字母键盘")
        var keys = [page == .letters ? symbols : letters]
        if field == .text {
            keys.append(Key(latin ? "中" : "英", .language, 1.1, spoken: latin ? "切换中文" : "切换英文"))
        }
        let left = field == .email ? "@" : field == .url ? "/" : latin ? "," : "，"
        let right = latin ? "." : "。"
        let spaceTitle = composing && (handwriting || gliding) ? "请点候选" :
            (composing && !latin ? "选词" : "空格")
        keys += [Key(left, .write(left)), Key(spaceTitle, .space, 3.2), Key(right, .write(right)), enter]
        return keys
    }

    private func numberRows() -> [[Key]] {
        let sign = field == .phone ? "+" : "-"
        let separator = field == .phone ? "#" : Locale.current.decimalSeparator ?? "."
        let alt = field == .phone ? "*" : field == .decimal ? (separator == "." ? "," : ".") : " "
        return [
            characters("123") + [back],
            characters("456") + [Key(sign, .write(sign), 1.4)],
            characters("789") + [Key(separator, .write(separator), 1.4)],
            [Key(alt == " " ? "空格" : alt, .write(alt)), Key("0", .write("0")),
             Key("00", .write("00")), Key(returnLabel, .enter, 1.4)]
        ]
    }

    private func nineRows() -> [[Key]] {
        let names = ["分隔", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ"]
        let keys = names.enumerated().map { index, letters in
            index == 0 ? Key("′ 分隔", .letter("'"), spoken: "拼音分隔")
                : Key("\(index + 1)  \(letters)", .letter(String(index + 1)))
        }
        return [Array(keys[0..<3]) + [Key("⌫", .backspace, 0.7, spoken: "退格")],
                Array(keys[3..<6]) + [Key("？", .write("？"), 0.7)],
                Array(keys[6..<9]) + [Key("！", .write("！"), 0.7)], bottom]
    }

    private func letterRows() -> [[Key]] {
        if keypad { return nineRows() }
        if handwriting {
            return [[Key("撤笔", .undoStroke)], [Key("清空", .discard)], [back], bottom]
        }
        func row(_ value: String) -> [Key] {
            (shift == .lower || !latin ? value : value.uppercased()).map { Key(String($0), .letter(String($0))) }
        }
        let first = latin
            ? Key(shift == .locked ? "⇪" : "⇧", .shift, 1.35,
                  spoken: shift == .locked ? "关闭大写锁定" : "上档，双击锁定大写")
            : (chinese == .wubi ? Key("？", .write("？"), 1.35)
                : Key("′", .letter("'"), 1.35, spoken: "拼音分隔"))
        return [row("qwertyuiop"), row("asdfghjkl"), [first] + row("zxcvbnm") + [back], bottom]
    }

    private func symbolRows(_ second: Bool) -> [[Key]] {
        let top = second ? (latin ? "[]{}#%^*+=" : "【】「」#％^*＋＝") : "1234567890"
        let middle: String
        let lower: String
        if second {
            middle = latin ? "_\\|~<>€£¥•" : "_\\|～《》￥$…·"
            lower = latin ? "©@&\u{22}!?'" : "〈〉…—／℃✓"
        } else {
            middle = latin ? "-/:;()$&@\u{22}" : "-／：；（）¥&@、"
            lower = latin ? ".,?!'_%": "。？！“”‘’"
        }
        return [characters(top), characters(middle),
                [Key(second ? "123" : "#+=", .page(.symbols(!second)), 1.5, spoken: "另一页符号")]
                    + characters(lower) + [back], bottom]
    }

    static let emojiGroups = [
        ("笑脸", "😀😄😁😂🤣😅😊🥰😍😎🥹😭😢😤🤔🙃"),
        ("手势", "👍👎👏🙌🙏👌✌️🤝🤞💪👋🤟🫶🫡🤗🤷"),
        ("心情", "❤️🧡💛💚💙💜🖤🤍💔💕💯✨🎉🔥🌟💫"),
        ("自然", "🐶🐱🐼🐵🐥🦊🐰🐻🌞🌙🌈🍀🌻🌸☕️🍎"),
        ("常用", "✅❌⚠️❓📌📅🚀🎁💡⌚️📞💻📷✈️🏠🎵")
    ]

    func rows() -> [[Key]] {
        if numeric { return numberRows() }
        switch page {
        case .letters: return letterRows()
        case .symbols(let second): return symbolRows(second)
        case .emoji(let index):
            let icons = characters(Self.emojiGroups[index].1)
            let groups = Self.emojiGroups.enumerated().map { Key($1.0, .page(.emoji($0))) }
            return [groups + [Key("⌫", .backspace, spoken: "退格")],
                    Array(icons.prefix(8)), Array(icons.dropFirst(8)), bottom]
        }
    }
}

// Sample across sparse touch events so crossing a key between two events is
// equivalent to touching it. Small drifts stay taps, long invalid drags cancel.
struct GlideTrace {
    private let origin: CGPoint
    private let pitch: CGFloat
    private let tap: String
    private var previous: CGPoint
    private var reach: CGFloat = 0
    private var travel: CGFloat = 0
    private var letters: String
    private var invalid = false

    init(key: String, at point: CGPoint, pitch: CGFloat) {
        tap = key
        letters = key.lowercased()
        origin = point
        previous = point
        self.pitch = max(pitch, 1)
    }

    mutating func move(to point: CGPoint, keyAt: (CGPoint) -> String?) {
        guard !invalid else { return }
        reach = max(reach, hypot(point.x - origin.x, point.y - origin.y) / pitch)
        let dx = point.x - previous.x, dy = point.y - previous.y
        let length = hypot(dx, dy) / pitch
        travel += length
        let steps = max(1, Int(ceil(length * 5)))
        guard steps <= 128 else { invalid = true; return }
        for i in 1...steps {
            let t = CGFloat(i) / CGFloat(steps)
            let location = CGPoint(x: previous.x + t * dx, y: previous.y + t * dy)
            guard let letter = keyAt(location)?.lowercased(), !letters.hasSuffix(letter) else { continue }
            guard letters.count < 64 else { invalid = true; return }
            letters += letter
        }
        previous = point
    }

    var result: TypingLayout.Action? {
        guard !invalid else { return nil }
        if reach < 0.72 { return .letter(tap) }
        // A deliberate out-and-back like "pop" can stay within one key pitch.
        guard reach >= 1.2 || (reach >= 0.85 && travel >= 1.65),
              KeyboardComposition.Mode.glide.accepts(letters) else { return nil }
        return .glide(letters)
    }
}
