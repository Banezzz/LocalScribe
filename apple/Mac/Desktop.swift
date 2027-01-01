import AppKit
import SwiftUI
import Carbon.HIToolbox
import ApplicationServices

struct Focus {
    let owner: pid_t
    let field: AXUIElement
    let selectionRange: CFRange

    private static func attribute(_ element: AXUIElement, _ name: String) -> CFTypeRef? {
        var result: CFTypeRef?
        guard AXUIElementCopyAttributeValue(element, name as CFString, &result) == .success else { return nil }
        return result
    }

    static func capture() -> Focus? {
        guard AXIsProcessTrusted(), let process = NSWorkspace.shared.frontmostApplication?.processIdentifier,
              process != ProcessInfo.processInfo.processIdentifier,
              let value = attribute(AXUIElementCreateApplication(process), kAXFocusedUIElementAttribute),
              CFGetTypeID(value) == AXUIElementGetTypeID() else { return nil }
        let element = value as! AXUIElement
        guard let role = attribute(element, kAXRoleAttribute) as? String,
              [kAXTextAreaRole, kAXTextFieldRole, kAXComboBoxRole].contains(role),
              attribute(element, kAXSubroleAttribute) as? String != kAXSecureTextFieldSubrole else { return nil }
        var allowed = DarwinBoolean(false)
        guard AXUIElementIsAttributeSettable(element, kAXSelectedTextAttribute as CFString, &allowed) == .success,
              allowed.boolValue else { return nil }
        guard let range = attribute(element, kAXSelectedTextRangeAttribute),
              CFGetTypeID(range) == AXValueGetTypeID() else { return nil }
        var position = CFRange()
        guard AXValueGetValue(range as! AXValue, .cfRange, &position) else { return nil }
        return Focus(owner: process, field: element, selectionRange: position)
    }

    private var active: Bool {
        guard let current = Self.capture() else { return false }
        return current.owner == owner && CFEqual(field, current.field)
            && current.selectionRange.location == selectionRange.location
            && current.selectionRange.length == selectionRange.length
    }

    // Only the explicit selection command uses this getter.
    func selection() -> String? {
        guard active else { return nil }
        return Self.attribute(field, kAXSelectedTextAttribute) as? String
    }

    func insert(_ text: String) -> Bool {
        guard active else { return false }
        return AXUIElementSetAttributeValue(field, kAXSelectedTextAttribute as CFString, text as CFString) == .success
    }
}

final class HotKeys {
    private var handler: EventHandlerRef?
    private var hotkeys: [EventHotKeyRef] = []
    private let perform: @MainActor (Int) -> Void
    private(set) var ready = true

    init(_ chords: [Chord], perform: @escaping @MainActor (Int) -> Void) {
        self.perform = perform
        var types = [EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyPressed)),
                     EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyReleased))]
        let status = InstallEventHandler(GetApplicationEventTarget(), { _, event, opaque in
            guard let event, let opaque else { return OSStatus(eventNotHandledErr) }
            var key = EventHotKeyID()
            let code = GetEventParameter(event, EventParamName(kEventParamDirectObject),
                                         EventParamType(typeEventHotKeyID), nil,
                                         MemoryLayout<EventHotKeyID>.size, nil, &key)
            guard code == noErr, key.signature == 0x4C534352 else { return OSStatus(eventNotHandledErr) }
            let released = GetEventKind(event) == UInt32(kEventHotKeyReleased)
            if released && key.id != 1 { return noErr }
            let action = released ? 2 : Int(key.id)
            let keys = Unmanaged<HotKeys>.fromOpaque(opaque).takeUnretainedValue()
            Task { @MainActor in keys.perform(action) }
            return noErr
        }, 2, &types, Unmanaged.passUnretained(self).toOpaque(), &handler)
        guard status == noErr else { ready = false; return }
        register(chords)
    }

    private func register(_ chords: [Chord]) {
        hotkeys.forEach { UnregisterEventHotKey($0) }
        hotkeys.removeAll()
        ready = handler != nil
        guard ready else { return }
        for (chord, id) in zip(chords, [0, 1, 3, 4]) {
            var reference: EventHotKeyRef?
            let key = EventHotKeyID(signature: 0x4C534352, id: UInt32(id))
            if RegisterEventHotKey(chord.code, chord.flags, key,
                                   GetApplicationEventTarget(), 0, &reference) == noErr, let reference {
                hotkeys.append(reference)
            } else { ready = false }
        }
    }

    func replace(_ chords: [Chord], previous: [Chord]) -> Bool {
        guard Chord.valid(chords) else { return false }
        register(chords)
        guard ready else { register(previous); return false }
        return true
    }

    deinit {
        hotkeys.forEach { UnregisterEventHotKey($0) }
        if let handler { RemoveEventHandler(handler) }
    }
}

