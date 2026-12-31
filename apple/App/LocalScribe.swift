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
        MenuBarExtra("LocalScribe", systemImage: studio.phase == .recording ? "mic.fill" : "waveform") {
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
        Button("打开 LocalScribe") {
            openWindow(id: "studio")
            NSApp.activate(ignoringOtherApps: true)
        }
        Button(studio.phase == .recording ? "停止听写" : "开始听写") {
            studio.toggle(.external(studio.autoInsert ? Focus.capture() : nil))
        }.disabled(!studio.canRecord)
        Button("取消") { studio.cancel() }.disabled(!studio.busy)
        Divider()
        Button("退出") { NSApplication.shared.terminate(nil) }.keyboardShortcut("q")
    }
}
#endif

private extension View {
    func surface() -> some View {
        self.padding(18).frame(maxWidth: .infinity, alignment: .leading)
            .background(.background, in: RoundedRectangle(cornerRadius: 19))
            .overlay(RoundedRectangle(cornerRadius: 19).stroke(.primary.opacity(0.08)))
    }
}

private final class Presentation: ObservableObject {
    @Published var page = 0
    @Published var picker: ModelKind?
    @Published var selected: CatalogItem?
    @Published var samples = Array(repeating: 0.04, count: 40)
    @Published var copied = false
    @Published var importing = false
}

