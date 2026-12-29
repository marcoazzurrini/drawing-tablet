import AppKit
import Network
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

struct Sample {
    let number: UInt64
    let stroke: UInt32
    let state: UInt8
    let x, y, pressure: Float
    let side: Bool

    init?(_ bytes: Data) {
        guard bytes.count == 26 else { return nil }
        func read<T: FixedWidthInteger>(_ offset: Int) -> T {
            bytes.withUnsafeBytes { T(bigEndian: $0.loadUnaligned(fromByteOffset: offset, as: T.self)) }
        }
        number = read(0)
        stroke = read(8)
        state = read(12)
        x = Float(bitPattern: read(13))
        y = Float(bitPattern: read(17))
        pressure = Float(bitPattern: read(21))
        side = bytes[25] == 1
        guard state <= 2, bytes[25] <= 1, [x, y, pressure].allSatisfy({ (0...1).contains($0) }) else { return nil }
    }
}

final class Pen {
    var down = false
    var stroke: UInt32 = 0
    var location = CGPoint.zero
    let dryRun: Bool
    init(dryRun: Bool) { self.dryRun = dryRun }

    func apply(_ p: Sample) {
        if down && (p.state != 2 || stroke != p.stroke) { release() }
        guard p.state != 0 else { return }
        let bounds = CGDisplayBounds(CGMainDisplayID())
        location = CGPoint(x: bounds.minX + CGFloat(p.x) * (bounds.width - 1),
                           y: bounds.minY + CGFloat(p.y) * (bounds.height - 1))
        let type: CGEventType = p.state == 2 ? (down ? .leftMouseDragged : .leftMouseDown) : .mouseMoved
        down = p.state == 2
        stroke = p.stroke
        post(type, down ? Double(p.pressure) : 0)
    }

    func release() {
        if down { down = false; post(.leftMouseUp, 0) }
    }

    func post(_ type: CGEventType, _ pressure: Double) {
        if dryRun { print("event", type.rawValue, pressure); fflush(stdout); return }
        guard let e = CGEvent(mouseEventSource: nil, mouseType: type,
                              mouseCursorPosition: location, mouseButton: .left) else { return }
        e.setIntegerValueField(.mouseEventSubtype, value: Int64(NSEvent.EventSubtype.tabletPoint.rawValue))
        e.setIntegerValueField(.tabletEventDeviceID, value: 1)
        e.setIntegerValueField(.tabletEventPointButtons, value: down ? 1 : 0)
        e.setIntegerValueField(.tabletEventPointX, value: Int64(location.x * 16))
        e.setIntegerValueField(.tabletEventPointY, value: Int64(location.y * 16))
        e.setDoubleValueField(.mouseEventPressure, value: pressure)
        e.setDoubleValueField(.tabletEventPointPressure, value: pressure)
        e.post(tap: .cghidEventTap)
    }
}

final class Peer {
    let connection: NWConnection
    var challenge: Data?
    var sequence: UInt64 = 0
    var last = ProcessInfo.processInfo.systemUptime
    var lastAck = 0.0
    var previous: Data?
    init(_ connection: NWConnection) { self.connection = connection }
    func send(_ bytes: Data) { connection.send(content: bytes, completion: .idempotent) }
}

final class Receiver {
    let pen: Pen
    let key: SymmetricKey
    var listener: NWListener?
    var peers: [Peer] = []
    var active: Peer?
    var timer: Timer?
    var status: (String) -> Void = { _ in }

    init(key: Data, dryRun: Bool = false) {
        self.key = SymmetricKey(data: key)
        pen = Pen(dryRun: dryRun)
    }

