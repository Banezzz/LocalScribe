import UIKit

@MainActor
final class KeyboardViewController: UIInputViewController {
    private struct Job {
        let request = UUID()
        let key = KeyboardBridge.PrivateKey()
        let document: UUID
        let ticket: UUID
        let started = Date()
        var action: KeyboardBridge.Action = .start
    }

    private let titleLabel = UILabel()
    private let record = UIButton(type: .system)
    private let cancel = UIButton(type: .system)
    private var letters: [UIButton] = []
    private var capitalized = false
    private var bridge: KeyboardBridge?
    private var job: Job?
    private var timer: Timer?
    private var pulse: BridgePulse?
    private var heartbeat = Date.distantPast
    private var messageUntil = Date.distantPast
    private let accent = UIColor(red: 0.02, green: 0.42, blue: 0.38, alpha: 1)

    override func viewDidLoad() {
        super.viewDidLoad()
        let stack = UIStackView()
        stack.axis = .vertical
        stack.spacing = 5
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.backgroundColor = .secondarySystemBackground
        view.addSubview(stack)
        let height = view.heightAnchor.constraint(equalToConstant: 260)
        height.priority = .defaultHigh
        NSLayoutConstraint.activate([
            height,
            stack.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor, constant: 5),
            stack.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -5),
            stack.topAnchor.constraint(equalTo: view.topAnchor, constant: 5),
            stack.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -5)
        ])
        titleLabel.textAlignment = .center
        titleLabel.textColor = .secondaryLabel
        titleLabel.font = .systemFont(ofSize: 12, weight: .medium)
        titleLabel.adjustsFontSizeToFitWidth = true
        stack.addArrangedSubview(titleLabel)

        let bar = UIStackView(arrangedSubviews: [record, cancel])
        bar.spacing = 6
        record.layer.cornerRadius = 11
        record.setTitleColor(.white, for: .normal)
        record.titleLabel?.font = .systemFont(ofSize: 17, weight: .semibold)
        record.addTarget(self, action: #selector(toggle), for: .touchUpInside)
        cancel.setTitle("取消", for: .normal)
        cancel.tintColor = .label
        cancel.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        cancel.widthAnchor.constraint(greaterThanOrEqualToConstant: 55).isActive = true
        stack.addArrangedSubview(bar)
        var rows: [UIStackView] = []
        for characters in ["qwertyuiop", "asdfghjkl", "zxcvbnm"] {
            let row = UIStackView()
            row.spacing = 4
            row.distribution = .fillEqually
            for character in characters {
                let key = button(String(character))
                letters.append(key)
                row.addArrangedSubview(key)
            }
            rows.append(row)
            stack.addArrangedSubview(row)
        }
        let bottom = UIStackView()
        bottom.spacing = 4
        let globe = button("🌐")
        globe.accessibilityLabel = "切换键盘"
        globe.removeTarget(self, action: #selector(typeKey(_:)), for: .touchUpInside)
        globe.addTarget(self, action: #selector(handleInputModeList(from:with:)), for: .allTouchEvents)
        for key in [globe, button("⇧"), button("，"), button("空格"), button("。"), button("⌫"), button("换行")] {
            bottom.addArrangedSubview(key)
            if key.title(for: .normal) != "空格" {
                key.widthAnchor.constraint(equalTo: bottom.widthAnchor, multiplier: 0.118).isActive = true
            }
        }
        stack.addArrangedSubview(bottom)
        for row in rows + [bottom] {
            row.heightAnchor.constraint(equalTo: bar.heightAnchor).isActive = true
        }
        render(nil)
    }

    private func button(_ label: String) -> UIButton {
        let key = UIButton(type: .system)
        key.titleLabel?.font = .systemFont(ofSize: 17)
        key.titleLabel?.adjustsFontSizeToFitWidth = true
        key.layer.cornerRadius = 6
        key.backgroundColor = .systemBackground
        key.tintColor = .label
        key.setTitle(label, for: .normal)
        key.addTarget(self, action: #selector(typeKey(_:)), for: .touchUpInside)
        return key
    }

    @objc private func typeKey(_ key: UIButton) {
        endJob()
        guard let label = key.title(for: .normal) else { return }
        switch label {
        case "⌫": textDocumentProxy.deleteBackward()
        case "换行": textDocumentProxy.insertText("\n")
        case "空格": textDocumentProxy.insertText(" ")
        case "⇧":
            capitalized.toggle()
            for letter in letters {
                let c = letter.title(for: .normal) ?? ""
                letter.setTitle(capitalized ? c.uppercased() : c.lowercased(), for: .normal)
            }
        default: textDocumentProxy.insertText(label)
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        timer?.invalidate()
        bridge = hasFullAccess ? KeyboardBridge() : nil
        pulse = BridgePulse(.status) { [weak self] in self?.poll() }
        timer = Timer.scheduledTimer(withTimeInterval: 0.3, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.poll() }
        }
        poll()
    }

    override func viewWillDisappear(_ animated: Bool) {
        timer?.invalidate()
        timer = nil
        pulse = nil
        endJob()
        bridge = nil
        super.viewWillDisappear(animated)
    }

    deinit { timer?.invalidate() }

    override func textWillChange(_ textInput: UITextInput?) {
        endJob()
        super.textWillChange(textInput)
    }

    override func selectionWillChange(_ textInput: UITextInput?) {
        endJob()
        super.selectionWillChange(textInput)
    }

    private var eligible: Bool {
        timer != nil && viewIfLoaded?.window != nil && hasFullAccess
            && textDocumentProxy.isSecureTextEntry != true
    }

    @objc private func toggle() {
        guard eligible, let status = bridge?.readStatus() else { endJob(); return }
        if let active = job {
            guard active.document == textDocumentProxy.documentIdentifier, active.ticket == status.ticket,
                  status.request == active.request, status.phase == .listening else { endJob(); return }
            job?.action = .stop
        } else {
            guard status.phase == .idle else { return }
            job = Job(document: textDocumentProxy.documentIdentifier, ticket: status.ticket)
            messageUntil = .distantPast
        }
        heartbeat = .distantPast
        poll()
    }

    @objc private func cancelTapped() { endJob() }

    private func send(_ active: Job, _ action: KeyboardBridge.Action) throws {
        guard let bridge else { throw CocoaError(.fileWriteUnknown) }
        heartbeat = Date()
        try bridge.send(.init(ticket: active.ticket, request: active.request,
                              publicKey: active.key.publicKey.rawRepresentation,
                              action: action, timestamp: heartbeat))
    }

    private func endJob(_ message: String? = nil) {
        guard let active = job else { return }
        job = nil
        if let current = bridge?.readCommand(), current.request == active.request {
            try? send(active, .cancel)
        }
        if let message {
            titleLabel.text = message
            messageUntil = Date().addingTimeInterval(2)
        }
        render(nil)
    }

    private func poll() {
        guard timer != nil else { return }
        let status = eligible ? bridge?.readStatus() : nil
        guard let active = job else { render(status); return }
        guard let status, status.ticket == active.ticket,
              textDocumentProxy.documentIdentifier == active.document,
              status.request == active.request || (status.phase == .idle && active.action == .start),
              Date().timeIntervalSince(active.started) < 180 else {
            endJob("会话已切换或超时，已取消听写")
            return
        }
        if status.phase == .finished {
            guard status.request == active.request, let response = status.response,
                  let text = try? KeyboardBridge.decrypt(response, key: active.key,
                                                          request: active.request, ticket: active.ticket),
                  !text.isEmpty else { endJob("结果已失效，请重新听写"); return }
            // Clear the job before insertText can synchronously re-enter the delegate.
            endJob("已插入")
            guard eligible, textDocumentProxy.documentIdentifier == active.document else { return }
            textDocumentProxy.insertText(text)
            return
        }
        if status.phase == .failed { endJob("未得到结果，请重试"); return }
        if Date().timeIntervalSince(heartbeat) > 0.45 {
            do { try send(active, active.action) }
            catch { endJob("无法连接主 App"); return }
        }
        render(status)
    }

    private func render(_ status: KeyboardBridge.Status?) {
        let listening = job?.action == .start && status?.phase == .listening
        let ready = status?.phase == .idle && job == nil
        let waiting = job != nil && !listening
        cancel.isHidden = job == nil
        record.isEnabled = ready || listening
        record.backgroundColor = listening ? .systemRed : (ready ? accent : .systemGray)
        let buttonLabel = listening ? "停止并插入" : (waiting ? "处理中…" : (ready ? "开始听写" : "听写未就绪"))
        record.setTitle(buttonLabel, for: .normal)
        if Date() < messageUntil { return }
        if !hasFullAccess {
            titleLabel.text = "键入可用 · 跨应用听写需要允许完全访问"
        } else if let active = job, listening {
            let seconds = Int(Date().timeIntervalSince(active.started))
            titleLabel.text = "正在本机录音  ·  \(seconds) 秒"
        } else if waiting {
            titleLabel.text = job?.action == .stop ? "正在本机转录" : "正在连接主 App"
        } else {
            titleLabel.text = ready ? "LocalScribe  ·  麦克风会话已开启" : "请先在 LocalScribe 开启限时键盘会话"
        }
    }
}
