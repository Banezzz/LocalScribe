import Foundation

@MainActor @main
struct KeyboardCheck {
    static func main() throws {
        let press = SpaceDictation(startY: 100)
        precondition(press.outcome(y: 85, released: false, phase: .listening) == .wait)
        precondition(press.outcome(y: 60, released: false, phase: .listening) == .cancel)
        precondition(press.outcome(y: 59, released: true, phase: .finished) == .cancel)
        precondition(press.outcome(y: 90, released: true, phase: .idle) == .cancel)
        precondition(press.outcome(y: 110, released: true, phase: .listening) == .stop)
        precondition(press.outcome(y: 100, released: false, phase: .finished) == .wait)
        precondition(press.outcome(y: 100, released: true, phase: .processing) == .collect)
        precondition(press.outcome(y: 100, released: true, phase: .finished) == .collect)
        let session = KeyboardBridge.Menu(deadline: 200)
        precondition(session.remaining(at: 20) == 180)
        precondition(session.remaining(at: 199.8) == 1)
        precondition(session.remaining(at: 200) == 0 && session.remaining(at: 201) == 0)
        let root = URL(fileURLWithPath: CommandLine.arguments[1]).appendingPathComponent(UUID().uuidString)
        let bridge = KeyboardBridge(cache: root)!
        defer { try? FileManager.default.removeItem(at: root) }
        var events: [String] = []
        var presets: [Int] = []
        let host = KeyboardChannel(onStart: { presets.append($0); events.append("start"); return true },
                                   onStop: { reason in
                                       events.append(reason == .requested ? "stop" : "reserve")
                                   }, onCancel: { events.append("cancel") })
        host.open(bridge)
        let ticket = bridge.readStatus()!.ticket
        let key = KeyboardBridge.PrivateKey()
        let id = UUID()
        func send(_ action: KeyboardBridge.Action, ticket: UUID, preset: Int = 0) throws {
            try bridge.send(.init(ticket: ticket, request: id, publicKey: key.publicKey.rawRepresentation,
                                  action: action, timestamp: Date(), preset: preset))
            host.poll()
        }
        try send(.start, ticket: ticket, preset: 1)
        precondition(events.isEmpty && bridge.readStatus()?.phase == .idle)
        try send(.start, ticket: ticket)
        host.preview("unfinished sentence")
        let partial = bridge.readStatus()!
        let ciphertext = try JSONEncoder().encode(partial)
        precondition(partial.phase == .listening && ciphertext.range(of: Data("unfinished".utf8)) == nil)
        let preview = try KeyboardBridge.decrypt(partial.response!, key: key, request: id, ticket: ticket)
        precondition(preview == .preview("unfinished sentence"))
        try send(.stop, ticket: ticket)
        host.preview("late preview")
        precondition(bridge.readStatus()?.response == nil)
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
            let expires = status.responseExpiry!
            precondition(status.responseSeconds(at: expires.addingTimeInterval(-30)) == 30)
            precondition(status.responseSeconds(at: expires) == 0)
            precondition(status.responseSeconds(at: expires.addingTimeInterval(-20), uptime: status.menu.deadline - 3) == 3)
            let encoded = try JSONEncoder().encode(status)
            precondition(encoded.range(of: Data("Meeting".utf8)) == nil)
            let actual = try KeyboardBridge.decrypt(status.response!, key: key, request: id, ticket: fresh)
            precondition(actual == choice)
            let stale = try? KeyboardBridge.decrypt(status.response!, key: key, request: id, ticket: ticket)
            precondition(stale == nil)
            try send(.cancel, ticket: fresh)
            precondition(bridge.readStatus()?.response == nil)
        }
        host.open(bridge, menu: .init(profile: "精准", verifies: true))
        for pair in [(sentence,"Meeting at 4 PM"), (sentence,""), ("","Meeting at 5 PM")] {
            let fresh = bridge.readStatus()!
            precondition(fresh.menu.verifies && fresh.menu.profile == "精准")
            try send(.start, ticket: fresh.ticket)
            try send(.stop, ticket: fresh.ticket)
            host.finish(.verification(initial: pair.0, verified: pair.1, reason: "核对"))
            let status = bridge.readStatus()!
            let wire = try JSONEncoder().encode(status)
            precondition(wire.range(of: Data("Meeting".utf8)) == nil)
            let delivery = try KeyboardBridge.decrypt(status.response!, key: key, request: id, ticket: fresh.ticket)
            precondition(delivery.choices?.speech == true && delivery.choices?.first == pair.0
                         && delivery.choices?.second == pair.1)
            try send(.cancel, ticket: fresh.ticket)
            precondition(bridge.readStatus()?.response == nil)
        }
        host.open(bridge, menu: .init(labels: ["仅转录", "本机 · 自然整理"], initial: 1))
        let enabled = bridge.readStatus()!
        precondition(enabled.menu.initial == 1)
        try send(.start, ticket: enabled.ticket, preset: 1)
        precondition(presets.last == 1)
        try send(.stop, ticket: enabled.ticket, preset: 0)
        precondition(events.last == "cancel" && bridge.readStatus()?.phase == .idle)
        try send(.start, ticket: bridge.readStatus()!.ticket)
        precondition(presets.last == 0)
        host.close()
        precondition(bridge.readStatus() == nil && bridge.readCommand() == nil)
        let beforeExpiry = events
        host.open(bridge, menu: .init(deadline: -1))
        try send(.start, ticket: bridge.readStatus()!.ticket)
        precondition(events == beforeExpiry && bridge.readStatus() == nil)
        var clock: TimeInterval = 180
        var timeline: [String] = []
        let timed = KeyboardChannel(onStart: { _ in timeline.append("start"); return true },
                                    onStop: { timeline.append($0 == .requested ? "stop" : "reserve") },
                                    onCancel: { timeline.append("cancel") }, uptime: { clock })
        func start(_ ticket: UUID) throws {
            try bridge.send(.init(ticket: ticket, request: id, publicKey: key.publicKey.rawRepresentation,
                                  action: .start, timestamp: Date()))
            timed.poll()
        }
        timed.open(bridge, menu: session)
        let late = bridge.readStatus()!.ticket
        try start(late)
        precondition(timeline.isEmpty && bridge.readStatus()?.phase == .idle, "Late keyboard start")
        clock = 200
        timed.poll()
        precondition(bridge.readStatus() == nil && bridge.readCommand() == nil)

