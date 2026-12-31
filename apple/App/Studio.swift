import SwiftUI
import AVFoundation
#if os(macOS)
import AppKit
#endif

@MainActor
final class Studio: ObservableObject {
    enum Phase: String {
        case idle = "就绪", permission = "准备麦克风", installing = "正在导入", recording = "正在录音"
        case recognizing = "正在本机转录", writing = "正在优化"
    }
    enum Destination {
        case draft, command
        #if os(iOS)
        case keyboard
        #else
        case external(Focus?)
        case selection(Focus, String)
        #endif
    }

    @Published var recipe = Recipe() {
        didSet {
            #if !LS_RENDER
            recipe.remember(changesFrom: oldValue, defaults: .standard)
            #endif
        }
    }
    @Published var warm = ModelCache.initial {
        didSet {
            #if !LS_RENDER
            UserDefaults.standard.set(warm, forKey: "cache.enabled")
            ModelCache.configure(warm)
            #endif
        }
    }
    @Published var rulesMessage = ""
    @Published var mappings: [String: Int] = [:]
    @Published var perApp = false
    @Published var phase = Phase.idle
    @Published var text = ""
    @Published var learn = false { didSet { if !learn { correctionBase = nil } } }
    @Published private(set) var learned = ""
    private var correctionBase: String?

    // Called only by the editable draft binding. Programmatic restores,
    // history and keyboard transcripts are never considered corrections.
    func edited(_ value: String) {
        if learn && correctionBase == nil && !original.isEmpty { correctionBase = text }
        text = value
    }

    func learnEdit() {
        defer { correctionBase = nil }
        guard learn, let before = correctionBase, before != text else { return }
        var result: UnsafeMutablePointer<CChar>?
        defer { ls_free(result) }
        guard ls_correction(before, text, &result) == 0, let result,
              let rule = String(validatingUTF8: result), !rule.isEmpty,
              !recipe.dictionary.components(separatedBy: "\n").contains(rule) else { return }
        if !recipe.dictionary.isEmpty && !recipe.dictionary.hasSuffix("\n") { recipe.dictionary += "\n" }
        recipe.dictionary += rule
        learned = rule
    }

    func undoLearning() {
        guard !learned.isEmpty else { return }
        var lines = recipe.dictionary.components(separatedBy: "\n")
        if let n = lines.lastIndex(of: learned) { lines.remove(at: n) }
        recipe.dictionary = lines.joined(separator: "\n")
        learned = ""
    }

    func applyPreferences(dictionary: String, style: String) {
        correctionBase = nil
        learned = ""
        recipe.dictionary = dictionary
        recipe.style = style
    }
    @Published var original = ""
    @Published var suggestion = ""
    @Published var reviewReason = ""
    @Published var history: [String] = []
    @Published var remember = false { didSet { if !remember { history.removeAll() } } }
    @Published var message = ""
    @Published var level = 0.0
    @Published var elapsed = 0.0
    @Published var paused = false
    @Published var preview = ""
    @Published var accelerated = false {
        didSet {
            #if !LS_RENDER
            UserDefaults.standard.set(accelerated, forKey: "speech.metal")
            #endif
        }
    }
    @Published var remaining = 0
    @Published var autoInsert = false
    @Published var speechName = ""
    @Published var editorName = ""
    @Published var latency: TimeInterval?
    private let mic = Microphone()
    private var current = UUID()
    private var target = Destination.draft
    private var requestPreset: Int?
    private var pending: Task<Void, Never>?
    private var timer: Timer?
    private var sessionEnd: TimeInterval = 0
    private var stream: DictationStream?
    private var previewTask: Task<Void, Never>?
    private var now: TimeInterval { ProcessInfo.processInfo.systemUptime }
    var busy: Bool { phase != .idle }
    var session: Bool { remaining > 0 }
    var canRecord: Bool { !speechName.isEmpty && !session && (!busy || phase == .recording) }
    var activeModel: String { recipe.engine == .server ? recipe.model : editorName }

