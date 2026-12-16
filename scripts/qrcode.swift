import CoreImage
import Foundation
import ImageIO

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