        // Explicit re-open gets a new ticket. A request from the old
        // keyboard may not be replayed even if its heartbeat is still fresh.
        timed.open(bridge, menu: .init(deadline: 225))
        try start(late)
        precondition(timeline.isEmpty)
        let reopened = bridge.readStatus()!.ticket
        try start(reopened)
        clock = 205
        timed.poll()
        precondition(timeline == ["start"] && bridge.readStatus()?.phase == .listening)
        clock = 215
        timed.poll()
        timed.poll()
        precondition(timeline == ["start", "reserve"] && bridge.readStatus()?.phase == .processing)
        timed.finish(.review(source: sentence, candidate: nil, reason: "Check partial transcript"))
        let limited = bridge.readStatus()!
        precondition(limited.phase == .finished && limited.responseSeconds(uptime: clock) == 10)
        clock = 225
        timed.poll()
        precondition(bridge.readStatus() == nil && bridge.readCommand() == nil)
        precondition(limited.responseSeconds(uptime: clock) == 0)

        // An interrupted job that overruns the reserve cannot publish later.
        timed.open(bridge, menu: .init(deadline: 250))
        try start(bridge.readStatus()!.ticket)
        clock = 240
        timed.poll()
        clock = 250
        timed.poll()
        timed.finish(.insert("Too late"))
        precondition(Array(timeline.suffix(3)) == ["start", "reserve", "cancel"])
        precondition(bridge.readStatus() == nil && bridge.readCommand() == nil)
        print("Keyboard message flow, late starts, early stop, stale request and cleanup passed")
    }
}
