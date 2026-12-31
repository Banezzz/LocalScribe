import AppKit

// Reuse the Mac artwork but flatten all pixels to an opaque App Store image.
let source = URL(fileURLWithPath: CommandLine.arguments[1])
let destination = URL(fileURLWithPath: CommandLine.arguments[2])
let mark = NSBitmapImageRep(data: try Data(contentsOf: source))!.cgImage!
let output = CGContext(data: nil, width: 1024, height: 1024, bitsPerComponent: 8,
                       bytesPerRow: 4096, space: CGColorSpaceCreateDeviceRGB(),
                       bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
let area = CGRect(x: 0, y: 0, width: 1024, height: 1024)
output.setFillColor(CGColor(red: 0.02, green: 0.30, blue: 0.27, alpha: 1))
output.fill(area)
output.draw(mark, in: area)
let png = NSBitmapImageRep(cgImage: output.makeImage()!).representation(using: .png, properties: [:])!
try png.write(to: destination)
