#if os(iOS)
import SwiftUI

extension View {
    func mobileSurface() -> some View {
        padding(16).frame(maxWidth: .infinity, alignment: .leading)
            .background(Color(uiColor: MobilePalette.surface), in: RoundedRectangle(cornerRadius: 18))
    }

    func mobileAction(_ color: UIColor = MobilePalette.action) -> some View {
        font(.headline).foregroundStyle(.white).multilineTextAlignment(.center)
            .padding(.horizontal, 12).padding(.vertical, 10)
            .frame(maxWidth: .infinity, minHeight: 50)
            .background(Color(uiColor: color), in: RoundedRectangle(cornerRadius: 14))
            .contentShape(Rectangle())
    }
}

struct MobilePage<Content: View>: View {
    let title: String
    let icon: String
    @ObservedObject var studio: Studio
    @ViewBuilder let content: () -> Content

    private var remote: Bool { studio.recipe.engine == .server }

    var body: some View {
        ScrollViewReader { reader in
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    HStack {
                        Image(systemName: icon)
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 30, height: 30)
                            .background(Color(uiColor: MobilePalette.action), in: RoundedRectangle(cornerRadius: 9))
                            .accessibilityHidden(true)
                        Text(title).font(.system(.title2, design: .rounded).bold())
                            .accessibilityAddTraits(.isHeader)
                        Spacer(minLength: 0)
                        Label(remote ? "自托管改写" : "本机处理", systemImage: remote ? "network" : "lock.fill")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(Color(uiColor: remote ? MobilePalette.warning : MobilePalette.muted))
                    }
                    .font(.title2.weight(.semibold))
                    .padding(.horizontal, 2)
                    .padding(.vertical, 6)
                    content()
                }
                .frame(maxWidth: 650)
                .padding(16)
                .id("top")
            }
            .scrollDismissesKeyboard(.interactively)
            .background(Color(uiColor: MobilePalette.paper).ignoresSafeArea())
            .onChange(of: studio.reviewReason) { _, reason in
                if !reason.isEmpty { reader.scrollTo("top", anchor: .top) }
            }
            .onChange(of: studio.phase) { _, phase in
                if phase == .installing || (phase == .recording && !studio.session) {
                    reader.scrollTo("top", anchor: .top)
                }
            }
            .onChange(of: studio.session) { _, active in
                if active { reader.scrollTo("top", anchor: .top) }
            }
        }
    }
}

struct MobileSetup: View {
    @ObservedObject var studio: Studio
    let slot: ModelKind
    let download: (CatalogItem) -> Void
    let pick: (ModelKind) -> Void
    let models: () -> Void
    let keyboard: () -> Void

    var body: some View {
        VStack(spacing: 15) {
            Image(systemName: "waveform")
                .font(.system(size: 37, weight: .medium))
                .foregroundStyle(Color(uiColor: MobilePalette.accent))
                .frame(width: 84, height: 84)
                .background(Color(uiColor: MobilePalette.selection), in: Circle())
                .padding(.top, 8).accessibilityHidden(true)
            Text(slot == .speech ? "第一次听写" : "准备" + studio.recipe.speech.title + "模式")
                .font(.title2.bold())
            if slot == .speech, let model = CatalogItem.all.first(where: { $0.id == "base-q5_1" }) {
                Text("先下载语音模型，之后就能离线识别。\n开始听写时再允许麦克风访问。")
                    .font(.subheadline).foregroundStyle(.secondary)
                Button { download(model) } label: {
                    Label("下载 " + model.name, systemImage: "arrow.down.circle").mobileAction()
                }.buttonStyle(.plain)
                Text(model.note + " · " + model.size).font(.caption).foregroundStyle(.secondary)
                HStack {
                    Button("导入本机文件") { pick(slot) }.frame(minHeight: 44)
                    Spacer()
                    Button("其他模型", action: models).frame(minHeight: 44)
                }.font(.callout)
            } else {
                Text(studio.recipe.speech.detail).font(.subheadline).foregroundStyle(.secondary)
                ForEach(studio.recipe.speech.requirements) { item in
                    let installed = !studio.name(item).isEmpty
                    Label(item.label + (installed ? " · 已安装" : " · 待导入"),
                          systemImage: installed ? "checkmark.circle.fill" : "circle")
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .font(.callout).foregroundStyle(installed ? Color.accentColor : .primary)
                }
                Button { pick(slot) } label: {
                    Label("导入" + slot.label, systemImage: "folder").mobileAction()
                }.buttonStyle(.plain)
                Button("切换模式或查看模型准备步骤", action: models).frame(minHeight: 44)
            }
        }
        .multilineTextAlignment(.center).mobileSurface().disabled(studio.busy)
        Button(action: keyboard) {
            HStack {
                Label("先试试键盘", systemImage: "keyboard")
                Spacer()
                Text("打字无需模型").font(.caption).foregroundStyle(.secondary)
                Image(systemName: "chevron.right").font(.footnote)
            }.frame(minHeight: 44).padding(.horizontal, 4)
        }
    }
}

