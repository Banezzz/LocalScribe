import AppKit
import Carbon.HIToolbox
import ApplicationServices

struct Focus {
    let owner: pid_t
    let field: AXUIElement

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
        return Focus(owner: process, field: element)
    }

    private var active: Bool {
        guard let current = Self.capture() else { return false }
        return current.owner == owner && CFEqual(field, current.field)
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

    init(_ perform: @escaping @MainActor (Int) -> Void) {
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
        for (code, id) in [(kVK_Space, 0), (kVK_ANSI_D, 1), (kVK_Escape, 3), (kVK_ANSI_E, 4)] {
            var reference: EventHotKeyRef?
            let key = EventHotKeyID(signature: 0x4C534352, id: UInt32(id))
            if RegisterEventHotKey(UInt32(code), UInt32(controlKey | optionKey), key,
                                   GetApplicationEventTarget(), 0, &reference) == noErr, let reference {
                hotkeys.append(reference)
            } else { ready = false }
        }
    }

    deinit {
        hotkeys.forEach { UnregisterEventHotKey($0) }
        if let handler { RemoveEventHandler(handler) }
    }
}

@MainActor
final class Indicator {
    private let panel = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 224, height: 48),
                                styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: false)
    private let label = NSTextField(labelWithString: "")
    init() {
        panel.level = .floating
        panel.hidesOnDeactivate = false
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        panel.isOpaque = false
        panel.backgroundColor = .clear
        panel.ignoresMouseEvents = true
        let box = NSView(frame: panel.contentView!.bounds)
        box.wantsLayer = true
        box.layer?.cornerRadius = 24
        box.layer?.backgroundColor = NSColor(srgbRed: 0.06, green: 0.17, blue: 0.16, alpha: 0.97).cgColor
        label.alignment = .center
        label.textColor = .white
        label.font = .systemFont(ofSize: 14, weight: .medium)
        label.frame = NSRect(x: 8, y: 13, width: 208, height: 22)
        box.addSubview(label)
        panel.contentView = box
    }

    func display(_ title: String) {
        let frame = (NSScreen.screens.first { NSMouseInRect(NSEvent.mouseLocation, $0.frame, false) }
            ?? NSScreen.main)?.visibleFrame ?? .zero
        panel.setFrameOrigin(NSPoint(x: frame.midX - 112, y: frame.minY + 36))
        update(title)
        panel.orderFrontRegardless()
    }

    func update(_ text: String) { label.stringValue = "●   LocalScribe    " + text }
    func hide() { panel.orderOut(nil) }
}
