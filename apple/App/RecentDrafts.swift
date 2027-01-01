// Main-app opt-in only. Exclude microphone previews, unconfirmed suggestions
// and keyboard results. Leaving the process always discards the shelf.
struct RecentDrafts {
    var enabled = false {
        didSet { if !enabled { clear() } }
    }

    private(set) var entries: [String] = []

    mutating func note(_ text: String) {
        guard enabled, !text.isEmpty, entries.first != text else { return }
        entries.removeAll { $0 == text }
        entries.insert(text, at: 0)
        if entries.count > 10 { entries.removeLast() }
    }

    func previous(to current: String) -> String? {
        entries.first { $0 != current }
    }

    // A button may outlive the row that created it. Never restore a stale
    // snapshot after clearing, disabling history or evicting an older item.
    mutating func restore(_ entry: String, replacing current: String) -> String? {
        guard enabled, entry != current, entries.contains(entry) else { return nil }
        note(current)
        note(entry)
        return entry
    }

    mutating func clear() { entries.removeAll() }
}