struct Workspace: View {
    @ObservedObject var studio: Studio
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.scenePhase) private var scene
    @StateObject private var ui = Presentation()
    private let teal = Color(red: 0.03, green: 0.48, blue: 0.43)
    private var recording: Bool { studio.phase == .recording }
    private var remote: Bool { studio.recipe.engine == .server }

    var body: some View {
        VStack(spacing: 0) {
            VStack(spacing: 16) {
                HStack {
                    Image(systemName: "waveform").font(.title2.bold())
                        .foregroundStyle(.white).frame(width: 39, height: 39)
                        .background(teal, in: RoundedRectangle(cornerRadius: 12))
                    Text("LocalScribe").font(.system(.title2, design: .rounded).bold())
                    Spacer()
                    Label(remote ? "自托管改写" : "本机处理", systemImage: remote ? "network" : "lock.fill")
                        .font(.caption.bold()).foregroundStyle(remote ? Color.orange : teal)
                }
                Picker("栏目", selection: $ui.page) {
                    Text("听写").tag(0)
                    Text("模型").tag(1)
                    Text("偏好").tag(2)
                }.labelsHidden().pickerStyle(.segmented).frame(maxWidth: 430)
            }.padding(.horizontal, 22).padding(.vertical, 16)
            ScrollView {
                VStack(alignment: .leading, spacing: 15) {
                    if !studio.message.isEmpty || studio.phase == .installing {
                        HStack {
                            if studio.phase == .installing { ProgressView().controlSize(.small) }
                            Text(studio.message.isEmpty ? studio.phase.rawValue : studio.message)
                                .font(.callout).foregroundStyle(.secondary)
                            Spacer()
                            if studio.downloading {
                                Button("取消") { studio.cancelDownload() }
                            }
                        }
                    }
                    switch ui.page {
                    case 1: models
                    case 2: preferences
                    default: recorder; editor
                    }
                }
                .frame(maxWidth: 780)
                .padding(.horizontal, 22).padding(.bottom, 24)
            }
        }
        .background(colorScheme == .dark ? Color(red: 0.07, green: 0.10, blue: 0.11) : Color(red: 0.945, green: 0.967, blue: 0.962))
        .tint(teal)
        .fileImporter(isPresented: $ui.importing, allowedContentTypes: [.data]) { result in
            defer { ui.picker = nil }
            if let kind = ui.picker, case .success(let url) = result { studio.install(kind, url) }
        }
        .alert("下载并替换所选模型？", isPresented: Binding(get: { ui.selected != nil }, set: { if !$0 { ui.selected = nil } }),
               presenting: ui.selected) { item in
            Button("下载 " + item.size) { studio.download(item) }
            Button("取消", role: .cancel) {}
        } message: { item in
            Text("从 Hugging Face 下载 " + item.name + "。校验通过后替换同类模型。需要下载及导入空间。")
        }
        .onChange(of: studio.level) { _, value in
            if recording { ui.samples.removeFirst(); ui.samples.append(max(0.04, value)) }
        }
        .onChange(of: studio.phase) { _, value in
            if value != .recording { ui.samples = Array(repeating: 0.04, count: 40) }
        }
        .onChange(of: studio.recipe.url) { _, _ in studio.recipe.token = "" }
        .onChange(of: studio.text) { _, _ in ui.copied = false }
        #if os(iOS)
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

    private var recorder: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                Label(studio.phase == .idle ? "语音听写" : studio.phase.rawValue, systemImage: "waveform")
                    .font(.headline)
                Spacer()
                Text(String(format: "%02d:%02d", Int(studio.elapsed) / 60, Int(studio.elapsed) % 60))
                    .monospacedDigit().foregroundStyle(.secondary)
            }
            HStack(spacing: 3) {
                ForEach(ui.samples.indices, id: \.self) { i in
                    Capsule().fill(recording ? Color.mint : Color.secondary.opacity(0.4))
                        .frame(maxWidth: .infinity).frame(height: 3 + 50 * ui.samples[i])
                }
            }.frame(height: 55).accessibilityHidden(true)
            if studio.speechName.isEmpty {
                Button { ui.page = 1 } label: {
                    Label("选择语音模型", systemImage: "arrow.down.circle.fill")
                        .font(.headline).foregroundStyle(.white)
                        .frame(maxWidth: .infinity, minHeight: 46)
                        .background(teal, in: RoundedRectangle(cornerRadius: 13))
                }.buttonStyle(.plain)
                Text("可下载轻量模型，或从本机导入 .bin 文件。")
                    .font(.callout).foregroundStyle(.secondary)
            } else {
                Text(studio.speechName + (studio.recipe.engine == .plain ? "" : "  →  " + studio.activeModel))
                    .font(.caption).lineLimit(1).foregroundStyle(.secondary)
                HStack {
                    Button { studio.toggle() } label: {
                        Label(recording ? "停止并转录" : (studio.busy ? studio.phase.rawValue : "开始听写"),
                              systemImage: recording ? "stop.fill" : "mic.fill")
                        .font(.headline).frame(maxWidth: .infinity, minHeight: 34)
                    }
                    .buttonStyle(.borderedProminent).tint(recording ? Color.red : teal)
                    .controlSize(.large).disabled(!studio.canRecord)
                    if studio.busy && !studio.session && studio.phase != .installing {
                        Button("取消") { studio.cancel() }.controlSize(.large)
                    }
                }
            }
            #if os(iOS)
            Button { studio.toggleSession() } label: {
                Label(studio.session ? "结束键盘会话 · 剩余 \(studio.remaining) 秒" : "开启 3 分钟键盘会话",
                      systemImage: "keyboard")
                    .frame(maxWidth: .infinity, minHeight: 30)
            }.buttonStyle(.bordered).disabled(!studio.session && (studio.busy || studio.speechName.isEmpty))
            Text("开启后麦克风持续占用，未点录音时丢弃输入。切回原应用，点键盘开始，再点停止自动插入。")
                .font(.caption).foregroundStyle(.secondary)
            #else
            Text("⌃⌥Space 切换听写    ·    ⌃⌥D 按住说话    ·    ⌃⌥Esc 取消")
                .font(.callout).foregroundStyle(.secondary)
            #endif
            Divider()
            VStack(spacing: 10) {
                Picker("语音", selection: $studio.recipe.language) {
                    ForEach(Recipe.languages, id: \.0) { item in Text(item.1).tag(item.0) }
                }
                Picker("文字处理", selection: $studio.recipe.engine) {
                    ForEach(Engine.allCases, id: \.rawValue) { engine in Text(engine.title).tag(engine) }
                }
                if studio.recipe.engine != .plain { presets }
            }.pickerStyle(.menu).disabled(studio.busy || studio.session)
            if remote {
                Text("将发送本次转写和指令到所选服务。录音留在本机。")
                    .font(.caption).foregroundStyle(.orange)
                Button("配置服务") { ui.page = 2 }
            }
        }.surface()
    }

    private var presets: some View {
        VStack(alignment: .leading) {
            Picker("优化预设", selection: $studio.recipe.preset) {
                ForEach(Recipe.presets.indices, id: \.self) { index in Text(Recipe.presets[index]).tag(index + 1) }
            }
            if studio.recipe.preset == 7 {
                TextField("例如，改成简短的项目进展", text: $studio.recipe.custom, axis: .vertical)
                    .textFieldStyle(.roundedBorder)
            }
        }
    }

    private var editor: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("草稿").font(.headline)
                if let latency = studio.latency {
                    Text(String(format: "%.2f 秒", latency)).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                }
                Spacer()
                Button(ui.copied ? "已复制" : "复制") {
                    #if os(macOS)
                    NSPasteboard.general.clearContents()
                    NSPasteboard.general.setString(studio.text, forType: .string)
                    #else
                    UIPasteboard.general.setItems([[UTType.plainText.identifier: studio.text]],
                        options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(60)])
                    #endif
                    ui.copied = true
                }.disabled(studio.text.isEmpty)
                Button("清空", role: .destructive) { studio.clear() }
            }
            if !studio.reviewReason.isEmpty {
                VStack(alignment: .leading, spacing: 9) {
                    Label(studio.reviewReason, systemImage: "exclamationmark.triangle")
                        .font(.subheadline.bold()).foregroundStyle(.orange)
                    Text("原文").font(.caption.bold()).foregroundStyle(.secondary)
                    Text(studio.original)
                    if !studio.suggestion.isEmpty {
                        Text("建议").font(.caption.bold()).foregroundStyle(.secondary)
                        Text(studio.suggestion)
                        HStack {
                            Button("保留原文") { studio.text = studio.original }
                            Button("采用建议") { studio.text = studio.suggestion }.buttonStyle(.bordered)
                        }
                    }
                }.frame(maxWidth: .infinity, alignment: .leading).padding(12)
                    .background(.orange.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))
            }
            TextEditor(text: $studio.text).font(.body).scrollContentBackground(.hidden)
                .autocorrectionDisabled().frame(minHeight: 130)
                .overlay(alignment: .topLeading) {
                    if studio.text.isEmpty {
                        Text("转录结果会出现在这里，也可以直接输入文字。")
                            .foregroundStyle(.tertiary).padding(6).allowsHitTesting(false)
                    }
                }
            Divider()
            HStack {
                Text("\(studio.text.count) 字").font(.caption).foregroundStyle(.secondary)
                Spacer()
                if !studio.original.isEmpty && studio.text != studio.original {
                    Button("恢复原文") { studio.text = studio.original }
                }
                if studio.recipe.engine != .plain {
                    Button("口述编辑") { studio.toggle(.command) }.disabled(!studio.canRecord || studio.text.isEmpty)
                    Button("应用预设") { studio.revise() }.disabled(studio.text.isEmpty)
                }
            }
            if !studio.history.isEmpty {
                DisclosureGroup("本次会话记录") {
                    ForEach(studio.history.indices, id: \.self) { index in
                        Button {
                            studio.original = ""
                            studio.reviewReason = ""
                            studio.suggestion = ""
                            studio.text = studio.history[index]
                        } label: {
                            Text(studio.history[index]).lineLimit(2)
                        }
                    }
                }
            }
        }.surface().disabled(studio.busy || studio.session)
    }

    @ViewBuilder private var models: some View {
        VStack(alignment: .leading, spacing: 15) {
            Text("本机模型").font(.headline)
            modelRow(.speech, "语音转录 · Whisper", studio.speechName)
            Divider()
            modelRow(.editor, "文字优化 · GGUF", studio.editorName)
            Text("可导入自己的模型。语音使用 whisper.cpp 格式的 .bin，改写使用带对话模板的指令模型。")
                .font(.caption).foregroundStyle(.secondary)
        }.surface().disabled(studio.busy || studio.session)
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
                    }.buttonStyle(.plain).foregroundStyle(teal).accessibilityLabel("下载 " + item.name)
                }
            }
        }.surface().disabled(studio.busy || studio.session)
    }

    private func modelRow(_ kind: ModelKind, _ label: String, _ name: String) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 5) {
                Text(label).font(.callout.bold())
                Text(name.isEmpty ? "尚未导入" : name).lineLimit(2).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Button("导入文件") { ui.picker = kind; ui.importing = true }.buttonStyle(.bordered)
        }
    }

    @ViewBuilder private var preferences: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("听写设置").font(.headline)
            Picker("初步处理", selection: $studio.recipe.mode) {
                ForEach(Recipe.modes.indices, id: \.self) { index in Text(Recipe.modes[index]).tag(index) }
            }.pickerStyle(.menu)
            Text("个人词典").font(.subheadline.bold())
            Text("每行一个词，或用 Git Hub=>GitHub 指定替换。原文模式跳过词典。")
                .font(.caption).foregroundStyle(.secondary)
            TextEditor(text: $studio.recipe.dictionary).font(.body).frame(minHeight: 92)
                .autocorrectionDisabled().padding(6).background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 10))
            Toggle("本次运行记住最近 10 条草稿", isOn: $studio.remember)
            #if os(macOS)
            Toggle("全局听写后写回原输入框", isOn: $studio.autoInsert)
                .onChange(of: studio.autoInsert) { _, value in
                    if value {
                        let options = [kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String: true]
                        _ = AXIsProcessTrustedWithOptions(options as CFDictionary)
                    }
                }
            Text("授权辅助功能后写入可编辑的原输入框。只有按 ⌃⌥E 才读取选区并在本机按口述指令改写。")
                .font(.caption).foregroundStyle(.secondary)
            #else
            Text("在系统设置的「通用 → 键盘 → 键盘」里添加 LocalScribe。跨应用听写需要允许完全访问，用于和主 App 通信。普通键入无需此授权。").font(.caption).foregroundStyle(.secondary)
            #endif
        }.toggleStyle(.switch).surface().disabled(studio.busy || studio.session)
        VStack(alignment: .leading, spacing: 12) {
            Text("自托管文字优化").font(.headline)
            Text("只在听写页选中自托管时发送本次文字和指令。服务设置仅在当前进程有效。")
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
        }.surface().disabled(studio.busy || studio.session)
    }
}
