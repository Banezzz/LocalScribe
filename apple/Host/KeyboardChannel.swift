import Foundation

/// Lives only in the containing app. The audio owner opens this channel after
/// starting its user-authorized session and closes it on expiry or interruption.
@MainActor
final class KeyboardChannel {
    private let onStart: (Int) -> Bool
    private var menu = KeyboardBridge.Menu()
    enum StopReason { case requested, sessionEnding }

    private let uptime: () -> TimeInterval
    private let onStop: (StopReason) -> Void
    private let onCancel: () -> Void
    private var bridge: KeyboardBridge?
    private var timer: Timer?
    private var pulse: BridgePulse?
    private var ticket = UUID()
    private var current: KeyboardBridge.Command?
    private var phase: KeyboardBridge.Phase = .idle
    private var response: KeyboardBridge.Envelope?
    private var completed: Date?
    private var responseLifetime: TimeInterval = 2
    private var lastHeartbeat = Date.distantPast

    init(onStart: @escaping (Int) -> Bool, onStop: @escaping (StopReason) -> Void, onCancel: @escaping () -> Void,
         uptime: @escaping () -> TimeInterval = { ProcessInfo.processInfo.systemUptime }) {
        self.uptime = uptime
        self.onStart = onStart
        self.onStop = onStop
        self.onCancel = onCancel
    }

    deinit { timer?.invalidate() }

    func open(_ transport: KeyboardBridge? = KeyboardBridge(), menu: KeyboardBridge.Menu = .init()) {
        close()
        guard let bridge = transport else { return }
        self.bridge = bridge
        self.menu = menu
        bridge.clear()
        pulse = BridgePulse(.command) { [weak self] in self?.poll() }
        let clock = Timer(timeInterval: 0.3, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.poll() }
        }
        timer = clock
        RunLoop.main.add(clock, forMode: .common)
        publish()
    }

    func close() {
        timer?.invalidate()
        timer = nil
        pulse = nil
        bridge?.clear()
        bridge = nil
        reset()
    }

    func preview(_ text: String) {
        guard phase == .listening, let current, liveCommand()?.action == .start else { return }
        response = try? KeyboardBridge.seal(.preview(String(text.suffix(28))), for: current)
        publish()
    }

    // The owner discards results from any job that received onCancel.
    func finish(_ delivery: KeyboardBridge.Delivery?) {
        guard phase == .listening || phase == .processing, let current else { return }
        guard liveCommand() != nil else { reset(); return }
        responseLifetime = 2
        response = nil
        if let delivery {
            if delivery.choices != nil { responseLifetime = 30 }
            response = try? KeyboardBridge.seal(delivery, for: current)
        }
        phase = response == nil ? .failed : .finished
        completed = Date()
        publish()
    }

    private func reset() {
        let cancel = phase == .listening || phase == .processing
        phase = .idle
        ticket = UUID()
        current = nil
        completed = nil
        response = nil
        if cancel { onCancel() }
        publish()
    }

    private func liveCommand() -> KeyboardBridge.Command? {
        guard menu.remaining(at: uptime()) > 0, let current, let command = bridge?.readCommand(), command.ticket == ticket,
              command.request == current.request, command.publicKey == current.publicKey,
              command.preset == current.preset, command.action != .cancel else { return nil }
        return command
    }

    func poll() {
        guard let bridge else { return }
        guard menu.remaining(at: uptime()) > 0 else { close(); return }
        if phase == .idle {
            if menu.canStart(at: uptime()), let command = bridge.readCommand(), command.ticket == ticket,
               command.action == .start, command.publicKey.count == 32,
               menu.labels.indices.contains(command.preset) {
                current = command
                phase = .listening
                if !onStart(command.preset), current != nil {
                    phase = .failed
                    completed = Date()
                }
                publish()
            }
        } else {
            // A dead extension cannot maintain its lease. Discard its audio or
            // result even when the keyboard did not get viewWillDisappear.
            guard let command = liveCommand() else { reset(); return }
            let expiring = menu.remaining(at: uptime()) <= KeyboardBridge.Menu.finishReserve
            if phase == .listening && (command.action == .stop || expiring) {
                phase = .processing
                response = nil
                publish()
                if phase == .processing { onStop(command.action == .stop ? .requested : .sessionEnding) }
            }
            if let completed, !(0..<responseLifetime).contains(Date().timeIntervalSince(completed)) {
                reset()
                return
            }
        }
        if Date().timeIntervalSince(lastHeartbeat) >= 0.5 { publish() }
    }

    private func publish() {
        guard let bridge else { return }
        lastHeartbeat = Date()
        do {
            try bridge.publish(.init(ticket: ticket, request: current?.request, phase: phase,
                                     response: response, timestamp: lastHeartbeat, menu: menu,
                                     responseExpiry: completed?.addingTimeInterval(responseLifetime)))
        } catch {
            // Fail closed on a locked or inaccessible group container.
            close()
        }
    }
}
