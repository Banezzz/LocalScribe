import CryptoKit
import Darwin
import Foundation

// Only these envelopes cross the process boundary. Neither audio nor a private
// key leaves its owner. A new ticket invalidates every earlier start request.
struct KeyboardBridge {
    enum Action: String, Codable { case start, stop, cancel }
    enum Phase: String, Codable { case idle, listening, processing, finished, failed }

    enum Delivery: Codable, Equatable {
        case preview(String)
        case insert(String)
        case review(source: String, candidate: String?, reason: String)
        case verification(initial: String, verified: String, reason: String)
        case rejected(String)

        struct Choices {
            let first: String
            let second: String
            let reason: String
            let speech: Bool
        }

        var choices: Choices? {
            switch self {
            case let .review(source, candidate, reason):
                return Choices(first: source, second: candidate ?? "", reason: reason, speech: false)
            case let .verification(initial, verified, reason):
                return Choices(first: initial, second: verified, reason: reason, speech: true)
            default: return nil
            }
        }
    }

    // The host chooses the execution engine once per session. A keyboard
    // command can only bypass it or select one of its public preset names.
    struct Menu: Codable, Equatable {
        let session: UUID
        let labels: [String]
        let initial: Int
        let profile: String
        let verifies: Bool
        let deadline: TimeInterval

        // Never renew the microphone lease from the extension. A new take
        // must have room both for speaking and for local processing/review.
        static let minimumStart = 20
        static let finishReserve = 10

        func canStart(at uptime: TimeInterval = ProcessInfo.processInfo.systemUptime) -> Bool {
            remaining(at: uptime) > Self.minimumStart
        }

        func remaining(at uptime: TimeInterval = ProcessInfo.processInfo.systemUptime) -> Int {
            Int(ceil(min(180, max(0, deadline - uptime))))
        }

        init(labels: [String] = ["仅转录"], initial: Int = 0,
             profile: String = "经典", verifies: Bool = false,
             deadline: TimeInterval = ProcessInfo.processInfo.systemUptime + 180) {
            self.session = UUID()
            self.labels = labels
            self.initial = labels.indices.contains(initial) ? initial : 0
            self.profile = profile
            self.verifies = verifies
            self.deadline = deadline
        }
    }

    struct Command: Codable {
        let ticket: UUID
        let request: UUID
        let publicKey: Data
        let action: Action
        let timestamp: Date
        var preset: Int = 0
    }

    struct Status: Codable {
        let ticket: UUID
        let request: UUID?
        let phase: Phase
        let response: Envelope?
        let timestamp: Date
        let menu: Menu
        let responseExpiry: Date?

        func responseSeconds(at date: Date = Date(), uptime: TimeInterval = ProcessInfo.processInfo.systemUptime) -> Int {
            guard let responseExpiry else { return 0 }
            let interval = responseExpiry.timeIntervalSince(date)
            guard interval > 0, interval <= 30 else { return 0 }
            return min(menu.remaining(at: uptime), Int(ceil(interval)))
        }
    }

    struct Envelope: Codable {
        let publicKey: Data
        let ciphertext: Data
    }

    typealias PrivateKey = Curve25519.KeyAgreement.PrivateKey

    private static func derive(_ key: PrivateKey, peer: Data, request: UUID) throws -> SymmetricKey {
        let other = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: peer)
        let secret = try key.sharedSecretFromKeyAgreement(with: other)
        return secret.hkdfDerivedSymmetricKey(
            using: SHA256.self, salt: Data(request.uuidString.utf8),
            sharedInfo: Data("LocalScribe/keyboard/v1".utf8), outputByteCount: 32)
    }

    static func seal(_ delivery: Delivery, for command: Command) throws -> Envelope {
        let sender = PrivateKey()
        let key = try derive(sender, peer: command.publicKey, request: command.request)
        let box = try AES.GCM.seal(JSONEncoder().encode(delivery), using: key,
                                   authenticating: Data(command.ticket.uuidString.utf8))
        guard let combined = box.combined else { throw CocoaError(.coderInvalidValue) }
        return Envelope(publicKey: sender.publicKey.rawRepresentation, ciphertext: combined)
    }

    static func decrypt(_ response: Envelope, key: PrivateKey, request: UUID, ticket: UUID) throws -> Delivery {
        let derived = try derive(key, peer: response.publicKey, request: request)
        let box = try AES.GCM.SealedBox(combined: response.ciphertext)
        let bytes = try AES.GCM.open(box, using: derived, authenticating: Data(ticket.uuidString.utf8))
        return try JSONDecoder().decode(Delivery.self, from: bytes)
    }

    // Different writers for the two files. Atomic replacement prevents torn reads.
    private let commands: URL
    private let status: URL

    init?() {
        let manager = FileManager.default
        guard let group = Bundle.main.object(forInfoDictionaryKey: "LocalScribeGroup") as? String,
              !group.isEmpty, let root = manager.containerURL(forSecurityApplicationGroupIdentifier: group)
        else { return nil }
        self.init(cache: root.appendingPathComponent("Library/Caches/LocalScribeKeyboard", isDirectory: true))
    }

    init?(cache: URL) {
        do {
            try FileManager.default.createDirectory(at: cache, withIntermediateDirectories: true)
        } catch { return nil }
        commands = cache.appendingPathComponent("command")
        status = cache.appendingPathComponent("state")
    }

    private func recent<T: Decodable>(_ url: URL, timestamp: KeyPath<T, Date>) -> T? {
        guard let data = try? Data(contentsOf: url), data.count < 512 * 1024,
              let value = try? JSONDecoder().decode(T.self, from: data)
        else { return nil }
        let age = Date().timeIntervalSince(value[keyPath: timestamp])
        return (0...1.6).contains(age) ? value : nil
    }

    func readCommand() -> Command? { recent(commands, timestamp: \Command.timestamp) }
    func readStatus() -> Status? { recent(status, timestamp: \Status.timestamp) }

    func send(_ value: Command) throws {
        try JSONEncoder().encode(value).write(to: commands, options: [.atomic, .completeFileProtection])
        BridgePulse.Direction.command.post()
    }

    func publish(_ value: Status) throws {
        try JSONEncoder().encode(value).write(to: status, options: [.atomic, .completeFileProtection])
        BridgePulse.Direction.status.post()
    }

    func clear() {
        try? FileManager.default.removeItem(at: status)
        try? FileManager.default.removeItem(at: commands)
    }
}

/// Darwin notifications carry no audio, text, file names or session identifiers.
/// A pulse only schedules a fresh read of the protected App Group state.
final class BridgePulse {
    enum Direction: String {
        case command = "org.localscribe.keyboard.command"
        case status = "org.localscribe.keyboard.status"

        func post() { _ = notify_post(rawValue) }
    }
    private var token: Int32 = -1
    init(_ direction: Direction, callback: @escaping @MainActor () -> Void) {
        let result = notify_register_dispatch(direction.rawValue, &token, .main) { _ in
            Task { @MainActor in callback() }
        }
        if result != 0 { token = -1 }
    }
    deinit { if token >= 0 { notify_cancel(token) } }
}

// Local input policy only. A touch ending before the host acknowledged
// Start must cancel, never trigger an independent Start on a later poll.
struct SpaceDictation {
    enum Outcome { case wait, cancel, stop, collect }
    let startY: CGFloat

    func outcome(y: CGFloat, released: Bool, phase: KeyboardBridge.Phase) -> Outcome {
        if startY - y >= 40 { return .cancel }
        guard released else { return .wait }
        switch phase {
        case .idle, .failed: return .cancel
        case .listening: return .stop
        case .processing, .finished: return .collect
        }
    }
}