struct MobileRecorder: View {
    @ObservedObject var studio: Studio
    let samples: [Double]
    private var recording: Bool { studio.phase == .recording }
    private var timer: String {
        String(format: "%02d:%02d", Int(studio.elapsed) / 60, Int(studio.elapsed) % 60)
    }
    private var title: String {
        if recording { return studio.recipe.speech.verifier == nil ? "停止并转录" : "停止并校对" }
        if studio.busy { return studio.phase.rawValue }
        if studio.permissionDenied { return "重试麦克风" }
        return "开始听写"
    }

    var body: some View {
        VStack(spacing: 12) {
            // Insert live levels and the transcript below the control so the
            // user's second tap lands where the first one did.
            HStack(spacing: 16) {
                if recording {
                    Button { studio.togglePause() } label: {
                        Image(systemName: studio.paused ? "play.fill" : "pause.fill")
                            .frame(width: 48, height: 48).background(.quaternary, in: Circle())
                    }.accessibilityLabel(studio.paused ? "继续" : "暂停")
                }
                Button { studio.toggle() } label: {
                    Group {
                        if studio.busy && !recording {
                            ProgressView().controlSize(.large).tint(.white)
                        } else {
                            Image(systemName: recording ? "stop.fill" : "mic.fill")
                                .font(.system(size: 32, weight: .medium))
                        }
                    }
                    .foregroundStyle(.white).frame(width: 82, height: 82)
                    .background(Color(uiColor: recording ? MobilePalette.recording : MobilePalette.action), in: Circle())
                    .padding(8)
                    .background(Color(uiColor: recording ? MobilePalette.recording : MobilePalette.action).opacity(0.12), in: Circle())
                }.buttonStyle(.plain).accessibilityLabel(title).disabled(!studio.canRecord)
                    .opacity(!studio.busy && !studio.canRecord ? 0.45 : 1)
                if recording {
                    Button { studio.cancel() } label: {
                        Image(systemName: "xmark").frame(width: 48, height: 48).background(.quaternary, in: Circle())
                    }.accessibilityLabel("取消听写")
                }
            }
            .frame(maxWidth: .infinity, minHeight: 112)
            .background {
                if !studio.busy {
                    Canvas { context, size in
                        let center = size.width / 2
                        let count = max(0, min(28, Int((center - 60) / 6)))
                        for i in 0..<count {
                            let fade = 1 - Double(i) / Double(count)
                            let level = sin(Double(i) * 0.72 + 0.45)
                            let half = CGFloat(3 + 19 * level * level * fade)
                            let dx = CGFloat(60 + 6 * i)
                            for x in [center - dx, center + dx] {
                                let line = CGRect(x: x - 1.5, y: size.height / 2 - half,
                                                  width: 3, height: 2 * half)
                                context.fill(Path(roundedRect: line, cornerRadius: 1.5),
                                             with: .color(Color(uiColor: MobilePalette.accent).opacity(0.08 + 0.36 * fade)))
                            }
                        }
                    }.allowsHitTesting(false).accessibilityHidden(true)
                }
            }
            Text(title).font(.headline).accessibilityHidden(!studio.busy || recording)
            if recording {
                HStack {
                    Label(studio.paused ? "已暂停" : "正在听", systemImage: studio.paused ? "pause.fill" : "waveform")
                    Spacer()
                    Text(timer).monospacedDigit()
                }.font(.headline).foregroundStyle(studio.paused ? Color.orange : Color.red)
                HStack(spacing: 3) {
                    ForEach(samples.indices, id: \.self) { i in
                        Capsule().fill(studio.paused ? Color.orange : Color.red)
                            .frame(maxWidth: .infinity).frame(height: 3 + 35 * samples[i])
                    }
                }.frame(height: 40).accessibilityHidden(true)
            }
            if recording || studio.phase == .recognizing || studio.phase == .verifying {
                Text(studio.preview.isEmpty ? "等待语音…" : String(studio.preview.suffix(300)))
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .lineLimit(4).truncationMode(.head)
                    .accessibilityLabel("实时转录预览").accessibilityValue(studio.preview)
            }
            if !studio.busy {
                Text(studio.activeSpeech + (studio.recipe.engine == .plain ? "" : " → " + studio.activeModel))
                    .font(.caption).lineLimit(2).truncationMode(.middle).foregroundStyle(.secondary)
            } else if !recording && studio.phase != .installing {
                Button("取消") { studio.cancel() }.frame(minHeight: 44)
            }
        }
        .frame(maxWidth: .infinity).padding(.vertical, 6)
    }
}

