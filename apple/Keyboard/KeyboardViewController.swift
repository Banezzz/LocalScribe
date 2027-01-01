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
        var hold: SpaceDictation?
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
    private var bridge: KeyboardBridge?
    private var job: Job?
    private var timer: Timer?
    private var pulse: BridgePulse?
    private var heartbeat = Date.distantPast
    private var messageUntil = Date.distantPast
    private let accent = MobilePalette.accent
    private let voiceMark = UIImageView()
    private let voiceClock = UILabel()
    private var microphoneWidth: NSLayoutConstraint?

    private let board = TypingBoard()
    private let voicePanel = UIStackView()
    private let bar = UIStackView()
    private let tools = UIStackView()
    private let globe = UIButton(type: .system)
    private let layoutSwitch = UIButton(type: .system)
    private let emoji = UIButton(type: .system)
    private let raw = UIButton(type: .system)
    private let hint = UILabel()
    private let candidates = UIStackView()
    private let suggestions = CandidateFlow(wrap: false)
    private let expanded = CandidateFlow(wrap: true)
    private let more = UIButton(type: .system)
    private var height: NSLayoutConstraint?
    private var layout = TypingLayout()
    private var composition = KeyboardComposition()
    private let lexicon = KeyboardLexicon()
    private let preferences = LocalWordPreferences(enabled: UserDefaults.standard.bool(forKey: "manual.wordPicks"))
    private var rankingAllowed = false
    private var document: UUID?
    private var secure = false
    private var inputEpoch = UUID()
    private var spaceEpoch: UUID?
    private var queryID = UUID()
    private var fetching = false
    private var pendingKey: String?
    private var following: [TypingLayout.Action] = []
    private var deadline: TimeInterval = 0
    private var lastShift: TimeInterval = 0
    private var isWriting = false
    private var deletion: Timer?
    private var isExpanded = false

    override func viewDidLoad() {
        super.viewDidLoad()
        let defaults = UserDefaults.standard
        layout.chinese = defaults.string(forKey: "manual.chinese").flatMap(TypingLayout.Chinese.init(rawValue:))
            ?? (defaults.bool(forKey: "manual.nine") ? .nine : .pinyin)
        layout.englishMode = defaults.string(forKey: "manual.english").flatMap(TypingLayout.English.init(rawValue:))
            ?? (defaults.bool(forKey: "manual.directEnglish") ? .direct : .completion)
        view.backgroundColor = MobilePalette.keyboard
        let body = UIView()
        let stack = UIStackView(arrangedSubviews: [bar, hint, body])
        stack.axis = .vertical
        stack.spacing = 2
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        let height = view.heightAnchor.constraint(equalToConstant: 268)
        self.height = height
        height.priority = UILayoutPriority(999)
        NSLayoutConstraint.activate([
            height, stack.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor, constant: 3),
            stack.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -3),
            stack.topAnchor.constraint(equalTo: view.topAnchor, constant: 3),
            stack.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -3)
        ])
        for child in [board, expanded, voicePanel] as [UIView] {
            body.addSubview(child)
            child.translatesAutoresizingMaskIntoConstraints = false
            NSLayoutConstraint.activate([
                child.topAnchor.constraint(equalTo: body.topAnchor),
                child.bottomAnchor.constraint(equalTo: body.bottomAnchor),
                child.leadingAnchor.constraint(equalTo: body.leadingAnchor),
                child.trailingAnchor.constraint(equalTo: body.trailingAnchor)
            ])
        }
        let strip = bar.heightAnchor.constraint(equalToConstant: 44)
        strip.priority = .defaultHigh
        strip.isActive = true
        bar.spacing = 2
        bar.semanticContentAttribute = .forceLeftToRight
        for child in [globe, tools, candidates, presets, cancel, record] as [UIView] { bar.addArrangedSubview(child) }
        globe.setImage(UIImage(systemName: "globe"), for: .normal)
        globe.accessibilityLabel = "切换系统键盘"
        globe.tintColor = MobilePalette.ink
        globe.addTarget(self, action: #selector(cancelTapped), for: .touchDown)
        globe.addTarget(self, action: #selector(handleInputModeList(from:with:)), for: .allTouchEvents)
        width(globe, 39)
        tools.spacing = 1
        let left = tool("chevron.left", "光标左移") { [weak self] in self?.move(-1) }
        let right = tool("chevron.right", "光标右移") { [weak self] in self?.move(1) }
        emoji.setImage(UIImage(systemName: "face.smiling"), for: .normal)
        emoji.tintColor = MobilePalette.ink
        emoji.accessibilityLabel = "表情键盘"
        emoji.addTarget(self, action: #selector(toggleEmoji), for: .touchUpInside)
        layoutSwitch.titleLabel?.font = .systemFont(ofSize: 14, weight: .semibold)
        layoutSwitch.tintColor = MobilePalette.ink
        layoutSwitch.setImage(UIImage(systemName: "chevron.down", withConfiguration:
            UIImage.SymbolConfiguration(pointSize: 10, weight: .semibold)), for: .normal)
        layoutSwitch.semanticContentAttribute = .forceRightToLeft
        layoutSwitch.titleLabel?.adjustsFontSizeToFitWidth = true
        layoutSwitch.showsMenuAsPrimaryAction = true
        for child in [layoutSwitch, emoji, left, right] { tools.addArrangedSubview(child) }
        for button in [emoji, left, right] {
            let size = button.widthAnchor.constraint(greaterThanOrEqualToConstant: 38)
            size.priority = .defaultHigh
            size.isActive = true
            button.setContentHuggingPriority(UILayoutPriority(200), for: .horizontal)
        }
        left.widthAnchor.constraint(equalTo: right.widthAnchor).isActive = true
        // The emoji switch disappears for URL, numeric and secure fields.
        let equalEmoji = emoji.widthAnchor.constraint(equalTo: left.widthAnchor)
        equalEmoji.priority = UILayoutPriority(740)
        equalEmoji.isActive = true
        let modeWidth = layoutSwitch.widthAnchor.constraint(greaterThanOrEqualToConstant: 54)
        modeWidth.priority = .defaultHigh
        modeWidth.isActive = true

        candidates.spacing = 1
        raw.titleLabel?.font = .systemFont(ofSize: 14, weight: .semibold)
        raw.titleLabel?.lineBreakMode = .byTruncatingHead
        raw.tintColor = MobilePalette.ink
        raw.backgroundColor = MobilePalette.tool
        raw.layer.cornerRadius = 10
        raw.addTarget(self, action: #selector(showSpelling), for: .touchUpInside)
        width(raw, 60)
        more.tintColor = MobilePalette.ink
        more.addTarget(self, action: #selector(toggleCandidates), for: .touchUpInside)
        let clear = tool("xmark.circle", "取消当前输入") { [weak self] in self?.discardComposition() }
        width(clear, 36)
        width(more, 36)
        for child in [raw, suggestions, more, clear] as [UIView] { candidates.addArrangedSubview(child) }
        hint.font = .systemFont(ofSize: 12, weight: .medium)
        hint.textAlignment = .center
        hint.textColor = MobilePalette.ink
        hint.numberOfLines = 2
        hint.isHidden = true

        presets.titleLabel?.font = .systemFont(ofSize: 12, weight: .medium)
        presets.titleLabel?.adjustsFontSizeToFitWidth = true
        presets.showsMenuAsPrimaryAction = true
        presets.tintColor = accent
        presets.titleLabel?.numberOfLines = 2
        presets.titleLabel?.textAlignment = .center
        width(presets, 68)
        record.layer.cornerRadius = 20
        record.layer.cornerCurve = .continuous
        record.setPreferredSymbolConfiguration(UIImage.SymbolConfiguration(pointSize: 18, weight: .semibold), forImageIn: .normal)
        record.setTitleColor(.white, for: .normal)
        record.titleLabel?.font = .systemFont(ofSize: 15, weight: .semibold)
        record.titleLabel?.adjustsFontSizeToFitWidth = true
        record.addTarget(self, action: #selector(toggle), for: .touchUpInside)
        cancel.setTitle("取消", for: .normal)
        cancel.tintColor = MobilePalette.ink
        cancel.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        width(cancel, 60)
        let compact = record.widthAnchor.constraint(equalToConstant: 54)
        compact.priority = UILayoutPriority(998)
        microphoneWidth = compact
        record.setContentHuggingPriority(.defaultLow, for: .horizontal)
        tools.setContentHuggingPriority(UILayoutPriority(100), for: .horizontal)
        voicePanel.axis = .vertical
        voicePanel.spacing = 6
        voicePanel.isLayoutMarginsRelativeArrangement = true
        voicePanel.directionalLayoutMargins = .init(top: 6, leading: 10, bottom: 6, trailing: 10)
        voicePanel.backgroundColor = MobilePalette.surface
        voicePanel.layer.cornerRadius = 16
        voiceMark.contentMode = .center
        voiceMark.isAccessibilityElement = false
        voiceMark.preferredSymbolConfiguration = UIImage.SymbolConfiguration(pointSize: 25, weight: .medium)
        voiceClock.font = .monospacedDigitSystemFont(ofSize: 13, weight: .medium)
        voiceClock.textColor = MobilePalette.muted
        voiceClock.textAlignment = .center
        voicePanel.addArrangedSubview(voiceMark)
        voicePanel.addArrangedSubview(voiceClock)
        titleLabel.textAlignment = .center
        titleLabel.textColor = MobilePalette.ink
        titleLabel.font = .systemFont(ofSize: 15, weight: .medium)
        titleLabel.numberOfLines = 3
        titleLabel.adjustsFontSizeToFitWidth = true
        titleLabel.minimumScaleFactor = 0.72
        titleLabel.setContentCompressionResistancePriority(.defaultLow, for: .vertical)
        voicePanel.addArrangedSubview(titleLabel)
        compare.axis = .vertical
        compare.spacing = 4
        compare.isHidden = true
        preview.isEditable = false
        preview.isSelectable = false
        preview.font = .systemFont(ofSize: 15)
        preview.backgroundColor = MobilePalette.paper
        preview.textColor = MobilePalette.ink
        preview.layer.cornerRadius = 10
        compare.addArrangedSubview(preview)
        keep.addTarget(self, action: #selector(choose(_:)), for: .touchUpInside)
        accept.addTarget(self, action: #selector(choose(_:)), for: .touchUpInside)
        let options = UIStackView(arrangedSubviews: [keep, accept])
        options.distribution = .fillEqually
        options.spacing = 8
        for button in [keep, accept] {
            button.backgroundColor = MobilePalette.selection
            button.layer.cornerRadius = 10
            button.tintColor = accent
            button.titleLabel?.font = .systemFont(ofSize: 15, weight: .semibold)
        }
        let optionHeight = options.heightAnchor.constraint(equalToConstant: 42)
        optionHeight.priority = .defaultHigh
        optionHeight.isActive = true
        compare.addArrangedSubview(options)
        voicePanel.addArrangedSubview(compare)
        let panel = compare.heightAnchor.constraint(equalTo: body.heightAnchor, multiplier: 0.74)
        panel.priority = .defaultHigh
        panel.isActive = true

        board.onAction = { [weak self] in self?.press($0) }
        board.moveCaret = { [weak self] in self?.move($0) }
        board.armSpaceDictation = { [weak self] in
            guard let self, self.canHoldSpace, self.menu?.canStart() == true else { return false }
            self.spaceEpoch = self.inputEpoch
            return true
        }
        let hold = UILongPressGestureRecognizer(target: self, action: #selector(holdSpace(_:)))
        hold.minimumPressDuration = 0.42
        hold.allowableMovement = 10
        hold.delegate = board
        view.addGestureRecognizer(hold)
        board.stopDeleting = { [weak self] in self?.stopDeleting() }
        refreshKeyboard()
        render(nil)
    }

    override func viewWillLayoutSubviews() {
        super.viewWillLayoutSubviews()
        let wide = traitCollection.verticalSizeClass == .compact
        let ideal: CGFloat = wide ? 206 : (traitCollection.userInterfaceIdiom == .pad ? 306 : 270)
        if height?.constant != ideal { height?.constant = ideal }
    }

    private func width(_ view: UIView, _ value: CGFloat) {
        let constraint = view.widthAnchor.constraint(equalToConstant: value)
        constraint.priority = UILayoutPriority(999)
        constraint.isActive = true
    }

    private func tool(_ symbol: String, _ label: String, _ handler: @escaping () -> Void) -> UIButton {
        let button = UIButton(type: .system)
        button.tintColor = MobilePalette.ink
        button.setImage(UIImage(systemName: symbol), for: .normal)
        button.accessibilityLabel = label
        button.addAction(UIAction { _ in handler() }, for: .touchUpInside)
        return button
    }

    // MARK: - Host boundaries

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        timer?.invalidate()
        bridge = hasFullAccess ? KeyboardBridge() : nil
        if bridge != nil { pulse = BridgePulse(.status) { [weak self] in self?.poll() } }
        let clock = Timer(timeInterval: 0.3, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.poll() }
        }
        timer = clock
        RunLoop.main.add(clock, forMode: .common)
        bindDocument()
        poll()
    }

    override func viewWillDisappear(_ animated: Bool) {
        timer?.invalidate()
        timer = nil
        pulse = nil
        resetInput()
        document = nil
        bridge = nil
        lexicon.close()
        super.viewWillDisappear(animated)
    }

    override func didReceiveMemoryWarning() {
        super.didReceiveMemoryWarning()
        if isViewLoaded { discardComposition() }
        lexicon.close()
    }

    deinit {
        timer?.invalidate()
        deletion?.invalidate()
    }

    override func textWillChange(_ textInput: UITextInput?) {
        if !isWriting && isViewLoaded { resetInput() }
        super.textWillChange(textInput)
    }

    override func selectionWillChange(_ textInput: UITextInput?) {
        if !isWriting && isViewLoaded { resetInput() }
        super.selectionWillChange(textInput)
    }

    override func textDidChange(_ textInput: UITextInput?) {
        super.textDidChange(textInput)
        if timer != nil && !isWriting {
            if composition.active || job != nil || board.tracing { resetInput() }
            bindIfChanged()
        }
    }

    override func selectionDidChange(_ textInput: UITextInput?) {
        super.selectionDidChange(textInput)
        if timer != nil && !isWriting {
            if composition.active || job != nil || board.tracing { resetInput() }
            bindIfChanged()
        }
    }

    private var field: TypingLayout.Field {
        switch textDocumentProxy.keyboardType ?? .default {
        case .numberPad, .asciiCapableNumberPad: return .numeric
        case .decimalPad: return .decimal
        case .phonePad, .namePhonePad: return .phone
        case .URL: return .url
        case .emailAddress: return .email
        case .asciiCapable: return .ascii
        default: return textDocumentProxy.isSecureTextEntry == true ? .ascii : .text
        }
    }

    private var returnTitle: String {
        switch textDocumentProxy.returnKeyType ?? .default {
        case .search, .google, .yahoo: return "搜索"
        case .next: return "下一项"
        case .done: return "完成"
        case .go: return "前往"
        case .send: return "发送"
        case .join: return "加入"
        case .route: return "路线"
        case .continue: return "继续"
        case .emergencyCall: return "呼叫"
        default: return layout.numeric ? "完成" : "换行"
        }
    }

    // The proxy exposes traits, not a general permission to learn. Require
    // explicit positive prediction or correction and reject missing signals.
    private var allowsWordPicks: Bool {
        guard preferences.enabled else { return false }
        let proxy = textDocumentProxy
        guard proxy.responds(to: #selector(getter: UITextInputTraits.textContentType)),
              proxy.responds(to: #selector(getter: UITextInputTraits.passwordRules)) else { return false }
        let content: UITextContentType? = proxy.textContentType ?? nil
        let rules: UITextInputPasswordRules? = proxy.passwordRules ?? nil
        func setting<T: Equatable>(_ trait: T?, yes: T, standard: T) -> LearningField.Setting? {
            guard let trait else { return nil }
            return trait == yes ? .yes : (trait == standard ? .standard : .no)
        }
        return LearningField(ordinaryText: proxy.keyboardType == .default, secure: proxy.isSecureTextEntry,
                             unmarked: content == nil && rules == nil,
                             correction: setting(proxy.autocorrectionType, yes: .yes, standard: .default),
                             spelling: setting(proxy.spellCheckingType, yes: .yes, standard: .default),
                             prediction: setting(proxy.inlinePredictionType, yes: .yes, standard: .default))
            .permitsRanking
    }

    private var sameField: Bool {
        document == textDocumentProxy.documentIdentifier && field == layout.field
            && secure == (textDocumentProxy.isSecureTextEntry == true)
            && rankingAllowed == allowsWordPicks
    }

    private func bindIfChanged() {
        if !sameField { bindDocument() }
        else if layout.returnLabel != returnTitle {
            layout.returnLabel = returnTitle
            refreshKeyboard()
        }
    }

    private func bindDocument() {
        resetInput()
        board.cancelScrubbing()
        document = textDocumentProxy.documentIdentifier
        secure = textDocumentProxy.isSecureTextEntry == true
        rankingAllowed = allowsWordPicks
        layoutSwitch.menu = nil
        layout.field = field
        layout.english = false
        layout.returnLabel = returnTitle
        layout.page = textDocumentProxy.keyboardType == .numbersAndPunctuation ? .symbols(false) : .letters
        refreshKeyboard()
    }

    private func resetInput() {
        inputEpoch = UUID()
        preferences.unload()
        layoutSwitch.menu = nil
        endJob()
        discardComposition()
        layout.shift = .lower
        lastShift = 0
        hint.text = nil
        hint.isHidden = true
        refreshKeyboard()
    }

    private var manual: Bool {
        timer != nil && job == nil && viewIfLoaded?.window != nil && sameField
    }

    @discardableResult
    private func write(_ text: String) -> Bool {
        guard manual, !text.isEmpty else { return false }
        isWriting = true
        textDocumentProxy.insertText(text)
        isWriting = false
        bindIfChanged()
        return true
    }

    private func move(_ offset: Int) {
        guard manual, composition.raw.isEmpty else { return }
        if composition.active { discardComposition() }
        stopDeleting()
        textDocumentProxy.adjustTextPosition(byCharacterOffset: offset)
    }

    // MARK: - Local typing

    private func notice(_ text: String, guidance: Bool = false) {
        hint.text = text
        hint.numberOfLines = guidance ? 0 : 2
        hint.isHidden = false
        messageUntil = Date().addingTimeInterval(guidance ? 8 : 3)
        if guidance { UIAccessibility.post(notification: .announcement, argument: text) }
    }

    private func refreshKeyboard() {
        let voice = job != nil
        let composing = composition.active && !voice
        let candidateMode = composing && !composition.raw.isEmpty
        voicePanel.isHidden = !voice
        candidates.isHidden = !composing
        tools.isHidden = voice || composing
        // A pending spelling cannot be dictated over. Give those pixels back
        // to the candidates, keeping the mic for idle and follow-up words.
        record.isHidden = secure || layout.numeric || candidateMode
        microphoneWidth?.isActive = !voice && !record.isHidden
        if composing || voice { presets.isHidden = true }
        layoutSwitch.isHidden = layout.field != .text
        emoji.isHidden = layout.field != .text
        let keyTitle = layout.name + " "
        if layoutSwitch.currentTitle != keyTitle || layoutSwitch.menu == nil {
            layoutSwitch.setTitle(keyTitle, for: .normal)
            layoutSwitch.accessibilityLabel = "当前" + layout.name + "，切换输入方式"
            configureModes()
        }
        raw.isHidden = !candidateMode
        let label = composition.mode.requiresTap
            ? (composition.mode == .glide ? "滑行" : "\(composition.ink.strokes.count) 笔") : composition.raw
        raw.setTitle(label, for: .normal)
        raw.accessibilityLabel = composition.mode.requiresTap ? label + "，请点选候选" : "查看拼写 " + label
        more.isEnabled = !composition.choices.isEmpty
        more.setImage(UIImage(systemName: isExpanded ? "chevron.up" : "chevron.down"), for: .normal)
        more.accessibilityLabel = isExpanded ? "收起候选" : "展开候选"
        // Do not remove the original hit view during a held gesture.
        board.isHidden = (voice && job?.hold == nil) || isExpanded
        board.accessibilityElementsHidden = voice
        expanded.isHidden = voice || !isExpanded
        layout.composing = candidateMode
        board.display(layout, ink: composition.ink)
    }

    private func discardComposition() {
        board.cancelTouches()
        hint.text = nil
        hint.isHidden = true
        composition.clear()
        updateCandidates()
    }

    private func updateCandidates() {
        queryID = UUID()
        let id = queryID
        isExpanded = false
        fetching = false
        pendingKey = nil
        following.removeAll()
        lexicon.cancel()
        suggestions.display([], reading: false) { _ in }
        expanded.display([], reading: false) { _ in }
        refreshKeyboard()
        guard let query = composition.request, manual, !secure else { return }
        deadline = ProcessInfo.processInfo.systemUptime + 45
        fetching = true
        lexicon.lookup(query.input, mode: query.mode.rawValue) { [weak self] result in
            guard let self, self.queryID == id, self.manual,
                  ProcessInfo.processInfo.systemUptime < self.deadline else { return }
            self.fetching = false
            let items = result.map {
                KeyboardComposition.Choice(text: $0.text, reading: $0.reading, consumed: $0.consumed)
            }
            self.composition.replaceSuggestions(self.preferences.ranked(items, allowed: self.rankingAllowed),
                                                for: query)
            self.suggestions.display(self.composition.choices, reading: query.mode == .nine) { [weak self] index in
                self?.select(index, query: id)
            }
            self.refreshKeyboard()
            if query.mode.requiresTap && self.composition.choices.isEmpty {
                self.notice(query.mode == .glide ? "没有匹配，请取消后重滑" : "没有匹配，可继续写或撤笔")
            }
            if let key = self.pendingKey {
                let epoch = self.inputEpoch
                let queued = self.following
                self.following.removeAll()
                self.pendingKey = nil
                self.delimit(key)
                // Never queue a host action, deletion, or layout change.
                for stroke in queued {
                    guard self.inputEpoch == epoch, self.manual else { break }
                    self.press(stroke)
                }
            }
        }
    }

    private func select(_ index: Int, query: UUID) {
        guard query == queryID, manual, ProcessInfo.processInfo.systemUptime < deadline,
              composition.choices.indices.contains(index) else { return }
        let item = composition.choices[index]
        let epoch = inputEpoch
        guard let text = composition.select(index) else { return }
        if board.tracing { board.cancelTouches() }
        // Only an explicit tap that survived delivery to the same field learns.
        // Space, punctuation, literal insertion and dictation never enter here.
        if write(text), epoch == inputEpoch, manual {
            do { try preferences.recordTap(item, allowed: rankingAllowed) }
            catch { notice("未能保存本次选词偏好") }
        }
        updateCandidates()
    }

    @objc private func toggleCandidates() {
        guard manual, !composition.choices.isEmpty else { return }
        board.cancelTouches()
        isExpanded.toggle()
        if isExpanded {
            let id = queryID
            expanded.display(composition.choices, reading: composition.mode == .nine) { [weak self] index in
                self?.select(index, query: id)
            }
        }
        refreshKeyboard()
    }

    @objc private func showSpelling() {
        guard manual else { return }
        if composition.mode.requiresTap { notice("请轻点候选，或点 × 取消") }
        else { notice(composition.raw + " · 点「原样」插入拼写") }
    }

    private func commitRaw() {
        guard manual, !composition.raw.isEmpty else { return }
        guard ProcessInfo.processInfo.systemUptime < deadline else { discardComposition(); return }
        let text = composition.literal()
        write(text)
        updateCandidates()
    }

    private func delimit(_ key: String) {
        guard !composition.mode.requiresTap else { notice("请先点选候选或取消"); return }
        if fetching && !composition.raw.isEmpty && composition.mode != .english {
            pendingKey = key
            return
        }
        guard let text = composition.delimiter(key) else {
            notice("请先选词，也可点「原样」插入拼写")
            return
        }
        write(text)
        updateCandidates()
    }

    private func configureModes() {
        let epoch = inputEpoch
        let chinese = TypingLayout.Chinese.allCases.map { kind in
            UIAction(title: kind == .wubi ? "五笔 86" : kind.rawValue,
                     state: !layout.english && layout.chinese == kind ? .on : .off) { [weak self] _ in
                guard let self, self.inputEpoch == epoch, self.canChangeMode else { return }
                self.layout.english = false
                self.layout.chinese = kind
                UserDefaults.standard.set(kind.rawValue, forKey: "manual.chinese")
                self.changedMode()
            }
        }
        let english = TypingLayout.English.allCases.map { kind in
            UIAction(title: "英文" + kind.rawValue,
                     state: layout.english && layout.englishMode == kind ? .on : .off) { [weak self] _ in
                guard let self, self.inputEpoch == epoch, self.canChangeMode else { return }
                self.layout.english = true
                self.layout.englishMode = kind
                UserDefaults.standard.set(kind.rawValue, forKey: "manual.english")
                self.changedMode()
            }
        }
        let enabled = preferences.enabled
        let status = enabled ? (rankingAllowed ? "已开" : "此处暂停") : "已关"
        let toggle = UIAction(title: enabled ? "停用并清除" : "开启本机选词排序") { [weak self] _ in
            guard let self, self.inputEpoch == epoch, self.canChangeMode else { return }
            self.changePreferences(!enabled)
        }
        let clear = UIAction(title: "清除选词偏好", attributes: .destructive) { [weak self] _ in
            guard let self, self.inputEpoch == epoch, self.canChangeMode else { return }
            self.changePreferences(nil)
        }
        toggle.subtitle = "只统计点选候选的标识和次数，不保存原文"
        layoutSwitch.menu = UIMenu(children: [
            UIMenu(options: .displayInline, children: chinese),
            UIMenu(options: .displayInline, children: english),
            UIMenu(title: "本机选词 · " + status, children: [toggle, clear])
        ])
    }

    private func changePreferences(_ value: Bool?) {
        discardComposition()
        do {
            if let value { try preferences.setEnabled(value) }
            else { try preferences.clear() }
            if value == true {
                notice(allowsWordPicks ? "本机选词排序已开启" : "已开启，当前输入框不使用或记录选词偏好")
            } else { notice(value == false ? "本机选词已停用并清除" : "已清除选词偏好") }
        } catch { notice("清除失败，请稍后重试") }
        UserDefaults.standard.set(preferences.enabled, forKey: "manual.wordPicks")
        rankingAllowed = allowsWordPicks
        configureModes()
    }

    private var canChangeMode: Bool {
        manual && layout.field == .text && !composition.active && !secure
    }

    private func changedMode() {
        discardComposition()
        layout.page = .letters
        layout.shift = .lower
        lastShift = 0
        refreshKeyboard()
        if layout.gliding { notice("滑过字母再点选词，轻点直接输入") }
        else if layout.english { notice(layout.englishMode == .direct ? "英文直输" : "英文补全 · 空格保留拼写") }
        else if layout.chinese == .wubi { notice("五笔 86 · 每次输入 1 至 4 码") }
    }

    @objc private func toggleEmoji() {
        guard manual, !composition.active, layout.field == .text else { return }
        if case .emoji = layout.page { layout.page = .letters } else { layout.page = .emoji(0) }
        refreshKeyboard()
    }

    private func press(_ action: TypingLayout.Action) {
        guard manual else { bindIfChanged(); return }
        stopDeleting()
        hint.isHidden = true
        let now = ProcessInfo.processInfo.systemUptime
        if composition.active && now >= deadline { discardComposition(); return }
        if pendingKey != nil {
            switch action {
            case .letter, .write, .space:
                if following.count < 24 { following.append(action) }
                else { notice("正在查词，请稍候") }
                return
            case .backspace:
                if following.isEmpty { pendingKey = nil } else { following.removeLast() }
                return
            default:
                notice("正在查词，请稍候")
                return
            }
        }
        if composition.mode.requiresTap {
            switch action {
            case .pen, .undoStroke, .discard, .backspace: break
            default: notice("请先点选候选或取消"); return
            }
        }
        switch action {
        case .discard:
            discardComposition()
        case .undoStroke:
            guard composition.mode == .handwriting else { return }
            eraseOne()
        case .pen(let stroke):
            guard layout.handwriting else { return }
            guard composition.addStroke(stroke) else { notice("最多 40 笔，请选字或撤笔"); return }
            updateCandidates()
        case .glide(let letters):
            guard layout.gliding, composition.glide(letters, shift: layout.shift) else { return }
            if layout.shift == .once { layout.shift = .lower }
            updateCandidates()
        case .letter(let value):
            if layout.shift == .once { layout.shift = .lower }
            if layout.field != .text || (layout.english && layout.englishMode != .completion) {
                write(value)
            } else if value == "'" && composition.raw.isEmpty {
                delimit(value)
            } else {
                let mode: KeyboardComposition.Mode = layout.english ? .english : layout.chinese.mode
                guard composition.append(value, as: mode) else { notice("请先选词或点「原样」"); return }
                updateCandidates()
            }
        case .write(let value):
            if value == "'" && composition.mode == .english && !composition.raw.isEmpty {
                if composition.append(value, as: .english) { layout.page = .letters; updateCandidates() }
            } else { delimit(value) }
        case .enter:
            if !composition.raw.isEmpty { commitRaw() }
            else {
                discardComposition()
                if layout.numeric && (textDocumentProxy.returnKeyType ?? .default) == .default { dismissKeyboard() }
                else { write("\n") }
            }
        case .space: delimit(" ")
        case .language:
            guard composition.raw.isEmpty else { notice("请先选词，或点 × 取消拼写"); return }
            layout.english.toggle()
            changedMode()
        case .page(let page):
            if composition.raw.isEmpty { discardComposition() }
            layout.page = page
        case .shift:
            if layout.shift == .once && now - lastShift < 0.38 { layout.shift = .locked }
            else { layout.shift = layout.shift == .lower ? .once : .lower }
            lastShift = now
        case .backspace:
            let epoch = inputEpoch
            let gesture = composition.mode.requiresTap
            eraseOne()
            if !gesture && epoch == inputEpoch && manual { beginDeletion() }
        }
        refreshKeyboard()
    }

    private func eraseOne() {
        guard manual else { stopDeleting(); return }
        let local = composition.erase()
        updateCandidates()
        if !local {
            isWriting = true
            textDocumentProxy.deleteBackward()
            isWriting = false
            bindIfChanged()
        }
    }

    private func beginDeletion() {
        let repeatTimer = Timer(timeInterval: 0.08, repeats: true) { [weak self] timer in
            Task { @MainActor in
                guard let self, self.deletion === timer else { return }
                self.eraseOne()
            }
        }
        repeatTimer.fireDate = Date().addingTimeInterval(0.42)
        deletion = repeatTimer
        RunLoop.main.add(repeatTimer, forMode: .common)
    }

    private func stopDeleting() {
        deletion?.invalidate()
        deletion = nil
    }

    private var eligible: Bool {
        timer != nil && viewIfLoaded?.window != nil && hasFullAccess
            && textDocumentProxy.isSecureTextEntry != true
    }

    private let renewPrompt = "会话即将结束，已暂停新听写。请回到 LocalScribe 的「键盘」页开启新会话。"

    private var canHoldSpace: Bool {
        manual && eligible && layout.field == .text && layout.page == .letters
            && !secure && !isExpanded && composition.raw.isEmpty && !board.tracing
    }

    @objc private func holdSpace(_ gesture: UILongPressGestureRecognizer) {
        let y = gesture.location(in: view).y
        if gesture.state == .began {
            guard spaceEpoch == inputEpoch, canHoldSpace else { return }
            startOrStop(hold: SpaceDictation(startY: y))
            return
        }
        guard let active = job, let hold = active.hold else { return }
        guard gesture.state == .changed || gesture.state == .ended, spaceEpoch == inputEpoch,
              sameField, eligible, let status = bridge?.readStatus(), status.ticket == active.ticket,
              status.menu.remaining() > 0, status.request == active.request || status.phase == .idle else {
            endJob("已取消听写")
            return
        }
        switch hold.outcome(y: y, released: gesture.state == .ended, phase: status.phase) {
        case .wait: return
        case .cancel:
            endJob("已取消听写")
        case .stop:
            job?.hold = nil
            job?.action = .stop
            heartbeat = .distantPast
            poll()
        case .collect:
            job?.hold = nil
            poll()
        }
    }

    @objc private func toggle() {
        guard job?.hold == nil else { return }
        startOrStop(hold: nil)
    }

    private func startOrStop(hold: SpaceDictation?) {
        guard sameField, !secure, !layout.numeric else { return }
        guard composition.raw.isEmpty else {
            notice("请先选词或取消输入，再开始听写")
            return
        }
        guard eligible, let status = bridge?.readStatus(), status.menu.remaining() > 0 else {
            if job != nil { endJob("会话已结束") }
            else {
                let help = hasFullAccess ? "打开 LocalScribe 的「键盘」页，开启 3 分钟会话后返回。" :
                    "打字无需完全访问。听写需在系统设置允许完全访问，再到 LocalScribe 的「键盘」页开启会话。"
                notice(help, guidance: true)
            }
            return
        }
        if let active = job {
            guard active.document == textDocumentProxy.documentIdentifier, active.ticket == status.ticket,
                  status.request == active.request, status.phase == .listening else { endJob(); return }
            job?.action = .stop
        } else {
            guard status.phase == .idle, menu == status.menu, status.menu.labels.indices.contains(preset) else {
                notice("主 App 仍在处理，请稍后再试")
                return
            }
            guard status.menu.canStart() else { notice(renewPrompt, guidance: true); return }
            board.cancelScrubbing()
            preferences.unload()
            discardComposition()
            hint.isHidden = true
            job = Job(document: textDocumentProxy.documentIdentifier, ticket: status.ticket, preset: preset, hold: hold)
            messageUntil = .distantPast
        }
        heartbeat = .distantPast
        poll()
    }

    @objc private func cancelTapped() { resetInput() }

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
        titleLabel.text = nil
        refreshKeyboard()
        if let current = bridge?.readCommand(), current.request == active.request {
            try? send(active, .cancel)
        }
        if let message { notice(message) }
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
        bindIfChanged()
        if composition.active && ProcessInfo.processInfo.systemUptime >= deadline {
            let pending = !composition.raw.isEmpty
            discardComposition()
            if pending { notice("输入已超时，本次未插入") }
        }
        if !hint.isHidden && !board.tracing && Date() >= messageUntil { hint.isHidden = true; hint.text = nil }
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
        if status.phase == .idle && !status.menu.canStart() {
            endJob(renewPrompt)
            return
        }
        if status.phase == .finished && compare.isHidden && active.hold == nil {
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
                titleLabel.textColor = MobilePalette.warning
                let firstLabel = choices.speech ? "X-ASR 初稿" : "原文"
                let secondLabel = choices.speech ? "Qwen3-ASR 校对" : "建议"
                preview.text = firstLabel + "\n" + (choices.first.isEmpty ? "未识别" : choices.first)
                    + (choices.second.isEmpty ? "" : "\n\n" + secondLabel + "\n" + choices.second)
                preview.setContentOffset(.zero, animated: false)
                keep.setTitle(choices.speech ? "插入初稿" : "插入原文", for: .normal)
                accept.setTitle(choices.speech ? "插入校对稿" : "插入建议", for: .normal)
                keep.isHidden = choices.first.isEmpty
                accept.isHidden = choices.second.isEmpty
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
        let label = menu.labels[preset]
        presets.setTitle(label.replacingOccurrences(of: " · ", with: "\n") + (menu.labels.count > 1 ? " ▾" : ""), for: .normal)
        presets.accessibilityLabel = "当前听写预设，" + label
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
        presets.isHidden = status?.phase != .idle || job != nil || composition.active || secure || layout.numeric
        presets.isEnabled = (menu?.labels.count ?? 0) > 1
        cancel.isHidden = job == nil
        refreshKeyboard()
        voiceClock.isHidden = job == nil || !compare.isHidden
        voiceMark.isHidden = voiceClock.isHidden
        if !compare.isHidden {
            record.isEnabled = false
            record.accessibilityLabel = nil
            record.setImage(nil, for: .normal)
            record.backgroundColor = MobilePalette.warning.withAlphaComponent(0.12)
            record.setTitleColor(MobilePalette.warning, for: .disabled)
            record.setTitle("请选择要插入的文字 · 剩余 \(status?.responseSeconds() ?? 0) 秒", for: .normal)
            return
        }
        let listening = job?.action == .start && status?.phase == .listening
        record.setTitleColor(.white, for: .disabled)
        guard let active = job else {
            let left = status?.phase == .idle ? (status?.menu.remaining() ?? 0) : 0
            let ready = left > KeyboardBridge.Menu.minimumStart
            let expiring = left > 0 && !ready
            let symbol = expiring ? "clock" : ready ? "mic.fill" : "mic"
            let color: UIColor = ready ? .white : expiring ? MobilePalette.warning : accent
            record.isEnabled = true
            record.backgroundColor = ready ? MobilePalette.action : MobilePalette.selection
            record.tintColor = color
            record.setTitleColor(color, for: .normal)
            record.setPreferredSymbolConfiguration(UIImage.SymbolConfiguration(
                pointSize: left > 0 ? 13 : 18, weight: .semibold), forImageIn: .normal)
            record.titleLabel?.font = .monospacedDigitSystemFont(ofSize: 12, weight: .medium)
            record.setImage(UIImage(systemName: symbol), for: .normal)
            record.setTitle(left > 0 ? String(format: " %d:%02d", left / 60, left % 60) : nil, for: .normal)
            record.accessibilityLabel = ready ? "开始听写，会话剩余 \(left) 秒" :
                expiring ? "会话剩余 \(left) 秒，查看重开方式" : "如何开启听写"
            return
        }
        record.setPreferredSymbolConfiguration(UIImage.SymbolConfiguration(pointSize: 18, weight: .semibold), forImageIn: .normal)
        record.titleLabel?.font = .systemFont(ofSize: 15, weight: .semibold)
        record.setTitleColor(.white, for: .normal)
        record.accessibilityLabel = nil
        record.isEnabled = listening && active.hold == nil
        record.backgroundColor = listening ? MobilePalette.recording : MobilePalette.action
        record.tintColor = .white
        record.setImage(UIImage(systemName: listening ? "stop.fill" : "waveform"), for: .normal)
        if active.hold != nil {
            record.setTitle(listening ? "  松手转录 · 上滑取消" : "  松手结束", for: .normal)
        } else {
            record.setTitle(listening ? "  停止并转录" : "  处理中", for: .normal)
        }
        let left = status?.menu.remaining() ?? 0
        let clock = String(format: "%02d:%02d", left / 60, left % 60)
        voiceClock.textColor = left <= KeyboardBridge.Menu.minimumStart ? MobilePalette.warning : MobilePalette.muted
        voiceMark.tintColor = listening ? MobilePalette.recording : accent
        voiceMark.image = UIImage(systemName: listening ? "waveform" : "text.alignleft")
        titleLabel.textColor = MobilePalette.ink
        if listening {
            let seconds = Int(Date().timeIntervalSince(active.started))
            if left <= KeyboardBridge.Menu.minimumStart {
                let untilStop = max(0, left - KeyboardBridge.Menu.finishReserve)
                voiceClock.text = "距停录 \(untilStop) 秒  ·  会话剩余 " + clock
            } else {
                voiceClock.text = "已录 \(seconds) 秒  ·  会话剩余 " + clock
            }
            if let envelope = status?.response,
               case let .preview(text)? = try? KeyboardBridge.decrypt(envelope, key: active.key,
                    request: active.request, ticket: active.ticket) {
                titleLabel.text = String(text.suffix(100))
            } else {
                titleLabel.text = "正在听  ·  " + (status?.menu.labels[active.preset] ?? "本机录音")
            }
        } else {
            let processing = status?.menu.verifies == true ? "正在本机校对" : "正在本机转录"
            voiceClock.text = "会话剩余 " + clock
            if status?.phase == .finished && active.hold != nil {
                titleLabel.text = "已停录，松手查看结果"
            } else if status?.phase == .processing || active.action == .stop {
                titleLabel.text = processing
            } else {
                titleLabel.text = "正在连接主 App"
            }
        }
    }
}