    #if os(iOS)
    private lazy var channel = KeyboardChannel(
        onStart: { [weak self] preset in
            guard let self, self.session, !self.busy, self.mic.isRunning else { return false }
            self.current = UUID()
            self.begin(.keyboard, preset: preset)
            return true
        },
        onStop: { [weak self] in self?.stop() },
        onCancel: { [weak self] in self?.cancel() })
    #else
    private var shortcuts: HotKeys?
    @Published var chords = Chord.defaults
    @Published var proposed = Chord.defaults
    @Published var showFloatingPreview = false

    func applyKeys() {
        guard !busy, let shortcuts else { return }
        guard shortcuts.replace(proposed, previous: chords) else {
            proposed = chords
            message = shortcuts.ready ? "快捷键重复或被占用，已恢复原组合" : "原组合也被占用，请另选快捷键"
            return
        }
        chords = proposed
        if let data = try? JSONEncoder().encode(chords) { UserDefaults.standard.set(data, forKey: "keys") }
        message = "快捷键已更新"
    }

    private let indicator = Indicator()
    #if !LS_RENDER
    private let pressure = DispatchSource.makeMemoryPressureSource(eventMask: [.warning, .critical])
    #endif
    #endif

    init(installHotKeys: Bool = true) {
        #if !LS_RENDER
        let defaults = UserDefaults.standard
        if ModelKind.speech.installed {
            speechName = defaults.string(forKey: ModelKind.speech.key) ?? "Whisper"
        }
        if ModelKind.editor.installed {
            editorName = defaults.string(forKey: ModelKind.editor.key) ?? "GGUF"
        }
        recipe.restore(defaults, installed: !editorName.isEmpty)
        accelerated = defaults.bool(forKey: "speech.metal")
        warm = defaults.object(forKey: "cache.enabled") as? Bool ?? ModelCache.initial
        ModelCache.configure(warm)
        do {
            if let rules = try PersonalRules.read() {
                applyPreferences(dictionary: rules.dictionary, style: rules.style ?? "")
                mappings = rules.apps.filter { (1...6).contains($0.value) }
            }
        } catch { rulesMessage = "无法读取已保存的规则" }
        #if os(macOS)
        pressure.setEventHandler { ModelCache.release() }
        pressure.activate()
        guard installHotKeys else { return }
        indicator.owner = self
        chords = Chord.load()
        proposed = chords
        shortcuts = HotKeys(chords) { [weak self] action in self?.handle(action) }
        if shortcuts?.ready == false { message = "部分快捷键已被占用，请使用窗口按钮" }
        #endif
        #endif
    }

    func storeRules(clear: Bool = false) {
        guard !busy && !session else { return }
        do {
            if clear {
                try PersonalRules.remove()
                applyPreferences(dictionary: "", style: "")
                mappings.removeAll()
                perApp = false
                rulesMessage = "已清空"
            } else {
                guard recipe.style.utf8.count <= 512 else { rulesMessage = "风格超过长度限制"; return }
                try PersonalRules(dictionary: recipe.dictionary, apps: mappings, style: recipe.style).save()
                rulesMessage = "已保存到本机"
            }
        } catch { rulesMessage = "无法更新本机规则，请检查存储权限" }
    }

    @Published var downloading = false

    func download(_ item: CatalogItem) {
        guard !busy && !session else { return }
        phase = .installing
        message = "下载并校验 " + item.name
        downloading = true
        pending = Task {
            defer { downloading = false; phase = .idle; pending = nil }
            do {
                try await item.fetch()
                if item.type == .speech { speechName = item.name }
                else { editorName = item.name; recipe.engine = .device }
                message = "已校验并启用 " + item.name
            } catch {
                message = Task.isCancelled ? "下载已取消" : (error as? Failure)?.message ?? "模型下载失败，请检查网络和存储空间"
            }
        }
    }

    func cancelDownload() {
        if downloading { pending?.cancel() }
    }

