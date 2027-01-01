import SwiftUI
import UniformTypeIdentifiers
import AVFoundation
#if os(macOS)
import AppKit
import ApplicationServices
#endif

#if !LS_RENDER
@main
#endif
struct LocalScribeApp: App {
    @StateObject private var studio = Studio()
    var body: some Scene {
        #if os(macOS)
        Window("LocalScribe", id: "studio") {
            Workspace(studio: studio)
                .frame(minWidth: 620, minHeight: 640)
        }
        .defaultSize(width: 720, height: 800)
        .windowResizability(.contentMinSize)
        MenuBarExtra("LocalScribe", systemImage: studio.phase == .recording ? "mic.fill" :
                     (studio.reviewReason.isEmpty ? "waveform" : "exclamationmark.bubble.fill")) {
            MenuCommands(studio: studio)
        }
        #else
        WindowGroup { Workspace(studio: studio) }
        #endif
    }
}

#if os(macOS)
private struct MenuCommands: View {
    @ObservedObject var studio: Studio
    @Environment(\.openWindow) var openWindow
    var body: some View {
        Button(studio.reviewReason.isEmpty ? "打开 LocalScribe" : "核对待确认的结果") {
            openWindow(id: "studio")
            NSApp.activate(ignoringOtherApps: true)
        }
        Button(studio.phase == .recording ? "停止听写" : "开始听写") {
            studio.toggle(.external(studio.autoInsert ? Focus.capture() : nil))
        }.disabled(!studio.canRecord)
        if studio.phase == .recording {
            Button(studio.paused ? "继续录音" : "暂停录音") { studio.togglePause() }
        }
        Button("取消") { studio.downloading ? studio.cancelDownload() : studio.cancel() }
            .disabled(!studio.busy || (studio.phase == .installing && !studio.downloading))
        if !studio.installedProfiles.isEmpty {
            Divider()
            Menu("识别模式 · " + studio.recipe.speech.title) {
                ForEach(studio.installedProfiles, id: \.self) { item in
                    Button { studio.select(item) } label: {
                        if studio.recipe.speech == item { Label(item.title, systemImage: "checkmark") }
                        else { Text(item.title) }
                    }
                }
            }.disabled(studio.busy)
        }
        Divider()
        Button("退出") { NSApplication.shared.terminate(nil) }.keyboardShortcut("q")
    }
}
#endif

private extension View {
    func surface() -> some View {
        #if os(iOS)
        mobileSurface()
        #else
        self.padding(18).frame(maxWidth: .infinity, alignment: .leading)
            .background(.background, in: RoundedRectangle(cornerRadius: 19))
            .overlay(RoundedRectangle(cornerRadius: 19).stroke(.primary.opacity(0.08)))
        #endif
    }
}

private final class Presentation: ObservableObject {
    init(page: Int) { self.page = page }
    @Published var page = 0
    @Published var bundleID = ""
    @Published var appPreset = 1
    @Published var clearingRules = false
    @Published var clearingDraft = false
    @Published var editingShortcuts = false
    @Published var picker: ModelKind?
    @Published var selected: CatalogItem?
    @Published var samples = Array(repeating: 0.04, count: 40)
    @Published var copied = false
    @Published var importing = false
    @Published var paired = false
}