    func start() throws {
        let options = NWParameters.udp
        if pen.dryRun { options.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: 47322) }
        let server = try NWListener(using: options, on: pen.dryRun ? .any : 47321)
        if !pen.dryRun {
            let id = key.withUnsafeBytes { SHA256.hash(data: Data($0)).prefix(6).map { String(format: "%02x", $0) }.joined() }
            server.service = NWListener.Service(name: "Slate-" + id, type: "_slatepen._udp")
        }
        listener = server
        server.stateUpdateHandler = { [weak self] state in
            guard let self, self.listener != nil else { return }
            switch state {
            case .ready: self.status("Waiting for tablet")
            case .failed(let error): self.stop(); self.status(error.localizedDescription)
            default: break
            }
        }
        server.newConnectionHandler = { [weak self] connection in
            guard let self, self.listener != nil, self.peers.count < 12 else { connection.cancel(); return }
            let peer = Peer(connection)
            self.peers.append(peer)
            connection.start(queue: .main)
            self.read(peer)
        }
        server.start(queue: .main)
        let watchdog = Timer(timeInterval: 0.05, repeats: true) { [weak self] _ in
            guard let self else { return }
            let now = ProcessInfo.processInfo.systemUptime
            for peer in self.peers where now - peer.last > (peer === self.active ? 0.20 : 2) {
                self.drop(peer)
            }
        }
        timer = watchdog
        RunLoop.main.add(watchdog, forMode: .common)
    }

    func read(_ peer: Peer) {
        peer.connection.receiveMessage { [weak self, weak peer] data, _, _, error in
            guard let self, let peer, self.peers.contains(where: { $0 === peer }) else { return }
            if error != nil { self.drop(peer); return }
            if let data { self.handle(data, peer) }
            self.read(peer)
        }
    }

    func handle(_ data: Data, _ peer: Peer) {
        guard active == nil || active === peer else { return }
        let now = ProcessInfo.processInfo.systemUptime
        if data.count == 16 && active == nil {
            let challenge = randomBytes()
            peer.challenge = challenge
            if let reply = try? AES.GCM.seal(data + challenge, using: key).combined { peer.send(reply) }
            return
        }
        guard data.count == 54, let challenge = peer.challenge,
              let box = try? AES.GCM.SealedBox(combined: data),
              let plain = try? AES.GCM.open(box, using: key, authenticating: challenge),
              let sample = Sample(plain), sample.number > peer.sequence else { return }
        if active == nil {
            active = peer
            for other in peers where other !== peer { drop(other) }
            status("Connected")
        }
        peer.last = now
        peer.sequence = sample.number
        if now - peer.lastAck >= 0.1 {
            peer.lastAck = now
            peer.send(Data(plain.prefix(8)))
        }
        // Keepalives confirm contact without moving the user's mouse.
        let state = Data(plain.dropFirst(8))
        if peer.previous != state { pen.apply(sample); peer.previous = state }
    }

    func drop(_ peer: Peer) {
        if active === peer { pen.release(); active = nil; status("Waiting for tablet") }
        peers.removeAll { $0 === peer }
        peer.connection.cancel()
    }

    func stop() {
        timer?.invalidate()
        listener?.cancel()
        listener = nil
        for peer in peers { drop(peer) }
        pen.release()
        status("Paused")
    }
}

final class Menu: NSObject, NSApplicationDelegate, NSWindowDelegate {
    var invitation: NSPanel?
    var expiry: Timer?
    var pending: Data?
    var permissionTimer: Timer?
    var requestedAccess = false
    var retry: (() -> Void)?