    func install(_ kind: ModelKind, _ url: URL, paired: Bool = false) {
        guard !busy && !session else { return }
        phase = .installing
        message = ""
        Task {
            do {
                try await Task.detached(priority: .userInitiated) { try kind.install(from: url, paired: paired) }.value
                if kind == .speech { speechName = url.lastPathComponent }
                else { editorName = url.lastPathComponent; recipe.engine = .device }
                message = paired ? "已导入语音模型和 Core ML 编码器" :
                    (kind == .speech ? "语音模型已导入" : "已启用本机文本优化")
            } catch { message = (error as? Failure)?.message ?? "模型导入失败，请检查可用空间和文件权限" }
            phase = .idle
        }
    }

    func resolve(useSuggestion: Bool) {
        correctionBase = nil
        text = useSuggestion ? suggestion : original
        reviewReason = ""
        suggestion = ""
        message = useSuggestion ? "已采用建议" : "已保留原文"
    }

    func clear() {
        correctionBase = nil
        text = ""; original = ""; suggestion = ""; reviewReason = ""
        history.removeAll(); latency = nil; message = ""
    }

    private func validate(_ settings: Recipe) throws {
        if settings.engine == .device && !ModelKind.editor.installed { throw Failure("请先导入 GGUF 指令模型") }
        if settings.engine == .server && settings.url.isEmpty { throw Failure("请先填写自托管服务地址") }
        if settings.engine != .plain && settings.preset == 7 &&
            settings.custom.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            throw Failure("请填写自定义指令")
        }
    }

    func toggle(_ destination: Destination = .draft) {
        if phase == .recording { stop(); return }
        guard !busy && !session else { return }
        prepare(destination)
    }

    #if os(iOS)
    func toggleSession() {
        if session { shutDown() }
        else if !busy {
            guard KeyboardBridge() != nil else { message = "App Group 未启用，请检查签名配置"; return }
            prepare(nil)
        }
    }
    #else
    private func handle(_ action: Int) {
        if action == 3 { cancel(); return }
        if action == 2 {
            if case .external = target, phase == .recording { stop() }
            else if phase == .permission { cancel() }
            return
        }
        if action == 4 {
            if case .selection = target, phase == .recording { stop(); return }
            guard !busy, autoInsert, recipe.engine == .device,
                  let field = Focus.capture(), let selected = field.selection(), !selected.isEmpty else {
                message = "选区编辑需要本机 LLM、写回授权和可编辑选区"; return
            }
            prepare(.selection(field, selected))
            return
        }
        if phase == .recording && action == 0 { stop(); return }
        guard !busy else { return }
        prepare(.external(autoInsert ? Focus.capture() : nil))
    }
    #endif

    private func prepare(_ destination: Destination?) {
        learnEdit()
        guard !speechName.isEmpty else { message = "请先导入语音模型"; return }
        // Resolve once, before permission UI can change the frontmost app.
        var preset: Int?
        #if os(macOS)
        if case .external? = destination, perApp, recipe.engine != .plain,
           let id = NSWorkspace.shared.frontmostApplication?.bundleIdentifier {
            preset = mappings[id.lowercased()]
        }
        #endif
        current = UUID()
        let id = current
        phase = .permission
        message = ""
        Task {
            let allowed = await Microphone.permission()
            guard current == id else { return }
            guard allowed else { phase = .idle; message = "请在系统设置中允许麦克风访问"; return }
            do {
                if destination == nil && warm {
                    let status = await withCheckedContinuation { resume in
                        ModelCache.queue.async {
                            ls_set_acceleration(0)
                            resume.resume(returning: ls_prepare(ModelKind.speech.file.path))
                        }
                    }
                    guard current == id else { return }
                    guard status == 0 else { throw Failure("语音模型无法预热") }
                }
                try mic.open()
                if let destination { begin(destination, preset: preset); return }
                #if os(iOS)
                do {
                    sessionEnd = now + 180
                    remaining = 180
                    phase = .idle
                    var labels = ["仅转录"]
                    if recipe.engine != .plain {
                        let count = recipe.custom.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? 6 : 7
                        let via = recipe.engine == .server ? "自托管" : "本机"
                        labels += Recipe.presets.prefix(count).map { via + " · " + $0 }
                    }
                    channel.open(menu: .init(labels: labels, initial: recipe.preset))
                    scheduleTimer()
                }
                #endif
            } catch {
                mic.close()
                phase = .idle
                message = (error as? Failure)?.message ?? "麦克风不可用，请检查设备和权限"
            }
        }
    }

    private func begin(_ destination: Destination, preset: Int? = nil) {
        requestPreset = preset
        target = destination
        phase = .recording
        stream = DictationStream(recipe, accelerated: accelerated && !session)
        preview = ""
        paused = false
        elapsed = 0
        level = 0
        latency = nil
        mic.begin()
        scheduleTimer()
        #if os(macOS)
        if case .external = destination { indicator.display(phase.rawValue) }
        if case .selection = destination { indicator.display("说出编辑指令") }
        #endif
    }

    private func scheduleTimer() {
        timer?.invalidate()
        let clock = Timer(timeInterval: 0.1, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
        RunLoop.main.add(clock, forMode: .common)
        timer = clock
    }

    private func tick() {
        if session {
            guard now < sessionEnd, mic.isRunning else { shutDown(); message = "键盘会话已结束"; return }
            let left = Int(ceil(sessionEnd - now))
            if left != remaining { remaining = left }
        }
        if phase == .recording {
            guard mic.isRunning else { shutDown(); message = "麦克风连接已中断"; return }
            let meter = mic.meter()
            elapsed = meter.elapsed
            level = meter.level
            #if os(macOS)
            if case .external = target { indicator.update("正在录音") }
            if case .selection = target { indicator.update("口述编辑") }
            #endif
            if meter.saturated && !paused {
                if session { stop(); return }
                paused = true
                message = "处理速度较慢，录音已暂停。可稍后继续。"
            }
            if elapsed >= (session ? 120 : 1800) { stop(); return }
            if meter.buffered >= 28_000 && previewTask == nil { updatePreview() }
        }
    }

    func togglePause() {
        guard phase == .recording && !session else { return }
        if paused && mic.meter().buffered >= 30 * 16000 { return }
        paused.toggle()
        mic.pause(paused)
        message = paused ? "录音已暂停，麦克风仍占用。暂停期间不处理输入。" : ""
    }

    private func updatePreview() {
        guard let stream else { return }
        let chunk = mic.drain()
        let id = current
        previewTask = Task {
            defer { if current == id { previewTask = nil } }
            do {
                try Task.checkCancellation()
                let result = try await stream.feed(chunk, final: false)
                guard current == id, phase == .recording, let result else { return }
                #if os(iOS)
                if session { channel.preview(result); return }
                #endif
                preview = result
            } catch {
                guard current == id && phase == .recording else { return }
                _ = mic.end()
                releaseAudio()
                fail(error, id)
            }
        }
    }

    private func releaseAudio() {
        if !session { timer?.invalidate(); timer = nil; mic.close() }
        level = 0
    }

    func cancel() {
        guard phase != .installing else { return }
        current = UUID()
        pending?.cancel()
        pending = nil
        previewTask?.cancel()
        previewTask = nil
        stream?.cancel()
        stream = nil
        preview = ""
        paused = false
        _ = mic.end()
        releaseAudio()
        target = .draft
        phase = .idle
        message = "已取消"
        #if os(macOS)
        indicator.hide()
        #endif
    }

    func shutDown() {
        if phase == .installing { return }
        #if os(iOS)
        if session { channel.close() }
        #endif
        remaining = 0
        cancel()
        message = ""
    }

    func stop() {
        guard phase == .recording, let stream else { return }
        elapsed = mic.meter().elapsed
        let lastPreview = previewTask
        paused = false
        let audio = mic.end()
        releaseAudio()
        let id = current
        var snapshot = recipe
        if let requestPreset {
            if requestPreset == 0 { snapshot.engine = .plain }
            else { snapshot.preset = requestPreset }
        }
        let config = snapshot
        let stopped = now
        phase = .recognizing
        #if os(macOS)
        indicator.update(phase.rawValue)
        #endif
        pending = Task {
            do {
                await lastPreview?.value
                try Task.checkCancellation()
                guard elapsed >= 0.2 else { stream.cancel(); throw Failure("录音太短") }
                guard let raw = try await stream.feed(audio, final: true), !raw.isEmpty else {
                    throw Failure("没有可用转录")
                }
                guard id == current else { return }
                preview = ""
                var instructions = config
                var source = raw
                var expand = false
                switch target {
                case .command:
                    source = text
                    instructions.custom = raw
                    instructions.preset = 7
                #if os(macOS)
                case .selection(_, let selected):
                    source = selected
                    // This is the only path with an external selection. Never
                    // route it to a server, even if the UI state later changes.
                    instructions.engine = .device
                    instructions.custom = raw
                    instructions.preset = 7
                #endif
                default: expand = true
                }
                try await process(source, instructions, id, stopped, expand: expand)
            } catch { fail(error, id) }
        }
    }

    func revise() {
        guard !busy && !session && !text.isEmpty && recipe.engine != .plain else { return }
        learnEdit()
        current = UUID()
        let id = current
        target = .draft
        phase = .writing
        pending = Task {
            do { try await process(text, recipe, id, now) }
            catch { fail(error, id) }
        }
    }

    private func process(_ source: String, _ settings: Recipe, _ id: UUID, _ stopped: TimeInterval,
                         expand: Bool = false) async throws {
        try Task.checkCancellation()
        if !session {
            original = source
            text = source
            suggestion = ""
            reviewReason = ""
        }
        let output: String
        var warning: String?
        do {
            // Match before validating any editor settings. Snippets never enter an editor.
            if expand, let expansion = try settings.expansion(source) {
                output = expansion
            } else if settings.engine == .plain {
                output = source
            } else {
                try validate(settings)
                phase = .writing
                #if os(macOS)
                indicator.update(phase.rawValue)
                #endif
                output = try await settings.edit(source)
                warning = Recipe.review(source, output)
            }
        } catch {
            guard current == id && !Task.isCancelled else { return }
            #if os(iOS)
            if case .keyboard = target {
                let reason = (error as? Failure)?.message ?? "改写失败"
                channel.finish(.review(source: source, candidate: nil, reason: reason))
                finish()
                return
            }
            #endif
            throw error
        }
        guard current == id && !Task.isCancelled else { return }
        latency = now - stopped
        if let warning {
            message = warning + "，未自动写入"
            if !session {
                suggestion = output
                reviewReason = warning
            }
            #if os(iOS)
            if case .keyboard = target {
                channel.finish(.review(source: source, candidate: output.isEmpty ? nil : output, reason: warning))
            }
            #endif
            finish()
            return
        }
        if !session {
            text = output
            if remember { history = Array(([output] + history).prefix(10)) }
        }
        message = "完成"
        switch target {
        #if os(iOS)
        case .keyboard: channel.finish(.insert(output))
        #else
        case .external(let field):
            guard let field, autoInsert, field.insert(output) else {
                message = "未写入，结果保留在窗口中"; break
            }
            message = "已写入原输入框"
        case .selection(let field, let selection):
            if !autoInsert || field.selection() != selection || !field.insert(output) {
                message = "选区已变化或不可写，结果保留在窗口中"
            } else { message = "已替换选区" }
        #endif
        default: break
        }
        finish()
    }

    private func fail(_ error: Error, _ id: UUID) {
        guard id == current else { return }
        message = (error as? Failure)?.message ?? "处理失败，未自动写入"
        #if os(iOS)
        if case .keyboard = target { channel.finish(nil) }
        #endif
        finish()
    }

    private func finish() {
        stream = nil
        preview = ""
        paused = false
        #if os(macOS)
        indicator.hide()
        #endif
        phase = .idle
        pending = nil
        target = .draft
    }
}
