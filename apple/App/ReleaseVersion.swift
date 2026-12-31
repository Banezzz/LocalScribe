import Foundation

struct ReleaseVersion: Comparable {
    private let parts: [Int]
    private let preview: Int?

    init?(_ tag: String) {
        let version = tag.hasPrefix("v") ? String(tag.dropFirst()) : tag
        let split = version.components(separatedBy: "-preview.")
        guard (1...2).contains(split.count) else { return nil }
        let fields = split[0].components(separatedBy: ".")
        guard fields.count == 3, (fields + split.dropFirst()).allSatisfy({
            !$0.isEmpty && $0.utf8.allSatisfy { (48...57).contains($0) } && Int($0) != nil
        }) else { return nil }
        parts = fields.compactMap { Int($0) }
        preview = split.count == 2 ? Int(split[1]) : nil
    }

    static func < (lhs: Self, rhs: Self) -> Bool {
        if lhs.parts != rhs.parts { return lhs.parts.lexicographicallyPrecedes(rhs.parts) }
        if let n = lhs.preview { return rhs.preview.map { n < $0 } ?? true }
        return false
    }
}