struct Workspace: View {
    @ObservedObject var studio: Studio
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.scenePhase) private var scene
    @FocusState private var draftFocused: Bool
    @StateObject private var ui: Presentation
    @StateObject private var releases = ReleaseMonitor()
    @AppStorage("updates.automatic") private var automatic = false
    init(studio: Studio, page: Int = 0) {
        self.studio = studio
        _ui = StateObject(wrappedValue: Presentation(page: page))
    }
    #if os(iOS)
    @State private var showingService = false
    @State private var modelTab = 0
    private var accent: Color { Color(uiColor: MobilePalette.accent) }
    #else
    private let actionColor = Color(red: 0.314, green: 0.298, blue: 0.878)
    private let stopColor = Color(red: 0.78, green: 0.13, blue: 0.20)
    private var accent: Color {
        colorScheme == .dark ? Color(red: 0.718, green: 0.71, blue: 1) : actionColor
    }
    private var locationColor: Color {
        if remote { return colorScheme == .dark ? .orange : Color(red: 0.58, green: 0.29, blue: 0.03) }
        return colorScheme == .dark ? .mint : Color(red: 0.07, green: 0.44, blue: 0.33)
    }
    #endif
    private var recording: Bool { studio.phase == .recording }
    private var remote: Bool { studio.recipe.engine == .server }

    private var content: some View {
        #if os(iOS)
        mobileTabs
        #else
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                Image(systemName: "waveform").font(.title3.bold())
                    .foregroundStyle(.white).frame(width: 32, height: 32)
                    .background(actionColor.gradient, in: RoundedRectangle(cornerRadius: 10))
                    .accessibilityHidden(true)
                Text("LocalScribe").font(.system(.title3, design: .rounded).bold())
                Spacer(minLength: 4)
                HStack(spacing: 2) {
                    desktopTab(0, "听写", "mic", "1")
                    desktopTab(1, "模型", "square.3.layers.3d", "2")
                    desktopTab(2, "设置", "slider.horizontal.3", "3")
                }
                .padding(3)
                .background(.quaternary.opacity(0.48), in: RoundedRectangle(cornerRadius: 12))
                Spacer(minLength: 4)
                Label(remote ? "自托管改写" : "本机处理", systemImage: remote ? "network" : "checkmark.shield")
                    .font(.callout.weight(.medium)).foregroundStyle(locationColor)
            }
            .padding(.horizontal, 22).padding(.vertical, 16)
            ScrollViewReader { reader in
            ScrollView {
                VStack(alignment: .leading, spacing: 15) {
                    if ui.page != 0 { notice }
                    switch ui.page {
                    case 1: models
                    case 2: preferences
                    default:
                        if !studio.reviewReason.isEmpty && !studio.busy && !studio.session {
                            editor
                            notice
                        } else {
                            recorder
                            notice
                            editor
                        }
                    }
                }
                .frame(maxWidth: 780)
                .padding(.horizontal, 22).padding(.bottom, 24)
                .id("top")
            }
            .onChange(of: ui.page) { _, _ in reader.scrollTo("top", anchor: .top) }
            .onChange(of: studio.reviewReason) { _, value in
                if !value.isEmpty { reader.scrollTo("top", anchor: .top) }
            }
            .onChange(of: studio.phase) { _, value in
                if value == .recording && !studio.session { ui.page = 0; reader.scrollTo("top", anchor: .top) }
            }
            }
        }
        .background(colorScheme == .dark ? Color(red: 0.064, green: 0.067, blue: 0.103)
                                         : Color(red: 0.96, green: 0.966, blue: 0.982))
        #endif
    }

    var body: some View {
        content
        .tint(accent)
        #if !LS_RENDER
        .task { if automatic { releases.check() } }
        #endif
        .fileImporter(isPresented: $ui.importing, allowedContentTypes: [.data]) { result in
            defer { ui.picker = nil; ui.paired = false }
            if let kind = ui.picker, case .success(let url) = result { studio.install(kind, url, paired: ui.paired) }
        }
        .alert(ui.selected?.type.installed == true ? "下载并替换所选模型？" : "下载到本机？",
               isPresented: Binding(get: { ui.selected != nil }, set: { if !$0 { ui.selected = nil } }),
               presenting: ui.selected) { item in
            Button("下载 " + item.size) { studio.download(item) }
            Button("取消", role: .cancel) {}
        } message: { item in
            Text("从 Hugging Face 下载 " + item.name + "，校验通过后安装。下载过程不发送录音或草稿。")
        }
        .onChange(of: studio.level) { _, value in
            if recording { ui.samples.removeFirst(); ui.samples.append(max(0.04, value)) }
        }
        .onChange(of: studio.phase) { _, value in
            if value != .recording { ui.samples = Array(repeating: 0.04, count: 40) }
        }
        .onChange(of: studio.reviewReason) { _, value in
            if !value.isEmpty { ui.page = 0 }
        }
        .onChange(of: studio.recipe.url) { _, _ in studio.recipe.token = "" }
        .onChange(of: studio.text) { _, _ in ui.copied = false }
        #if os(iOS)
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didReceiveMemoryWarningNotification)) { _ in
            ModelCache.release()
        }
        .onChange(of: scene) { _, state in
            if state == .background && recording && !studio.session { studio.shutDown() }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.protectedDataWillBecomeUnavailableNotification)) { _ in
            studio.shutDown()
        }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.interruptionNotification)) { _ in
            studio.shutDown()
        }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification)) { event in
            if let reason = event.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt,
               reason == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue { studio.shutDown() }
        }
        .overlay {
            if scene != .active { Color(uiColor: .systemBackground).ignoresSafeArea().overlay(Text("LocalScribe").bold()) }
        }
        #endif
    }

    @ViewBuilder private var notice: some View {
        if !studio.message.isEmpty || studio.phase == .installing {
            HStack {
                if studio.phase == .installing { ProgressView().controlSize(.small) }
                Text(studio.message.isEmpty ? studio.phase.rawValue : studio.message)
                    .font(.callout).foregroundStyle(.secondary)
                Spacer()
                if studio.downloading {
                    Button("取消") { studio.cancelDownload() }
                } else if let item = studio.retryDownload {
                    Button("重试") { ui.selected = item }
                } else if studio.permissionDenied {
                    permissionLink
                }
            }
        }
    }

    @ViewBuilder private var permissionLink: some View {
        #if os(macOS)
        Link("打开设置", destination: URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Microphone")!)
        #else
        Link("打开设置", destination: URL(string: UIApplication.openSettingsURLString)!)
        #endif
    }

    private var hardware: some View {
        Link(destination: URL(string: "https://github.com/Banezzz/LocalScribe/blob/main/docs/hardware.md")!) {
            Label("查看设备选型指南", systemImage: "arrow.up.right.square")
        }.font(.callout)
    }

    private var profilePicker: some View {
        Picker("语音识别模式", selection: Binding(get: { studio.recipe.speech }, set: studio.select)) {
            ForEach(SpeechProfile.allCases, id: \.self) { item in Text(item.title).tag(item) }
        }.pickerStyle(.segmented).labelsHidden().disabled(studio.busy || studio.session)
    }

    #if os(macOS)
    private func desktopTab(_ tag: Int, _ title: String, _ symbol: String, _ key: KeyEquivalent) -> some View {
        let selected = ui.page == tag
        return Button { ui.page = tag } label: {
            Label(title, systemImage: symbol)
                .font(.callout.weight(selected ? .semibold : .medium))
                .padding(.horizontal, 12).frame(minHeight: 30)
                .foregroundStyle(selected ? accent : Color.secondary)
                .background(selected ? Color(nsColor: .controlBackgroundColor) : Color.clear,
                            in: RoundedRectangle(cornerRadius: 9))
                .contentShape(Rectangle())
        }.buttonStyle(.plain).keyboardShortcut(key)
        .disabled(studio.busy && studio.phase != .installing && tag != 0 && ui.page == 0)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private var recorder: some View {
        VStack(alignment: .leading, spacing: 13) {
            if let slot = studio.missingSpeech {
                installedShortcut
                welcome(slot)
            } else {
                if !studio.session { recorderControls }
                if !studio.session && !studio.busy {
                    Divider()
                    profilePicker
                    issue
                    writingControls
                }
            }
        }.surface()
    }

    private func welcome(_ slot: ModelKind) -> some View {
        let classic = slot == .speech
        let recommended = CatalogItem.all.first { $0.id == "base-q5_1" }
        return VStack(alignment: .leading, spacing: 14) {
            Text(classic ? "先选一个语音模型" : "准备" + studio.recipe.speech.title + "模式")
                .font(.title2.bold())
            profilePicker
            if classic, let model = recommended {
                HStack(spacing: 12) {
                    Image(systemName: "waveform.circle.fill").font(.largeTitle).foregroundStyle(accent)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(model.name).font(.headline)
                        Text("多语言  ·  约 60 MB  ·  低内存设备推荐").font(.caption).foregroundStyle(.secondary)
                    }
                }
                Text("下载一次即可离线听写。首次录音时再授权麦克风。")
                    .font(.callout).foregroundStyle(.secondary)
                Button { ui.selected = model } label: {
                    Label("下载 " + model.name, systemImage: "arrow.down.circle")
                        .font(.headline).foregroundStyle(.white)
                        .frame(maxWidth: .infinity, minHeight: 46)
                        .background(actionColor.gradient, in: RoundedRectangle(cornerRadius: 13))
                }.buttonStyle(.plain)
            } else {
                Text(studio.recipe.speech.detail).font(.callout)
                ForEach(studio.recipe.speech.requirements) { item in
                    let installed = !studio.name(item).isEmpty
                    Label(item.label + (installed ? " · 已安装" : " · 待导入"),
                          systemImage: installed ? "checkmark.circle.fill" : "circle")
                        .foregroundStyle(installed ? accent : Color.primary)
                }
                Text(classic ? "请选择 .bin 或 .lsasr 模型文件。" : "在电脑上按选型指南准备 .lsasr 文件，再逐个导入。")
                    .font(.callout).foregroundStyle(.secondary)
            }
            HStack {
                Button(classic ? "导入本机文件" : "导入" + slot.label) {
                    ui.paired = false
                    ui.picker = slot
                    ui.importing = true
                }.buttonStyle(.bordered)
                Spacer()
                Button("其他模型") { ui.page = 1 }
            }
            hardware
        }.disabled(studio.busy)
    }

    private var recorderControls: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                let state = studio.paused ? "已暂停" : studio.phase.rawValue
                Circle().fill(recording ? (studio.paused ? Color.orange : .red) : accent)
                    .frame(width: 8, height: 8)
                Text(state + "  ·  " + studio.recipe.speech.title).font(.headline)
                Spacer()
                if studio.busy && !recording { ProgressView().controlSize(.small) }
                Text(String(format: "%02d:%02d", Int(studio.elapsed) / 60, Int(studio.elapsed) % 60))
                    .font(.system(.title3, design: .monospaced).weight(.medium))
                    .foregroundStyle(recording ? Color.red : Color.secondary)
            }
            Text(studio.activeSpeech + (studio.recipe.engine == .plain ? "" : "  →  " + studio.activeModel))
                .font(.callout).lineLimit(1).truncationMode(.middle).foregroundStyle(.secondary)
            Button { studio.toggle() } label: {
                Label(recording ? (studio.recipe.speech.verifier == nil ? "停止并转录" : "停止并校对") :
                        (studio.busy ? studio.phase.rawValue : "开始听写"),
                      systemImage: recording ? "stop.fill" : "mic.fill")
                    .font(.headline).foregroundStyle(.white).lineLimit(1).minimumScaleFactor(0.75)
                    .frame(maxWidth: .infinity, minHeight: 54)
                    .background((studio.canRecord ? (recording ? stopColor : actionColor) : Color.secondary).gradient,
                                in: RoundedRectangle(cornerRadius: 13))
            }.buttonStyle(.plain).disabled(!studio.canRecord)
            if recording {
                HStack(spacing: 3) {
                    ForEach(ui.samples.indices, id: \.self) { i in
                        Capsule().fill(studio.paused ? Color.orange : .red)
                            .frame(maxWidth: .infinity).frame(height: 3 + 42 * ui.samples[i])
                    }
                }.frame(height: 46).accessibilityHidden(true)
            }
            if recording || studio.phase == .recognizing || studio.phase == .verifying {
                Text(studio.preview.isEmpty ? "本机转录预览" : String(studio.preview.suffix(300)))
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .lineLimit(4).truncationMode(.head).font(.body)
                    .accessibilityLabel("实时转录预览")
            }
            if studio.busy && studio.phase != .installing {
                HStack(spacing: 12) {
                    Spacer()
                    if recording {
                        Button(studio.paused ? "继续" : "暂停") { studio.togglePause() }
                            .buttonStyle(.bordered).controlSize(.large)
                    }
                    Button("取消") { studio.cancel() }.buttonStyle(.bordered).controlSize(.large)
                }
            }
            if !studio.busy {
                Button {
                    ui.editingShortcuts = true
                    ui.page = 2
                } label: {
                    HStack(spacing: 10) {
                        ForEach(0..<3, id: \.self) { index in
                            Text(studio.chords[index].name)
                                .font(.system(.caption, design: .monospaced).weight(.medium))
                                .padding(.vertical, 4).padding(.horizontal, 7)
                                .background(accent.opacity(0.1), in: RoundedRectangle(cornerRadius: 5))
                            Text(Chord.labels[index]).font(.caption).foregroundStyle(.secondary)
                            Spacer(minLength: 3)
                        }
                        Image(systemName: "keyboard").foregroundStyle(accent)
                    }.contentShape(Rectangle())
                }.buttonStyle(.plain).help("配置全局快捷键和浮窗")
            }
        }
    }

    #else
    private var mobileTabs: some View {
        TabView(selection: $ui.page) {
            MobilePage(title: "LocalScribe", icon: "waveform", studio: studio) {
                mobileHome
            }.tabItem { Label("听写", systemImage: "mic") }.tag(0)
            MobilePage(title: "键盘", icon: "keyboard", studio: studio) {
                mobileStatus
                MobileKeyboard(studio: studio) { ui.page = 0 }
            }.tabItem { Label("键盘", systemImage: "keyboard") }.tag(3)
            MobilePage(title: "模型", icon: "square.3.layers.3d", studio: studio) {
                mobileStatus
                models
            }.tabItem { Label("模型", systemImage: "square.3.layers.3d") }.tag(1)
            MobilePage(title: "设置", icon: "slider.horizontal.3", studio: studio) {
                mobileStatus
                preferences
            }.tabItem { Label("设置", systemImage: "slider.horizontal.3") }.tag(2)
        }
        .onChange(of: studio.phase) { _, phase in
            if phase == .recording && !studio.session { ui.page = 0 }
        }
        .onChange(of: ui.page) { _, _ in draftFocused = false }
    }

    // The microphone must remain reachable even after a deliberate tab change.
    @ViewBuilder private var mobileStatus: some View {
        if studio.session && ui.page != 3 {
            Button { ui.page = 3 } label: {
                HStack {
                    Label("键盘会话进行中", systemImage: "mic.fill")
                    Spacer()
                    Text(String(format: "%02d:%02d", studio.remaining / 60, studio.remaining % 60))
                        .monospacedDigit()
                    Image(systemName: "chevron.right")
                }.frame(minHeight: 44)
            }
        } else if ui.page != 0 && !studio.session && studio.busy && studio.phase != .installing {
            HStack {
                Button { ui.page = 0 } label: {
                    Label(studio.phase.rawValue, systemImage: "waveform").frame(minHeight: 44)
                }
                Spacer()
                if recording { Button("停止") { studio.stop() }.frame(minHeight: 44) }
                Button("取消", role: .destructive) { studio.cancel() }.frame(minHeight: 44)
            }
        }
        if studio.message != "完成" { notice }
    }

    @ViewBuilder private var mobileHome: some View {
        if !studio.reviewReason.isEmpty {
            mobileStatus
            editor
        } else if !studio.session {
            if let slot = studio.missingSpeech {
                mobileStatus
                installedShortcut
                MobileSetup(studio: studio, slot: slot, download: { ui.selected = $0 }, pick: {
                    ui.picker = $0
                    ui.paired = false
                    ui.importing = true
                }, models: { modelTab = slot == .speech ? 1 : 0; ui.page = 1 }, keyboard: { ui.page = 3 })
            } else {
                MobileRecorder(studio: studio, samples: ui.samples)
                mobileStatus
                if !studio.busy {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Label("识别模式", systemImage: "waveform").foregroundStyle(.secondary)
                            Spacer()
                            Picker("识别模式", selection: Binding(get: { studio.recipe.speech }, set: studio.select)) {
                                ForEach(SpeechProfile.allCases, id: \.self) { item in
                                    Text(item.title + (studio.installedProfiles.contains(item) ? "" : " · 待配置")).tag(item)
                                }
                            }.labelsHidden().pickerStyle(.menu)
                        }.font(.callout)
                        issue
                        Divider()
                        writingControls
                    }.mobileSurface()
                }
            }
            if !studio.busy { editor }
        } else {
            mobileStatus
            Text("结束键盘会话后可在此听写和编辑草稿。").font(.callout).foregroundStyle(.secondary)
        }
    }
    #endif

    @ViewBuilder private var installedShortcut: some View {
        if let profile = studio.installedProfiles.first(where: {
            $0.configurationIssue(language: studio.recipe.language, mode: studio.recipe.mode) == nil
                && $0.memoryIssue == nil
        }) {
            Button { studio.select(profile) } label: {
                HStack {
                    Image(systemName: "checkmark.circle.fill")
                    Text("改用已安装的" + profile.title + "模式")
                    Spacer()
                    Image(systemName: "chevron.right").font(.caption)
                }.frame(minHeight: 38).contentShape(Rectangle())
            }.buttonStyle(.plain).foregroundStyle(accent).disabled(studio.busy || studio.session)
        }
    }

    private var writingControls: some View {
        VStack(alignment: .leading, spacing: 9) {
            ViewThatFits(in: .horizontal) {
                HStack { selectors }
                VStack(alignment: .leading) { selectors }
            }
            if studio.recipe.engine != .plain { presets }
            if remote {
                Text("改写会将文字、指令与风格偏好发送到自托管服务。录音留在本机。")
                    .font(.caption).foregroundStyle(.orange)
                Button("配置服务") {
                    #if os(iOS)
                    showingService = true
                    #endif
                    ui.page = 2
                }
            } else if studio.recipe.engine == .device && studio.editorName.isEmpty {
                Button("选择改写模型，或切换为仅转录") { ui.page = 1 }
            }
        }.pickerStyle(.menu)
    }

    @ViewBuilder private var selectors: some View {
        Picker("语音", selection: $studio.recipe.language) {
            ForEach(Recipe.languages, id: \.0) { item in Text(item.1).tag(item.0) }
        }
        Picker("文字处理", selection: $studio.recipe.engine) {
            ForEach(Engine.allCases, id: \.rawValue) { engine in Text(engine.title).tag(engine) }
        }
    }

    @ViewBuilder private var issue: some View {
        if let text = studio.speechIssue {
            Text(text).font(.caption).foregroundStyle(.orange)
            Button("改用自动识别和轻度清理") {
                studio.recipe.language = "auto"
                studio.recipe.mode = 1
            }
        }
    }

    private var speechControls: some View {
        VStack(alignment: .leading, spacing: 8) {
            profilePicker
            Text(studio.recipe.speech.detail).font(.callout).foregroundStyle(.secondary)
            issue
            hardware
        }.disabled(studio.busy || studio.session)
    }

    private var presets: some View {
        VStack(alignment: .leading) {
            Picker("优化预设", selection: $studio.recipe.preset) {
                ForEach(Recipe.presets.indices, id: \.self) { index in Text(Recipe.presets[index]).tag(index + 1) }
            }
            if studio.recipe.preset == 7 {
                TextField("例如，改成简短的项目进展", text: $studio.recipe.custom, axis: .vertical)
                    .textFieldStyle(.roundedBorder)
                Text("指令仅本次运行有效。").font(.caption).foregroundStyle(.secondary)
            }
        }
    }

    private var editor: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(studio.reviewReason.isEmpty ? "草稿" : "核对文字").font(.headline)
                if let latency = studio.latency {
                    Text(String(format: "%.2f 秒", latency)).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                }
                Spacer()
                if !studio.text.isEmpty {
                    Button(ui.copied ? "已复制" : (studio.reviewReason.isEmpty ? "复制" : "复制草稿")) {
                        #if os(macOS)
                        NSPasteboard.general.clearContents()
                        NSPasteboard.general.setString(studio.text, forType: .string)
                        #else
                        UIPasteboard.general.setItems([[UTType.plainText.identifier: studio.text]],
                            options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(60)])
                        #endif
                        ui.copied = true
                    }
                }
                if !studio.text.isEmpty || !studio.history.isEmpty || !studio.reviewReason.isEmpty
                    || !studio.original.isEmpty || !studio.chosenInstruction.isEmpty {
                    Button { ui.clearingDraft = true } label: {
                        #if os(iOS)
                        Image(systemName: "trash").frame(width: 44, height: 44)
                        #else
                        Label("清空", systemImage: "trash")
                        #endif
                    }
                    .accessibilityLabel("清空草稿与本次记录")
                    .confirmationDialog("清空草稿与本次记录？", isPresented: $ui.clearingDraft, titleVisibility: .visible) {
                        Button("清空", role: .destructive) { studio.clear() }
                    }
                }
            }
            if !studio.reviewReason.isEmpty {
                ReviewCard(studio: studio)
            } else {
                if !studio.chosenInstruction.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("已核对的口述指令").font(.caption.bold())
                        Text(studio.chosenInstruction).textSelection(.enabled)
                        HStack {
                            Button("填入自定义预设") {
                                studio.recipe.custom = studio.chosenInstruction
                                studio.recipe.preset = 7
                                studio.chosenInstruction = ""
                            }
                            Button("丢弃") { studio.chosenInstruction = "" }
                        }
                        Text("不会自动执行。选用自托管后，应用预设会把指令和文字发到所选服务。")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
                TextEditor(text: Binding(get: { studio.text }, set: studio.edited))
                    .focused($draftFocused)
                    .onChange(of: draftFocused) { _, focused in if !focused { studio.learnEdit() } }
                    .font(.body).scrollContentBackground(.hidden)
                    .autocorrectionDisabled()
                    .frame(minHeight: studio.text.isEmpty && !draftFocused ? 54 : 130)
                    .overlay(alignment: .topLeading) {
                        if studio.text.isEmpty {
                            #if os(iOS)
                            Text("听写后在这里修改，也可以直接输入。")
                                .font(.callout).foregroundStyle(.secondary).padding(6).allowsHitTesting(false)
                            #else
                            Text("转录结果会出现在这里，也可以直接输入文字。")
                                .foregroundStyle(.tertiary).padding(6).allowsHitTesting(false)
                            #endif
                        }
                    }
                if !studio.text.isEmpty || draftFocused || !studio.original.isEmpty {
                    Divider()
                    draftTools
                }
                if let draft = studio.previousDraft {
                    Button { studio.restoreDraft(draft) } label: {
                        Label("找回上一稿", systemImage: "arrow.uturn.backward")
                            .frame(minHeight: 32)
                    }
                    .accessibilityHint("将上一稿恢复到编辑框，保留当前内容在本次会话记录")
                }
            }
            if !studio.learned.isEmpty {
                HStack {
                    Text("本次已学习 " + studio.learned).font(.caption).lineLimit(2)
                    Spacer()
                    Button("撤销") { studio.undoLearning() }
                    if studio.learn { Button("关闭学习") { studio.learn = false } }
                }
            }
            if studio.reviewReason.isEmpty && !studio.history.isEmpty {
                DisclosureGroup("本次会话记录") {
                    ForEach(studio.history, id: \.self) { draft in
                        Button { studio.restoreDraft(draft) } label: {
                            Text(draft).lineLimit(2)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }.disabled(draft == studio.text)
                    }
                }
            }
        }.surface().disabled(studio.busy || studio.session)
    }

    private var draftTools: some View {
        HStack {
            Text("\(studio.text.count) 字").font(.caption).foregroundStyle(.secondary)
            #if os(iOS)
            if draftFocused { Button("收起键盘") { draftFocused = false } }
            if !studio.original.isEmpty && studio.text != studio.original || studio.recipe.engine != .plain {
                Spacer()
                Menu {
                    if !studio.original.isEmpty && studio.text != studio.original {
                        Button("恢复原文") { studio.resolve(useSuggestion: false) }
                    }
                    if studio.recipe.engine != .plain {
                        Button("口述编辑") { studio.toggle(.command) }.disabled(!studio.canRecord || studio.text.isEmpty)
                        Button("应用预设") { studio.revise() }.disabled(studio.text.isEmpty)
                    }
                } label: {
                    Label("编辑", systemImage: "wand.and.stars").frame(minHeight: 44)
                }
            }
            #else
            Spacer()
            if !studio.original.isEmpty && studio.text != studio.original {
                Button("恢复原文") { studio.resolve(useSuggestion: false) }
            }
            if studio.recipe.engine != .plain {
                Button("口述编辑") { studio.toggle(.command) }.disabled(!studio.canRecord || studio.text.isEmpty)
                Button("应用预设") { studio.revise() }.disabled(studio.text.isEmpty)
            }
            #endif
        }
    }

    @ViewBuilder private var models: some View {
        #if os(iOS)
        Picker("模型操作", selection: $modelTab) {
            Text("管理与导入").tag(0)
            Text("下载模型").tag(1)
        }.pickerStyle(.segmented)
        if modelTab == 0 { installedModels }
        else { catalog }
        #else
        installedModels
        catalog
        #endif
    }

    @ViewBuilder private var installedModels: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("语音识别").font(.headline)
            speechControls
            #if os(iOS)
            if let missing = studio.missingSpeech {
                Label("尚需导入" + missing.label, systemImage: "arrow.down.circle")
                    .font(.callout).foregroundStyle(Color(uiColor: MobilePalette.warning))
                if missing == .speech {
                    Button("从目录选择语音模型") { modelTab = 1 }.frame(minHeight: 44)
                }
            } else {
                Button { ui.page = 0 } label: {
                    HStack {
                        Label("已就绪", systemImage: "checkmark.circle.fill")
                        Spacer()
                        Text("前往听写")
                        Image(systemName: "chevron.right").font(.footnote)
                    }.frame(minHeight: 44)
                }
            }
            Divider()
            Text("实时识别与校对").font(.headline)
            #endif
            Text("经典模型保持独立。两种 X-ASR 共用一个位置，两个校对模型分别保存。")
                .font(.caption).foregroundStyle(.secondary)
            ForEach([ModelKind.preview, .small, .large]) { slot in
                Divider()
                modelRow(slot, slot.label, studio.name(slot))
            }
            DisclosureGroup("准备 X-ASR 和 Qwen3-ASR") {
                VStack(alignment: .leading, spacing: 6) {
                    Text("在电脑上的项目目录执行，按需选择模型。每个 .lsasr 文件单独导入对应位置。")
                    Text("python3 models/download.py x-asr-160")
                        .font(.system(.caption, design: .monospaced)).textSelection(.enabled)
                    Text("需要均衡或精准时，再下载对应的校对包。")
                    Text("python3 models/download.py qwen3-asr-0.6b\npython3 models/download.py qwen3-asr-1.7b")
                        .font(.system(.caption, design: .monospaced)).textSelection(.enabled)
                    Text("选择 480 ms 版本时，把 x-asr-160 换成 x-asr-480。")
                    Text("极速只需 X-ASR。均衡和精准还需要对应的校对模型，权重约 1 GB 和 2.4 GB。")
                }.font(.caption).padding(.top, 8)
            }
        }.surface().disabled(studio.busy || studio.session)
        VStack(alignment: .leading, spacing: 15) {
            Text("经典识别和文字优化").font(.headline)
            modelRow(.speech, ModelKind.speech.label, studio.speechName)
            #if os(macOS)
            DisclosureGroup("配对导入 Core ML 编码器") {
                Text("选择 Whisper 的 .bin 文件，另需同目录对应的「模型名-encoder.mlmodelc」。需构建支持 Core ML。常规导入会移除旧配对。")
                    .font(.caption).foregroundStyle(.secondary)
                Button("选择配对模型…") { ui.paired = true; ui.picker = .speech; ui.importing = true }
            }
            #endif
            Divider()
            modelRow(.editor, "文字优化 · GGUF", studio.editorName)
            Text("语音模型根据文件内容识别，支持 Whisper .bin 和 SenseVoice / Paraformer .lsasr。改写使用带对话模板的 GGUF。")
                .font(.caption).foregroundStyle(.secondary)
            DisclosureGroup("准备 .lsasr 模型") {
                Text("在电脑上的项目目录执行其中一条命令，再把生成的单文件导入本机。")
                Text("python3 models/download.py sensevoice-int8\npython3 models/download.py paraformer-int8")
                    .font(.system(.caption, design: .monospaced)).textSelection(.enabled)
            }.font(.callout)
        }.surface().disabled(studio.busy || studio.session)
    }

    private var catalog: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("模型目录").font(.headline)
            Text("仅在确认后下载。文件大小不代表运行内存，手机建议先试 Tiny 或 Base。")
                .font(.caption).foregroundStyle(.secondary)
            ForEach(CatalogItem.all) { item in
                Divider()
                HStack {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(item.name).font(.callout.bold())
                        Text(item.note + "  ·  " + item.size).font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button { ui.selected = item } label: {
                        Image(systemName: "arrow.down.circle").font(.title2).frame(width: 38,height: 38)
                    }.buttonStyle(.plain).foregroundStyle(accent).accessibilityLabel("下载 " + item.name)
                }
            }
        }.surface().disabled(studio.busy || studio.session)
    }

    private func modelRow(_ kind: ModelKind, _ label: String, _ name: String) -> some View {
        HStack {
            Image(systemName: name.isEmpty ? "circle.dashed" : "checkmark.circle.fill")
                .foregroundStyle(name.isEmpty ? Color.secondary : accent)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 5) {
                Text(label).font(.callout.bold())
                Text(name.isEmpty ? "尚未导入" : name).lineLimit(2).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Button("导入文件") { ui.paired = false; ui.picker = kind; ui.importing = true }.buttonStyle(.bordered)
        }
    }

    @ViewBuilder private var preferences: some View {
        #if os(iOS)
        speechSettings
        DisclosureGroup {
            rules.padding(.top, 10)
        } label: {
            Label("个人词典与风格", systemImage: "character.book.closed")
        }.surface()
        DisclosureGroup(isExpanded: $showingService) {
            serviceSettings.padding(.top, 10)
        } label: {
            Label("自托管文字优化", systemImage: "network")
        }.surface()
        SyncCard(studio: studio).surface().disabled(studio.busy || studio.session)
        DisclosureGroup {
            updateSettings.padding(.top, 10)
        } label: {
            Label("版本更新", systemImage: "arrow.triangle.2.circlepath")
        }.surface()
        #else
        speechSettings
        rules
        SyncCard(studio: studio).surface().disabled(studio.busy || studio.session)
        serviceSettings
        updateSettings
        #endif
    }

    private var speechSettings: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("听写设置").font(.headline)
            Picker("初步处理", selection: $studio.recipe.mode) {
                ForEach(Recipe.modes.indices, id: \.self) { index in Text(Recipe.modes[index]).tag(index) }
            }.pickerStyle(.menu)
            Toggle("保留模型权重，加快下次听写", isOn: $studio.warm)
            Text("仅缓存模型，不保留录音。内存紧张时自动释放。")
                .font(.caption).foregroundStyle(.secondary)
            Toggle("本次运行记住最近 10 条草稿", isOn: $studio.remember)
            Text("开启后可在草稿区找回被替换的文字。内容只在内存中，清空、关闭记录或退出后移除。")
                .font(.caption).foregroundStyle(.secondary)
            Toggle("启用 Metal 加速", isOn: $studio.accelerated)
            Text("仅在模型及构建支持时生效。键盘会话使用 CPU。主应用一次最多录制 30 分钟。")
                .font(.caption).foregroundStyle(.secondary)
            #if os(macOS)
            Toggle("全局听写后写回原输入框", isOn: $studio.autoInsert)
                .onChange(of: studio.autoInsert) { _, value in
                    if value {
                        let options = [kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String: true]
                        _ = AXIsProcessTrustedWithOptions(options as CFDictionary)
                    }
                }
            Text("授权辅助功能后写入可编辑的原输入框。只有按 \(studio.chords[3].name) 才读取选区并在本机按口述指令改写。")
                .font(.caption).foregroundStyle(.secondary)
            KeySettings(studio: studio, expanded: $ui.editingShortcuts)
            #endif
        }.toggleStyle(.switch).surface().disabled(studio.busy || studio.session)
    }

    private var serviceSettings: some View {
        VStack(alignment: .leading, spacing: 12) {
            #if os(macOS)
            Text("自托管文字优化").font(.headline)
            #endif
            Text("只在听写页选中自托管时发送本次文字、指令和风格偏好。服务设置仅在当前进程有效。")
                .font(.caption).foregroundStyle(.secondary)
            Group {
                TextField("https://主机/v1/chat/completions", text: $studio.recipe.url)
                TextField("模型 ID", text: $studio.recipe.model)
                SecureField("访问凭据", text: $studio.recipe.token)
            }.autocorrectionDisabled().textFieldStyle(.roundedBorder)
            Button("清除连接信息") {
                studio.recipe.url = ""; studio.recipe.model = "localscribe"; studio.recipe.token = ""
                if remote { studio.recipe.engine = .plain }
            }
        }
        #if os(macOS)
        .surface()
        #else
        .textInputAutocapitalization(.never)
        #endif
        .disabled(studio.busy || studio.session)
    }

    private var updateSettings: some View {
        VStack(alignment: .leading, spacing: 10) {
            Toggle("打开窗口时向 GitHub 检查更新", isOn: $automatic)
                .toggleStyle(.switch).onChange(of: automatic) { _, value in
                    if value { releases.check() } else { releases.cancel() }
                }
            Text("包含预览版。仅检查公开发布信息，不自动下载或安装。")
                .font(.caption).foregroundStyle(.secondary)
            HStack {
                Button("立即检查") { releases.check() }
                Link("打开发行页面", destination: URL(string: "https://github.com/Banezzz/LocalScribe/releases")!)
            }
            if !releases.note.isEmpty { Text(releases.note).font(.caption) }
        }
        #if os(macOS)
        .surface()
        #endif
    }

    private var rules: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("个人词典与短语").font(.headline)
            Text("每行一个词，或用 Git Hub=>GitHub 纠正写法。原文模式跳过纠正。")
            Text("整句命中短语时直接展开，跳过改写和联网。用 \\n 换行。")
            Text("::周报=>本周进展\\n下周计划").font(.system(.caption, design: .monospaced))
            Button("添加开发与金融术语") {
                guard let url = Bundle.main.url(forResource: "professional", withExtension: "txt"),
                      let txt = try? String(contentsOf: url, encoding: .utf8) else {
                    studio.rulesMessage = "未找到内置术语表"
                    return
                }
                let existing = Set(studio.recipe.dictionary.split(whereSeparator: \.isNewline))
                let incoming = txt.split(whereSeparator: \.isNewline).filter { !existing.contains($0) }
                if incoming.isEmpty { studio.rulesMessage = "术语已在词典中"; return }
                let updated = [studio.recipe.dictionary, incoming.joined(separator: "\n")]
                    .filter { !$0.isEmpty }.joined(separator: "\n")
                guard updated.utf8.count <= 32768 else { studio.rulesMessage = "词典空间不足"; return }
                studio.recipe.dictionary = updated
            }.buttonStyle(.bordered)
            TextEditor(text: $studio.recipe.dictionary).font(.body).frame(minHeight: 92)
                .autocorrectionDisabled().padding(6).background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 10))
            Toggle("从手动修改的听写草稿学习纠错", isOn: $studio.learn).toggleStyle(.switch)
            Text("仅本次运行有效。离开草稿时提取单条替换规则，可撤销。不保存草稿全文。")
                .font(.caption).foregroundStyle(.secondary)
            Divider()
            Text("风格偏好").font(.headline)
            TextField("例如，保留英文术语，使用短句", text: $studio.recipe.style, axis: .vertical)
                .textFieldStyle(.roundedBorder).autocorrectionDisabled()
            Text("\(studio.recipe.style.utf8.count) / 512 字节 · 选择自托管时会随指令一起发送")
                .font(.caption).foregroundStyle(studio.recipe.style.utf8.count > 512 ? Color.red : Color.secondary)
            #if os(macOS)
            Divider()
            appRules.font(.body)
            #endif
            Text("编辑后立即生效。仅点击保存时将本栏内容写到本机。")
            HStack {
                Button("保存到本机") { studio.storeRules() }
                Button("清空", role: .destructive) { ui.clearingRules = true }
                Spacer()
                Text(studio.rulesMessage).foregroundStyle(.secondary)
            }.font(.callout)
            .confirmationDialog("清空词典、风格、短语和应用规则？", isPresented: $ui.clearingRules) {
                Button("清空并移除本机副本", role: .destructive) { studio.storeRules(clear: true) }
            }
        }.font(.callout)
        #if os(macOS)
        .surface()
        #endif
        .disabled(studio.busy || studio.session)
        .onChange(of: studio.recipe.dictionary) { _, _ in resetRulesMessage() }
        .onChange(of: studio.recipe.style) { _, _ in resetRulesMessage() }
        .onChange(of: studio.mappings) { _, _ in resetRulesMessage() }
    }

    private func resetRulesMessage() {
        if !studio.recipe.dictionary.isEmpty || !studio.recipe.style.isEmpty || !studio.mappings.isEmpty || studio.rulesMessage != "已清空" {
            studio.rulesMessage = ""
        }
    }

    #if os(macOS)
    private func pickApplication() {
        let picker = NSOpenPanel()
        picker.title = "选择使用独立预设的应用"
        picker.prompt = "使用所选应用"
        picker.allowedContentTypes = [.applicationBundle]
        picker.canChooseFiles = true
        picker.canChooseDirectories = false
        picker.treatsFilePackagesAsDirectories = false
        picker.allowsMultipleSelection = false
        picker.directoryURL = URL(fileURLWithPath: "/Applications", isDirectory: true)
        guard picker.runModal() == .OK, let url = picker.url else { return }
        guard let id = Bundle(url: url)?.bundleIdentifier, !id.isEmpty else {
            studio.rulesMessage = "未找到应用标识"
            return
        }
        ui.bundleID = id
        ui.appPreset = studio.mappings[id.lowercased()] ?? ui.appPreset
    }

    private var appRules: some View {
        VStack(alignment: .leading, spacing: 10) {
            Toggle("本次运行按应用选用预设", isOn: $studio.perApp).toggleStyle(.switch)
            Text("仅在全局听写开始时匹配前台应用的 Bundle ID。保持你选择的文字处理方式。")
                .font(.caption).foregroundStyle(.secondary)
            HStack {
                TextField("如 com.apple.mail", text: $ui.bundleID)
                    .textFieldStyle(.roundedBorder).autocorrectionDisabled()
                Button("选择应用…") { pickApplication() }
            }
            HStack {
                Picker("预设", selection: $ui.appPreset) {
                    ForEach(1...6, id: \.self) { n in Text(Recipe.presets[n - 1]).tag(n) }
                }.labelsHidden().frame(width: 140)
                Button("添加或更新") {
                    studio.mappings[ui.bundleID.lowercased()] = ui.appPreset
                    ui.bundleID = ""
                }.disabled(ui.bundleID.range(of: #"^[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)+$"#, options: .regularExpression) == nil)
            }
            ForEach(studio.mappings.keys.sorted(), id: \.self) { bundle in
                if let n = studio.mappings[bundle] {
                    HStack {
                        Text(bundle).lineLimit(1)
                        Spacer()
                        Text(Recipe.presets[n - 1]).foregroundStyle(.secondary)
                        Button("移除") { studio.mappings.removeValue(forKey: bundle) }
                    }.font(.callout)
                }
            }
        }
    }
    #endif
}

private struct ReviewCard: View {
    @ObservedObject var studio: Studio
    private var speech: Bool { studio.speechCheck != nil }
    private var command: Bool { studio.speechCheck?.command == true }
    private var first: String { studio.speechCheck?.initial ?? studio.original }
    private var second: String { studio.speechCheck?.verified ?? studio.suggestion }

    // Cap the diff on long passages. The full source and suggestion remain visible.
    private func highlight(_ value: String, from other: String, color: Color) -> AttributedString {
        guard max(value.utf8.count, other.utf8.count) < 1024, max(value.count, other.count) <= 400 else {
            return AttributedString(value)
        }
        let changes = Set(value.difference(from: other).insertions.compactMap { change -> Int? in
            if case let .insert(offset, _, _) = change { return offset }
            return nil
        })
        var marked = AttributedString()
        for (index, ch) in value.enumerated() {
            var part = AttributedString(String(ch))
            if changes.contains(index) {
                part.backgroundColor = color.opacity(0.27)
                part.font = .body.bold()
            }
            marked.append(part)
        }
        return marked
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Label(studio.reviewReason, systemImage: "exclamationmark.triangle.fill")
                .font(.subheadline.bold()).symbolRenderingMode(.multicolor)
            Divider()
            VStack(alignment: .leading, spacing: 5) {
                Text(speech ? "X-ASR 初稿" : "原文").font(.caption.bold()).foregroundStyle(.secondary)
                Text(highlight(first.isEmpty ? "未识别" : first, from: second, color: .orange))
                    .textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
            }
            if !second.isEmpty {
                VStack(alignment: .leading, spacing: 5) {
                    Text(speech ? "Qwen3-ASR 校对稿" : "建议").font(.caption.bold()).foregroundStyle(.secondary)
                    Text(highlight(second, from: first, color: .mint))
                        .textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
                }
            }
            HStack {
                if !first.isEmpty {
                    Button(speech ? "保留初稿" : "保留原文") { studio.resolve(useSuggestion: false) }
                        .buttonStyle(.borderedProminent)
                }
                if !second.isEmpty {
                    Button(speech ? "采用校对稿" : "采用建议") { studio.resolve(useSuggestion: true) }
                        .buttonStyle(.bordered)
                }
                if command {
                    Button("放弃指令") {
                        studio.speechCheck = nil
                        studio.reviewReason = ""
                        studio.message = ""
                    }
                }
            }
            Text(command ? "只选择口述指令，不会执行或改变原文。" : "仅更新本机草稿，不会自动写入其他应用。")
                .font(.caption).foregroundStyle(.secondary)
        }.frame(maxWidth: .infinity, alignment: .leading)
            .padding(15)
            .background(.orange.opacity(0.08), in: RoundedRectangle(cornerRadius: 13))
    }
}
