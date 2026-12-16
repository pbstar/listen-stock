import CoreImage
import Foundation
import ImageIO

if CommandLine.arguments[1] == "--read" {
    let file = URL(fileURLWithPath: CommandLine.arguments[2])
    guard let image = CIImage(contentsOf: file),
          let detector = CIDetector(ofType: CIDetectorTypeQRCode, context: nil,
                                    options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]) else { exit(1) }
    let codes = detector.features(in: image).compactMap { ($0 as? CIQRCodeFeature)?.messageString }
    guard codes.count == 1 else { exit(1) }
    print(codes[0])
    exit(0)
}

let generator = CIFilter(name: "CIQRCodeGenerator")!
generator.setValue(Data(CommandLine.arguments[1].utf8), forKey: "inputMessage")
generator.setValue("M", forKey: "inputCorrectionLevel")
let code = generator.outputImage!
let bounds = code.extent.insetBy(dx: -4, dy: -4)
let white = CIImage(color: .white).cropped(to: bounds)
let scale = CGFloat(Int(CommandLine.arguments[3])!)
let image = code.composited(over: white).transformed(by: .init(scaleX: scale, y: scale))
let file = URL(fileURLWithPath: CommandLine.arguments[2])
try CIContext().writePNGRepresentation(of: image, to: file, format: .RGBA8,
                                       colorSpace: CGColorSpaceCreateDeviceRGB())