struct MobileKeyboard: View {
    @ObservedObject var studio: Studio
    let prepare: () -> Void
    @State private var sample = ""
    @FocusState private var testing: Bool

    var body: some View {
        if studio.session {
            session
        } else {
            setup
        }
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Label("试试键盘", systemImage: "keyboard").font(.headline)
                Spacer()
                if !sample.isEmpty {
                    Button("清空") { sample = "" }.frame(minHeight: 44)
                }
            }
            TextField("试打 nihao 或 64426", text: $sample, axis: .vertical)
                .lineLimit(3...6).focused($testing).autocorrectionDisabled()
                .textInputAutocapitalization(.never).padding(12)
                .background(Color(uiColor: MobilePalette.paper), in: RoundedRectangle(cornerRadius: 12))
                .accessibilityLabel("键盘试写区")
                .onDisappear { sample = ""; testing = false }
            Text("长按地球键，选择 LocalScribe。离开此页后清空试写内容。")
                .font(.caption).foregroundStyle(.secondary)
        }.mobileSurface()
        if !studio.session { session }
    }

    private var setup: some View {
        VStack(alignment: .leading, spacing: 10) {
            Label("添加 LocalScribe 键盘", systemImage: "keyboard.badge.ellipsis").font(.headline)
            Text("打开系统设置 → 通用 → 键盘 → 键盘 → 添加新键盘，选择 LocalScribe。")
                .font(.callout)
            Text("打字无需语音模型或完全访问。").font(.caption).foregroundStyle(.secondary)
            Link(destination: URL(string: UIApplication.openSettingsURLString)!) {
                Label("打开应用设置", systemImage: "arrow.up.right.square").frame(minHeight: 44)
            }
        }.mobileSurface()
    }

    private var session: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Label("跨应用听写", systemImage: "waveform").font(.headline)
                Spacer()
                if studio.session {
                    Text(String(format: "%02d:%02d", studio.remaining / 60, studio.remaining % 60))
                        .font(.title3.monospacedDigit().bold())
                        .foregroundStyle(Color(uiColor: studio.remaining <= KeyboardBridge.Menu.minimumStart ? MobilePalette.warning : MobilePalette.accent))
                }
            }
            if studio.session {
                ProgressView(value: Double(studio.remaining), total: 180)
                if studio.busy {
                    Text(studio.phase.rawValue)
                } else if studio.remaining <= KeyboardBridge.Menu.minimumStart {
                    Text("本次会话即将结束，已暂停新听写。请先在原输入框核对待选文字。")
                        .font(.callout).foregroundStyle(Color(uiColor: MobilePalette.warning))
                    Button { testing = false; studio.startNewKeyboardSession() } label: {
                        Label("结束并新开 3 分钟", systemImage: "arrow.clockwise").mobileAction()
                    }.buttonStyle(.plain)
                } else {
                    Text("点麦克风开始，再点停止。也可在普通输入框长按空格说话，松手转录，上滑取消。横滑空格仍可移动光标。")
                }
                Text("剩余 \(KeyboardBridge.Menu.minimumStart) 秒时不再开始新录音。最后 \(KeyboardBridge.Menu.finishReserve) 秒留给转录和核对，过期后结果清除。")
                    .font(.caption).foregroundStyle(.secondary)
                Text("正在占用麦克风，空闲音频已丢弃。结束会话也会取消当前任务。")
                    .font(.caption).foregroundStyle(.secondary)
                Button { studio.toggleSession() } label: {
                    Label("结束会话", systemImage: "stop.fill").mobileAction(MobilePalette.recording)
                }.buttonStyle(.plain)
            } else {
                Text("在系统设置为键盘允许完全访问。会话期间占用麦克风，未开始听写时丢弃音频。")
                    .font(.callout).foregroundStyle(.secondary)
                if studio.recipe.engine == .server {
                    Text("改写会将文字、指令和风格偏好发到自托管服务。")
                        .font(.callout).foregroundStyle(Color(uiColor: MobilePalette.warning))
                }
                if studio.canRecord && !studio.busy {
                    Button { testing = false; studio.toggleSession() } label: {
                        Label("开启 3 分钟会话", systemImage: "mic.fill").mobileAction()
                    }.buttonStyle(.plain)
                } else if !studio.busy {
                    Button(studio.reviewReason.isEmpty ? "先完成听写设置" : "先核对听写结果", action: prepare)
                        .frame(minHeight: 44)
                }
            }
        }.mobileSurface()
    }
}
#endif