struct Chord: Codable, Hashable {
    static let labels = ["切换听写", "按住说话", "取消", "口述编辑选区"]
    static let modifiers = [("⌃⌥", controlKey | optionKey), ("⌘⇧", cmdKey | shiftKey),
                            ("⌃⇧", controlKey | shiftKey), ("⌥⇧", optionKey | shiftKey),
                            ("⌃⌘", controlKey | cmdKey), ("⌥⌘", optionKey | cmdKey)]
    static let names = ["Space", "Esc"] + "ABCDEFGHIJKLMNOPQRSTUVWXYZ".map { String($0) }
    static let codes = [kVK_Space, kVK_Escape, kVK_ANSI_A, kVK_ANSI_B, kVK_ANSI_C, kVK_ANSI_D,
                        kVK_ANSI_E, kVK_ANSI_F, kVK_ANSI_G, kVK_ANSI_H, kVK_ANSI_I, kVK_ANSI_J,
                        kVK_ANSI_K, kVK_ANSI_L, kVK_ANSI_M, kVK_ANSI_N, kVK_ANSI_O, kVK_ANSI_P,
                        kVK_ANSI_Q, kVK_ANSI_R, kVK_ANSI_S, kVK_ANSI_T, kVK_ANSI_U, kVK_ANSI_V,
                        kVK_ANSI_W, kVK_ANSI_X, kVK_ANSI_Y, kVK_ANSI_Z]
    var modifier = 0
    var key: Int
    var flags: UInt32 { UInt32(Self.modifiers[modifier].1) }
    var code: UInt32 { UInt32(Self.codes[key]) }
    var name: String { Self.modifiers[modifier].0 + Self.names[key] }

    static let defaults = [Chord(key: 0), Chord(key: 5), Chord(key: 1), Chord(key: 6)]

    static func valid(_ chords: [Chord]) -> Bool {
        chords.count == labels.count && Set(chords).count == labels.count
            && chords.allSatisfy { modifiers.indices.contains($0.modifier) && codes.indices.contains($0.key) }
    }

    static func load() -> [Chord] {
        guard let data = UserDefaults.standard.data(forKey: "keys"),
              let values = try? JSONDecoder().decode([Chord].self, from: data), valid(values)
        else { return defaults }
        return values
    }
}

struct KeySettings: View {
    @ObservedObject var studio: Studio
    @Binding var expanded: Bool

    var body: some View {
        DisclosureGroup("全局快捷键和浮窗", isExpanded: $expanded) {
            VStack(alignment: .leading, spacing: 10) {
                ForEach(Chord.labels.indices, id: \.self) { i in
                    HStack {
                        Text(Chord.labels[i])
                        Spacer()
                        Picker("组合键", selection: $studio.proposed[i].modifier) {
                            ForEach(Chord.modifiers.indices, id: \.self) { n in
                                Text(Chord.modifiers[n].0).tag(n)
                            }
                        }.labelsHidden().frame(width: 80)
                        Picker("按键", selection: $studio.proposed[i].key) {
                            ForEach(Chord.names.indices, id: \.self) { n in Text(Chord.names[n]).tag(n) }
                        }.labelsHidden().frame(width: 90)
                    }
                }
                HStack {
                    Button("应用快捷键") { studio.applyKeys() }
                    Button("恢复默认") { studio.proposed = Chord.defaults; studio.applyKeys() }
                }
                Toggle("浮窗显示本机转录预览", isOn: $studio.showFloatingPreview)
            }.padding(.top, 8)
        }
    }
}

private final class StatusPanel: NSPanel {
    override var canBecomeKey: Bool { false }
    override var canBecomeMain: Bool { false }
}

@MainActor
final class Indicator: NSObject {
    private let panel = StatusPanel(contentRect: NSRect(x: 0, y: 0, width: 376, height: 82),
                                    styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: false)
    private let label = NSTextField(labelWithString: "")
    private let preview = NSTextField(labelWithString: "")
    private let meter = NSProgressIndicator()
    private let pause = NSButton()
    private let stop = NSButton()
    private let cancel = NSButton()
    private var receipt: Task<Void, Never>?
    weak var owner: Studio?

