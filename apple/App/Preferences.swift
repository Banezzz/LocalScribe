import Foundation

// Only these scalar controls can be remembered automatically.
extension Recipe {
    mutating func restore(_ defaults: UserDefaults, installed: Bool) {
        if let saved = defaults.string(forKey: "speech.profile"), let value = SpeechProfile(rawValue: saved) {
            speech = value
        }
        if let saved = defaults.string(forKey: "speech.language"), Self.languages.contains(where: { $0.0 == saved }) {
            language = saved
        }
        if let n = defaults.object(forKey: "speech.mode") as? Int, Self.modes.indices.contains(n) { mode = n }
        if let n = defaults.object(forKey: "editor.preset") as? Int, (1...Self.presets.count).contains(n) {
            preset = n
        }
        engine = installed && defaults.object(forKey: "editor.device") as? Bool != false ? .device : .plain
    }

    func remember(changesFrom old: Recipe, defaults: UserDefaults) {
        if speech != old.speech { defaults.set(speech.rawValue, forKey: "speech.profile") }
        if language != old.language { defaults.set(language, forKey: "speech.language") }
        if mode != old.mode { defaults.set(mode, forKey: "speech.mode") }
        if preset != old.preset { defaults.set(preset, forKey: "editor.preset") }
        if engine != old.engine && engine != .server { defaults.set(engine == .device, forKey: "editor.device") }
    }
}

// Explicit opt-in file, never in the extension's shared group.
struct PersonalRules: Codable {
    let dictionary: String
    let apps: [String: Int]
    var style: String?

    private static var file: URL {
        ModelKind.speech.file.deletingLastPathComponent().appendingPathComponent("rules.json")
    }

    static func read() throws -> Self? {
        guard FileManager.default.fileExists(atPath: file.path) else { return nil }
        return try JSONDecoder().decode(Self.self, from: Data(contentsOf: file))
    }

    func save() throws {
        var root = Self.file.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        var options = URLResourceValues()
        options.isExcludedFromBackup = true
        try root.setResourceValues(options)
        try JSONEncoder().encode(self).write(to: Self.file, options: [.atomic, .completeFileProtection])
    }

    static func remove() throws {
        if FileManager.default.fileExists(atPath: file.path) { try FileManager.default.removeItem(at: file) }
    }
}

enum ModelCache {
    static let queue = DispatchQueue(label: "org.localscribe.speech", qos: .userInitiated)
    #if os(macOS)
    static let initial = true
    #else
    static let initial = false
    #endif

    static func configure(_ enabled: Bool) {
        queue.async {
            let manager = FileManager.default
            let root = manager.urls(for: .cachesDirectory, in: .userDomainMask)[0]
                .appendingPathComponent("org.localscribe.speech", isDirectory: true)
            if (try? manager.createDirectory(at: root, withIntermediateDirectories: true,
                                             attributes: [.posixPermissions: 0o700])) != nil {
                _ = ls_cache_directory(root.path)
            }
            ls_set_warm(enabled ? 1 : 0)
        }
    }

    static func release() {
        queue.async { ls_unload() }
    }
}