    let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
    let status = NSMenuItem(title: "Paused", action: nil, keyEquivalent: "")
    let toggle = NSMenuItem(title: "Enable input", action: #selector(enable), keyEquivalent: "")
    var receiver: Receiver?

    func applicationDidFinishLaunching(_ notification: Notification) {
        item.button?.title = "Slate"
        let menu = NSMenu()
        menu.addItem(status)
        menu.addItem(toggle)
        toggle.target = self
        menu.addItem(withTitle: "Pair tablet…", action: #selector(details), keyEquivalent: "").target = self
        menu.addItem(withTitle: "Forget tablet", action: #selector(forget), keyEquivalent: "").target = self
        menu.addItem(.separator())
        menu.addItem(withTitle: "Quit Slate", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q")
        item.menu = menu
        if !CGPreflightPostEventAccess() {
            status.title = AXIsProcessTrusted() ? "Pointer access pending" : "Accessibility required"
        }
        if CommandLine.arguments.contains("--resume-pair") { details() }
        if CommandLine.arguments.contains("--resume-enable") { enable() }
        NSWorkspace.shared.notificationCenter.addObserver(self, selector: #selector(pause),
            name: NSWorkspace.willSleepNotification, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(pause),
            name: NSApplication.didChangeScreenParametersNotification, object: nil)
    }

    @objc func details() {
        if let invitation { invitation.makeKeyAndOrderFront(nil); return }
        guard let address = localIPv4() else {
            status.title = "Connect this Mac to Wi-Fi first"
            return
        }
        guard allowed(pair: true) else { return }
        pause()
        let key = randomBytes()
        pending = key
        let panel = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 400, height: 440),
                            styleMask: [.titled, .closable], backing: .buffered, defer: false)
        panel.title = "Pair tablet"
        panel.isReleasedWhenClosed = false
        panel.delegate = self
        let title = NSTextField(labelWithString: "Scan with Slate on Android")
        title.font = .systemFont(ofSize: 21, weight: .semibold)
        title.alignment = .center
        title.frame = NSRect(x: 10, y: 384, width: 380, height: 30)
        let qr = qrImage("slate:2:" + address + ":" + encoded(key))
        let image = NSImageView(frame: NSRect(x: 50, y: 70, width: 300, height: 300))
        image.image = NSImage(cgImage: qr, size: image.frame.size)
        let hint = NSTextField(wrappingLabelWithString: "Keep this code private. Scan within two minutes.\nClose this window to cancel.")
        hint.alignment = .center
        hint.frame = NSRect(x: 10, y: 12, width: 380, height: 43)
        for view in [title, image, hint] { panel.contentView?.addSubview(view) }
        invitation = panel
        panel.center()
        NSApp.activate(ignoringOtherApps: true)
        panel.makeKeyAndOrderFront(nil)
        expiry = Timer.scheduledTimer(withTimeInterval: 120, repeats: false) { [weak self] _ in
            self?.pause()
            self?.status.title = "Code expired · choose Pair tablet again"
        }
        listen(key)
    }

    func windowWillClose(_ notification: Notification) {
        invitation = nil
        if pending != nil { pause() }
    }

    func dismissCode() {
        pending = nil
        expiry?.invalidate()
        invitation?.close()
        invitation = nil
    }

    func stopWaiting() {
        permissionTimer?.invalidate()
        permissionTimer = nil
        retry = nil
        if receiver == nil { toggle.title = "Enable input" }
    }

    func allowed(pair: Bool) -> Bool {
        stopWaiting()
        if CGPreflightPostEventAccess() { return true }
        if !requestedAccess && !AXIsProcessTrusted() {
            requestedAccess = true
            if CGRequestPostEventAccess() { return true }
        }
        if CGPreflightPostEventAccess() { return true }
        let alreadyRestarted = CommandLine.arguments.contains { $0.hasPrefix("--resume-") }
        let trusted = AXIsProcessTrusted() && !alreadyRestarted
        let alert = NSAlert()
        alert.messageText = trusted ? "Restart Slate to refresh pointer access" : "Allow Slate to move the pointer"
        alert.informativeText = trusted
            ? "Accessibility is on, but macOS still reports that Slate cannot send pointer events. Restart Slate to retry."
            : "In Privacy & Security → Accessibility, enable Slate. If already enabled, remove the old Slate entry with − and add the current app with +. Choose Show in Finder to locate it."
        alert.addButton(withTitle: trusted ? "Restart Slate" : "Open Settings")
        alert.addButton(withTitle: "Show in Finder")
        alert.addButton(withTitle: "Cancel")
        NSApp.activate(ignoringOtherApps: true)
        let answer = alert.runModal()
        if answer == .alertSecondButtonReturn {
            NSWorkspace.shared.activateFileViewerSelecting([Bundle.main.bundleURL])
            return false
        }
        guard answer == .alertFirstButtonReturn else { return false }
        if trusted {
            restart(pair: pair)
            return false
        }
        NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility")!)
        status.title = "Waiting for Accessibility"
        toggle.title = "Cancel permission check"
        retry = { [weak self] in
            if pair { self?.details() } else { self?.enable() }
        }
        let until = ProcessInfo.processInfo.systemUptime + 120
        permissionTimer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            guard let self else { return }
            if CGPreflightPostEventAccess() {
                let action = self.retry
                self.stopWaiting()
                action?()
            } else if !alreadyRestarted && AXIsProcessTrusted() {
                self.stopWaiting()
                self.restart(pair: pair)
            } else if ProcessInfo.processInfo.systemUptime > until {
                self.stopWaiting()
                self.status.title = "Accessibility required"
            }
        }
        return false
    }

    func restart(pair: Bool) {
        let config = NSWorkspace.OpenConfiguration()
        config.createsNewApplicationInstance = true
        config.arguments = [pair ? "--resume-pair" : "--resume-enable"]
        NSWorkspace.shared.openApplication(at: Bundle.main.bundleURL, configuration: config) { app, _ in
            DispatchQueue.main.async {
                if app != nil { NSApp.terminate(nil) }
                else { self.status.title = "Quit and reopen Slate" }
            }
        }
    }

    @objc func enable() {
        if receiver != nil || permissionTimer != nil { pause(); return }
        guard let key = UserDefaults.standard.data(forKey: "pairedV2") else { details(); return }
        if allowed(pair: false) { listen(key) }
    }

    func listen(_ key: Data) {
        let server = Receiver(key: key)
        server.status = { [weak self, weak server] message in
            guard let self, self.receiver === server else { return }
            self.status.title = message
            if message == "Connected", let key = self.pending {
                UserDefaults.standard.set(key, forKey: "pairedV2")
                UserDefaults.standard.removeObject(forKey: "pairing")
                self.dismissCode()
            } else if server?.listener == nil {
                self.receiver = nil
                self.dismissCode()
                self.toggle.title = "Enable input"
                self.item.button?.title = "Slate"
            }
        }
        do {
            try server.start()
            receiver = server
            toggle.title = "Pause input"
            item.button?.title = "Slate •"
        } catch { dismissCode(); status.title = error.localizedDescription }
    }

    @objc func pause() {
        stopWaiting()
        dismissCode()
        receiver?.stop()
        receiver = nil
        toggle.title = "Enable input"
        item.button?.title = "Slate"
    }

    @objc func forget() {
        pause()
        UserDefaults.standard.removeObject(forKey: "pairedV2")
        UserDefaults.standard.removeObject(forKey: "pairing")
        status.title = "Pairing reset"
    }
    func applicationWillTerminate(_ notification: Notification) { pause() }
}

if CommandLine.arguments.contains("--test-qr") {
    let qr = qrImage("slate:2:192.0.2.1:AAAAAAAAAAAAAAAAAAAAAA")
    let data = NSBitmapImageRep(cgImage: qr).representation(using: .png, properties: [:])!
    try data.write(to: URL(fileURLWithPath: "build/test-qr.png"))
} else if CommandLine.arguments.contains("--test-server") {
    let testKey = randomBytes()
    let server = Receiver(key: testKey, dryRun: true)
    server.status = { print($0); fflush(stdout) }
    print(encoded(testKey))
    try server.start()
    RunLoop.main.run()
} else {
    let app = NSApplication.shared
    let delegate = Menu()
    app.delegate = delegate
    app.run()
}
