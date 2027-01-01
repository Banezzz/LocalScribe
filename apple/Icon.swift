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
        let colors = [CGColor(red: 0.23, green: 0.21, blue: 0.76, alpha: 1),
                      CGColor(red: 0.48, green: 0.43, blue: 1, alpha: 1)] as CFArray
        let gradient = CGGradient(colorsSpace: rgb, colors: colors, locations: [0,1])!
        image.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: 680,y: 1024), options: [.drawsAfterEndLocation])
        image.setLineCap(.round)
        image.setLineWidth(69)
        for (i,h) in [84,225,400,260,116].enumerated() {
            let x = 278 + 116 * i
            image.setStrokeColor(CGColor(red: 1, green: 1, blue: 1, alpha: 1))
            image.move(to: CGPoint(x: x, y: 548 - h / 2))
            image.addLine(to: CGPoint(x: x, y: 548 + h / 2))
            image.strokePath()
        }
        image.setLineWidth(40)
        image.setStrokeColor(CGColor(red: 0.78, green: 0.84, blue: 1, alpha: 1))
        image.move(to: CGPoint(x: 358, y: 257))
        image.addLine(to: CGPoint(x: 666, y: 257))
        image.strokePath()
        let data = NSBitmapImageRep(cgImage: image.makeImage()!).representation(using: .png, properties: [:])!
        try data.write(to: folder.appendingPathComponent("icon_\(size)x\(size)" + (scale == 2 ? "@2x" : "") + ".png"))
    }
}
