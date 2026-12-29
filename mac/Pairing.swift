import AppKit
import CryptoKit

func randomBytes() -> Data {
    SymmetricKey(size: .bits128).withUnsafeBytes { Data($0) }
}

func localIPv4() -> String? {
    var list: UnsafeMutablePointer<ifaddrs>?
    guard getifaddrs(&list) == 0 else { return nil }
    defer { freeifaddrs(list) }
    var cursor = list
    while let entry = cursor?.pointee {
        cursor = entry.ifa_next
        guard String(cString: entry.ifa_name).hasPrefix("en"),
              let addr = entry.ifa_addr, addr.pointee.sa_family == AF_INET else { continue }
        var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
        if getnameinfo(addr, socklen_t(addr.pointee.sa_len), &host, socklen_t(host.count),
                       nil, 0, NI_NUMERICHOST) == 0 {
            let ip = String(cString: host)
            if !ip.hasPrefix("169.254.") { return ip }
        }
    }
    return nil
}

func qrImage(_ payload: String) -> CGImage {
    let filter = CIFilter(name: "CIQRCodeGenerator")!
    filter.setValue(Data(payload.utf8), forKey: "inputMessage")
    filter.setValue("M", forKey: "inputCorrectionLevel")
    let code = filter.outputImage!
    let padded = code.extent.insetBy(dx: -4, dy: -4)
    let image = code.composited(over: CIImage(color: .white).cropped(to: padded))
        .transformed(by: CGAffineTransform(scaleX: 10, y: 10))
    return CIContext().createCGImage(image, from: image.extent)!
}

func encoded(_ key: Data) -> String {
    key.base64EncodedString().replacingOccurrences(of: "+", with: "-")
        .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
}