    override init() {
        super.init()
        panel.level = .floating
        panel.hidesOnDeactivate = false
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        panel.isOpaque = false
        panel.backgroundColor = .clear
        panel.isMovableByWindowBackground = true
        let box = NSView(frame: panel.contentView!.bounds)
        box.wantsLayer = true
        box.layer?.cornerRadius = 20
        box.layer?.backgroundColor = NSColor(srgbRed: 0.105, green: 0.11, blue: 0.185, alpha: 0.98).cgColor
        box.layer?.borderWidth = 1
        box.layer?.borderColor = NSColor.white.withAlphaComponent(0.14).cgColor
        box.appearance = NSAppearance(named: .darkAqua)
        for (view, y) in [(label, 47), (preview, 12)] {
            view.textColor = .white
            view.font = .systemFont(ofSize: 13, weight: .medium)
            view.frame = NSRect(x: 16, y: CGFloat(y), width: y == 47 ? 150 : 344, height: 20)
            view.lineBreakMode = .byTruncatingHead
            box.addSubview(view)
        }
        meter.isIndeterminate = false
        meter.style = .bar
        meter.minValue = 0
        meter.maxValue = 1
        meter.frame = NSRect(x: 16, y: 34, width: 140, height: 10)
        box.addSubview(meter)
        preview.textColor = NSColor(srgbRed: 0.79, green: 0.8, blue: 0.95, alpha: 1)
        for (i, button) in [pause, stop, cancel].enumerated() {
            button.title = ["暂停", "停止", "取消"][i]
            button.bezelStyle = .rounded
            button.target = self
            button.tag = i
            button.action = #selector(tapped(_:))
            button.frame = NSRect(x: CGFloat(165 + i * 65), y: 36, width: 66, height: 32)
            box.addSubview(button)
        }
        panel.contentView = box
    }

    @objc private func tapped(_ button: NSButton) {
        guard receipt == nil else { return }
        switch button.tag {
        case 0: owner?.togglePause()
        case 1: owner?.stop()
        default: owner?.cancel()
        }
    }

    func display(_ title: String) {
        receipt?.cancel()
        receipt = nil
        for view in [meter, pause, stop, cancel] as [NSView] { view.isHidden = false }
        let frame = (NSScreen.screens.first { NSMouseInRect(NSEvent.mouseLocation, $0.frame, false) }
            ?? NSScreen.main)?.visibleFrame ?? .zero
        panel.setFrameOrigin(NSPoint(x: frame.midX - 188, y: frame.minY + 36))
        update(title)
        panel.orderFrontRegardless()
    }

    func update(_ text: String) {
        guard let owner, receipt == nil else { return }
        let active = owner.phase == .recording
        let time = Int(owner.elapsed)
        let title = active && owner.paused ? "暂停" : text
        label.textColor = active ? (owner.paused ? .systemOrange : .systemPink) : .white
        label.stringValue = String(format: "●  %@   %02d:%02d", title, time / 60, time % 60)
        meter.doubleValue = owner.level
        pause.isEnabled = active
        pause.title = owner.paused ? "继续" : "暂停"
        stop.isEnabled = active
        preview.stringValue = owner.showFloatingPreview && !owner.preview.isEmpty
            ? String(owner.preview.suffix(100)) : "LocalScribe   ·   按 " + owner.chords[2].name + " 取消本次听写"
    }

    // Never place a transcript or backend error in this cross-app receipt.
    // The panel remains non-activating, and a new recording cancels dismissal.
    func complete(_ result: Studio.Completion, review: Bool) {
        guard panel.isVisible else { return }
        receipt?.cancel()
        for view in [meter, pause, stop, cancel] as [NSView] { view.isHidden = true }
        label.textColor = .white
        if review {
            label.stringValue = "等待核对"
            preview.stringValue = "在 LocalScribe 核对后使用，本次没有自动写入"
        } else {
            switch result {
            case .written:
                label.stringValue = "已写入"
                preview.stringValue = "文字已送到原输入框"
            case .local:
                label.stringValue = "已保留草稿"
                preview.stringValue = "打开 LocalScribe 复制到目标位置"
            case .failed:
                label.stringValue = "听写未完成"
                preview.stringValue = "打开 LocalScribe 查看原因"
            }
        }
        receipt = Task { [weak self] in
            try? await Task.sleep(for: .seconds(2))
            if !Task.isCancelled { self?.hide() }
        }
    }

    func hide() {
        receipt?.cancel()
        receipt = nil
        panel.orderOut(nil)
        preview.stringValue = ""
    }
}
