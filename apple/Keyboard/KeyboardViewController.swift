import UIKit

@MainActor
final class KeyboardViewController: UIInputViewController {
    private struct Job {
        let request = UUID()
        let key = KeyboardBridge.PrivateKey()
        let document: UUID
        let ticket: UUID
        let preset: Int
        let started = Date()
        var action: KeyboardBridge.Action = .start
    }

    private let titleLabel = UILabel()
    private let record = UIButton(type: .system)
    private let cancel = UIButton(type: .system)
    private let presets = UIButton(type: .system)
    private var menu: KeyboardBridge.Menu?
    private var preset = 0
    private let compare = UIStackView()
    private let preview = UITextView()
    private let accept = UIButton(type: .system)
    private let keep = UIButton(type: .system)
    private var letterRows: [UIStackView] = []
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

        let bar = UIStackView(arrangedSubviews: [presets, record, cancel])
        bar.spacing = 6
        presets.titleLabel?.font = .systemFont(ofSize: 13, weight: .medium)
        presets.titleLabel?.adjustsFontSizeToFitWidth = true
        presets.showsMenuAsPrimaryAction = true
        presets.widthAnchor.constraint(lessThanOrEqualTo: bar.widthAnchor, multiplier: 0.48).isActive = true
        record.layer.cornerRadius = 11
        record.setTitleColor(.white, for: .normal)
        record.titleLabel?.font = .systemFont(ofSize: 17, weight: .semibold)
        record.addTarget(self, action: #selector(toggle), for: .touchUpInside)
        cancel.setTitle("取消", for: .normal)
        cancel.tintColor = .label
        cancel.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        let cancelWidth = cancel.widthAnchor.constraint(greaterThanOrEqualToConstant: 55)
        cancelWidth.priority = .defaultHigh
        cancelWidth.isActive = true
        stack.addArrangedSubview(bar)
        for characters in ["qwertyuiop", "asdfghjkl", "zxcvbnm"] {
            let row = UIStackView()
            row.spacing = 4
            row.distribution = .fillEqually
            for character in characters {
                let key = button(String(character))
                letters.append(key)
                row.addArrangedSubview(key)
            }
            letterRows.append(row)
            stack.addArrangedSubview(row)
        }
        compare.axis = .vertical
        compare.spacing = 4
        compare.isHidden = true
        preview.isEditable = false
        preview.isSelectable = false
        preview.font = .systemFont(ofSize: 15)
        preview.layer.cornerRadius = 8
        compare.addArrangedSubview(preview)
        keep.setTitle("插入原文", for: .normal)
        keep.addTarget(self, action: #selector(choose(_:)), for: .touchUpInside)
        accept.setTitle("插入建议", for: .normal)
        accept.addTarget(self, action: #selector(choose(_:)), for: .touchUpInside)
        let options = UIStackView(arrangedSubviews: [keep, accept])
        options.distribution = .fillEqually
        compare.addArrangedSubview(options)
        stack.addArrangedSubview(compare)
        let bottom = UIStackView()
        bottom.spacing = 4
        let globe = button("🌐")
        globe.accessibilityLabel = "切换键盘"
        globe.removeTarget(self, action: #selector(typeKey(_:)), for: .touchUpInside)
        globe.addTarget(self, action: #selector(cancelTapped), for: .touchDown)
        globe.addTarget(self, action: #selector(handleInputModeList(from:with:)), for: .allTouchEvents)
        for key in [globe, button("⇧"), button("，"), button("空格"), button("。"), button("⌫"), button("换行")] {
            bottom.addArrangedSubview(key)
            if key.title(for: .normal) != "空格" {
                key.widthAnchor.constraint(equalTo: bottom.widthAnchor, multiplier: 0.118).isActive = true
            }
        }
        stack.addArrangedSubview(bottom)
        for row in letterRows + [bottom] {
            let size = row.heightAnchor.constraint(equalTo: bar.heightAnchor)
            size.priority = .defaultHigh
            size.isActive = true
        }
        let previewHeight = compare.heightAnchor.constraint(equalTo: bar.heightAnchor, multiplier: 3, constant: 10)
        previewHeight.priority = .defaultHigh
        previewHeight.isActive = true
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
        guard eligible, let status = bridge?.readStatus(), status.menu.remaining() > 0 else { endJob(); return }
        if let active = job {
            guard active.document == textDocumentProxy.documentIdentifier, active.ticket == status.ticket,
                  status.request == active.request, status.phase == .listening else { endJob(); return }
            job?.action = .stop
        } else {
            guard status.phase == .idle, menu == status.menu, status.menu.labels.indices.contains(preset) else { return }
            job = Job(document: textDocumentProxy.documentIdentifier, ticket: status.ticket, preset: preset)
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
                              action: action, timestamp: heartbeat, preset: active.preset))
    }

    private func endJob(_ message: String? = nil) {
        guard let active = job else { return }
        job = nil
        preview.text = nil
        compare.isHidden = true
        letterRows.forEach { $0.isHidden = false }
        if let current = bridge?.readCommand(), current.request == active.request {
            try? send(active, .cancel)
        }
        if let message {
            titleLabel.text = message
            messageUntil = Date().addingTimeInterval(2)
        }
        render(nil)
    }

    // Re-read both leases on confirmation. Never insert a string retained in
    // a button callback or an old view after a document or session change.
    private func delivery(_ active: Job) -> KeyboardBridge.Delivery? {
        guard eligible, active.document == textDocumentProxy.documentIdentifier,
              (0..<180).contains(Date().timeIntervalSince(active.started)),
              let command = bridge?.readCommand(), command.ticket == active.ticket,
              command.request == active.request, command.preset == active.preset, command.action != .cancel,
              command.publicKey == active.key.publicKey.rawRepresentation,
              let status = bridge?.readStatus(), status.ticket == active.ticket, status.menu.remaining() > 0,
              status.request == active.request, status.phase == .finished, status.responseSeconds() > 0,
              let response = status.response else { return nil }
        return try? KeyboardBridge.decrypt(response, key: active.key, request: active.request, ticket: active.ticket)
    }

    @objc private func choose(_ button: UIButton) {
        guard !compare.isHidden, let active = job, let choices = delivery(active)?.choices else {
            endJob("结果已失效，请重新听写")
            return
        }
        insert(button === accept ? choices.second : choices.first, into: active)
    }

    private func insert(_ text: String?, into active: Job) {
        guard let text, !text.isEmpty, job?.request == active.request else { endJob(); return }
        // Clear the job before insertText can synchronously re-enter the delegate.
        endJob("已插入")
        guard eligible, textDocumentProxy.documentIdentifier == active.document else { return }
        textDocumentProxy.insertText(text)
    }

    private func poll() {
        guard timer != nil else { return }
        let status = eligible ? bridge?.readStatus().flatMap { $0.menu.remaining() > 0 ? $0 : nil } : nil
        guard let active = job else { render(status); return }
        if !compare.isHidden && (status?.responseSeconds() ?? 0) == 0 {
            endJob("核对时间已到，本次未插入。请重新听写。")
            return
        }
        guard let status, status.ticket == active.ticket, status.menu == menu,
              status.menu.labels.indices.contains(active.preset),
              textDocumentProxy.documentIdentifier == active.document,
              status.request == active.request || (status.phase == .idle && active.action == .start),
              (0..<180).contains(Date().timeIntervalSince(active.started)) else {
            endJob("输入目标已变或会话已结束，本次内容已丢弃")
            return
        }
        if status.phase == .finished && compare.isHidden {
            guard let reply = delivery(active) else { endJob("结果已失效，请重新听写"); return }
            switch reply {
            case .preview:
                endJob("预览已失效")
                return
            case .insert(let text):
                insert(text, into: active)
                return
            case let .rejected(reason):
                endJob(reason)
                return
            case .verification, .review:
                guard let choices = reply.choices else { endJob(); return }
                titleLabel.text = choices.reason + " · 未自动写入"
                titleLabel.textColor = .systemOrange
                let firstLabel = choices.speech ? "X-ASR 初稿" : "原文"
                let secondLabel = choices.speech ? "Qwen3-ASR 校对" : "建议"
                preview.text = firstLabel + "\n" + (choices.first.isEmpty ? "未识别" : choices.first)
                    + (choices.second.isEmpty ? "" : "\n\n" + secondLabel + "\n" + choices.second)
                preview.setContentOffset(.zero, animated: false)
                keep.setTitle(choices.speech ? "插入初稿" : "插入原文", for: .normal)
                accept.setTitle(choices.speech ? "插入校对稿" : "插入建议", for: .normal)
                keep.isHidden = choices.first.isEmpty
                accept.isHidden = choices.second.isEmpty
                letterRows.forEach { $0.isHidden = true }
                compare.isHidden = false
            }
        }
        if status.phase == .failed { endJob("未得到结果，请重试"); return }
        if Date().timeIntervalSince(heartbeat) > 0.45 {
            do { try send(active, active.action) }
            catch { endJob("无法连接主 App"); return }
        }
        render(status)
    }

    private func configure(_ menu: KeyboardBridge.Menu) {
        guard menu.labels.indices.contains(preset) else { return }
        presets.setTitle(menu.labels[preset] + (menu.labels.count > 1 ? " ▾" : ""), for: .normal)
        presets.menu = UIMenu(children: menu.labels.enumerated().map { index, label in
            UIAction(title: label, state: preset == index ? .on : .off) { [weak self] _ in
                guard let self, self.job == nil, self.menu == menu else { return }
                self.preset = index
                self.configure(menu)
            }
        })
    }

    private func render(_ status: KeyboardBridge.Status?) {
        if let options = status?.menu, options != menu {
            menu = options
            preset = options.initial
            configure(options)
        }
        presets.isHidden = status?.phase != .idle || job != nil
        presets.isEnabled = (menu?.labels.count ?? 0) > 1
        if !compare.isHidden {
            record.isEnabled = false
            record.backgroundColor = .systemOrange.withAlphaComponent(0.14)
            record.setTitleColor(.label, for: .disabled)
            record.setTitle("请核对后选择 · \(status?.responseSeconds() ?? 0) 秒", for: .normal)
            return
        }
        let listening = job?.action == .start && status?.phase == .listening
        record.setTitleColor(.white, for: .disabled)
        let ready = status?.phase == .idle && job == nil
        let waiting = job != nil && !listening
        cancel.isHidden = job == nil
        record.isEnabled = ready || listening
        record.backgroundColor = listening ? .systemRed : (ready ? accent : .systemGray)
        let buttonLabel = listening ? "停止并转录" : (waiting ? "处理中…" : (ready ? "开始听写" : "请先开启键盘会话"))
        record.setTitle(buttonLabel, for: .normal)
        if Date() < messageUntil { return }
        let left = status?.menu.remaining() ?? 0
        let clock = String(format: "%02d:%02d", left / 60, left % 60)
        titleLabel.textColor = left > 0 && left <= 20 ? .systemOrange : .secondaryLabel
        if !hasFullAccess {
            titleLabel.text = "键入可用 · 跨应用听写需要允许完全访问"
        } else if let active = job, listening {
            let seconds = Int(Date().timeIntervalSince(active.started))
            let label = status?.menu.labels[active.preset] ?? "本机录音"
            if let envelope = status?.response,
               case let .preview(text)? = try? KeyboardBridge.decrypt(envelope, key: active.key,
                    request: active.request, ticket: active.ticket) {
                titleLabel.text = (left <= 20 ? "剩余 " + clock : "\(seconds) 秒") + "  ·  " + text
            } else {
                titleLabel.text = label + "  ·  已录 \(seconds) 秒  ·  会话剩余 " + clock
            }
        } else if waiting {
            let processing = status?.menu.verifies == true ? "正在本机校对" : "正在本机转录"
            titleLabel.text = job?.action == .stop ? processing + " · 剩余 " + clock : "正在连接主 App"
        } else {
            let profile = status?.menu.profile ?? ""
            titleLabel.text = ready ? "\(profile)模式  ·  麦克风会话剩余 " + clock : "打开 LocalScribe → 开启 3 分钟键盘会话 → 返回这里"
        }
    }
}
