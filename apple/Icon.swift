import AppKit

let folder = URL(fileURLWithPath: CommandLine.arguments[1])
try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
let rgb = CGColorSpaceCreateDeviceRGB()
for size in [16, 32, 128, 256, 512] {
    for scale in [1, 2] {
        let n = size * scale
        let image = CGContext(data: nil, width: n, height: n, bitsPerComponent: 8,
                              bytesPerRow: n * 4, space: rgb, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        image.scaleBy(x: CGFloat(n) / 1024, y: CGFloat(n) / 1024)
        let bounds = CGRect(x: 86, y: 86, width: 852, height: 852)
        image.addPath(CGPath(roundedRect: bounds, cornerWidth: 209, cornerHeight: 209, transform: nil))
        image.clip()
        let colors = [CGColor(red: 0.02, green: 0.23, blue: 0.24, alpha: 1),
                      CGColor(red: 0.02, green: 0.62, blue: 0.51, alpha: 1)] as CFArray
        let gradient = CGGradient(colorsSpace: rgb, colors: colors, locations: [0,1])!
        image.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: 680,y: 1024), options: [.drawsAfterEndLocation])
        image.setLineCap(.round)
        image.setLineWidth(69)
        for (i,h) in [84,225,400,260,116].enumerated() {
            let x = 278 + 116 * i
            image.setStrokeColor(CGColor(red: 0.78 + CGFloat(i) / 22, green: 1, blue: 0.95, alpha: 1))
            image.move(to: CGPoint(x: x, y: 548 - h / 2))
            image.addLine(to: CGPoint(x: x, y: 548 + h / 2))
            image.strokePath()
        }
        image.setLineWidth(40)
        image.setStrokeColor(CGColor(red: 0.86, green: 1, blue: 0.55, alpha: 1))
        image.move(to: CGPoint(x: 358, y: 257))
        image.addLine(to: CGPoint(x: 666, y: 257))
        image.strokePath()
        let data = NSBitmapImageRep(cgImage: image.makeImage()!).representation(using: .png, properties: [:])!
        try data.write(to: folder.appendingPathComponent("icon_\(size)x\(size)" + (scale == 2 ? "@2x" : "") + ".png"))
    }
}
