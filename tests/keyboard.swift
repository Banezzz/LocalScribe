import Foundation

@MainActor @main
struct KeyboardCheck {
    static func main() throws {
        let root = URL(fileURLWithPath: CommandLine.arguments[1]).appendingPathComponent(UUID().uuidString)
        let bridge = KeyboardBridge(cache: root)!
        defer { try? FileManager.default.removeItem(at: root) }
        var events: [String] = []
        let host = KeyboardChannel(onStart: { events.append("start"); return true },
                                   onStop: { events.append("stop") }, onCancel: { events.append("cancel") })
        host.open(bridge)
        let ticket = bridge.readStatus()!.ticket
        let key = KeyboardBridge.PrivateKey()
        let id = UUID()
        func send(_ action: KeyboardBridge.Action, ticket: UUID) throws {
            try bridge.send(.init(ticket: ticket, request: id, publicKey: key.publicKey.rawRepresentation,
                                  action: action, timestamp: Date()))
            host.poll()
        }
        try send(.start, ticket: ticket)
        try send(.stop, ticket: ticket)
        let sentence = "Meeting at 3 PM · 测试"
        host.finish(.insert(sentence))
        let reply = bridge.readStatus()!
        let value = try KeyboardBridge.decrypt(reply.response!, key: key, request: id, ticket: ticket)
        precondition(reply.phase == .finished && value == .insert(sentence) && events == ["start","stop"])
        try send(.cancel, ticket: ticket)
        try send(.start, ticket: ticket)
        precondition(bridge.readStatus()?.phase == .idle)
        let next = bridge.readStatus()!.ticket
        try send(.start, ticket: next)
        try send(.cancel, ticket: next)
        host.finish(.insert("Late result"))
        precondition(bridge.readStatus()?.response == nil && events == ["start","stop","start","cancel"])
        for candidate in ["Meeting at 4 PM", nil] {
            let fresh = bridge.readStatus()!.ticket
            try send(.start, ticket: fresh)
            try send(.stop, ticket: fresh)
            let choice = KeyboardBridge.Delivery.review(source: sentence, candidate: candidate, reason: "核对")
            host.finish(choice)
            let status = bridge.readStatus()!
            let encoded = try JSONEncoder().encode(status)
            precondition(encoded.range(of: Data("Meeting".utf8)) == nil)
            let actual = try KeyboardBridge.decrypt(status.response!, key: key, request: id, ticket: fresh)
            precondition(actual == choice)
            let stale = try? KeyboardBridge.decrypt(status.response!, key: key, request: id, ticket: ticket)
            precondition(stale == nil)
            try send(.cancel, ticket: fresh)
            precondition(bridge.readStatus()?.response == nil)
        }
        host.close()
        precondition(bridge.readStatus() == nil && bridge.readCommand() == nil)
        print("Keyboard message flow, stale request, cancellation and cleanup passed")
    }
}
