import AppKit

if CommandLine.arguments.contains("--test-qr") {
    let qr = qrImage("slate:2:192.0.2.1:AAAAAAAAAAAAAAAAAAAAAA")
    let data = NSBitmapImageRep(cgImage: qr).representation(using: .png, properties: [:])!
    try data.write(to: URL(fileURLWithPath: "build/test-qr.png"))
} else if CommandLine.arguments.contains("--test-server") {
    let testKey = randomBytes()
    let server = Receiver(key: testKey, dryRun: true)
    server.status = { print($0.title); fflush(stdout) }
    print(encoded(testKey))
    fflush(stdout)
    try server.start()
    withExtendedLifetime(server) { RunLoop.main.run() }
} else {
    let app = NSApplication.shared
    let delegate = Menu()
    app.delegate = delegate
    app.run()
}
