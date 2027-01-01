#if os(iOS)
import UIKit

// The app and its extension live in separate processes. Resolve colors from
// the current trait collection so an editor's dark keyboard is respected.
enum MobilePalette {
    private static func color(_ light: UInt32, _ dark: UInt32) -> UIColor {
        UIColor { traits in
            let rgb = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: CGFloat(rgb >> 16) / 255,
                           green: CGFloat((rgb >> 8) & 255) / 255,
                           blue: CGFloat(rgb & 255) / 255, alpha: 1)
        }
    }

    static let paper = color(0xf5f6fa, 0x10111b)
    static let surface = color(0xffffff, 0x1c1e2d)
    static let ink = color(0x16192c, 0xf3f3ff)
    static let muted = color(0x60657b, 0xbfc1d6)
    static let accent = color(0x4c4bd6, 0xb7b5ff)
    static let action = color(0x504ce0, 0x5953d8)
    static let recording = color(0xc12b47, 0xcb2c4a)
    static let warning = color(0x955604, 0xffca77)
    static let keyboard = color(0xe3e6ee, 0x1c1e26)
    static let key = color(0xffffff, 0x40434f)
    static let tool = color(0xcbd0df, 0x2c2f3a)
    static let selection = color(0xf3f3ff, 0x353452)
}
#endif
