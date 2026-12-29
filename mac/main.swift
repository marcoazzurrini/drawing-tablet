import AppKit
import Network
import CryptoKit

func randomBytes() -> Data {
    SymmetricKey(size: .bits128).withUnsafeBytes { Data($0) }
}

func pairingKey() -> Data {
    let defaults = UserDefaults.standard
    if let key = defaults.data(forKey: "pairing"), key.count == 16 { return key }
    let key = randomBytes()
    defaults.set(key, forKey: "pairing")
    return key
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

final class Menu: NSObject, NSApplicationDelegate {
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
        menu.addItem(withTitle: "Pairing details…", action: #selector(details), keyEquivalent: "").target = self
        menu.addItem(withTitle: "Forget tablet", action: #selector(forget), keyEquivalent: "").target = self
        menu.addItem(.separator())
        menu.addItem(withTitle: "Quit Slate", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q")
        item.menu = menu
        NSWorkspace.shared.notificationCenter.addObserver(self, selector: #selector(pause),
            name: NSWorkspace.willSleepNotification, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(pause),
            name: NSApplication.didChangeScreenParametersNotification, object: nil)
    }

    @objc func details() {
        let alert = NSAlert()
        alert.messageText = "Pair over Wi-Fi"
        alert.informativeText = "Use the same local network. Enter this Mac address and secret key in Slate on Android. Keep the key private."
        let field = NSTextField(wrappingLabelWithString: Host.current().addresses.filter {
            $0.contains(".") && !$0.contains(":") && !$0.hasPrefix("127.")
        }.joined(separator: "   ") + "\n" + encoded(pairingKey()))
        field.font = .monospacedSystemFont(ofSize: 16, weight: .medium)
        field.frame = NSRect(x: 0, y: 0, width: 360, height: 65)
        field.isSelectable = true
        alert.accessoryView = field
        NSApp.activate(ignoringOtherApps: true)
        alert.runModal()
    }

    @objc func enable() {
        if receiver != nil { pause(); return }
        guard CGPreflightPostEventAccess() || CGRequestPostEventAccess() else {
            status.title = "Allow Slate in Accessibility, then retry"
            return
        }
        let server = Receiver(key: pairingKey())
        server.status = { [weak self] message in self?.status.title = message }
        do {
            try server.start()
            receiver = server
            toggle.title = "Pause input"
            item.button?.title = "Slate •"
        } catch { status.title = error.localizedDescription }
    }

    @objc func pause() {
        receiver?.stop()
        receiver = nil
        toggle.title = "Enable input"
        item.button?.title = "Slate"
    }

    @objc func forget() {
        pause()
        UserDefaults.standard.removeObject(forKey: "pairing")
        status.title = "Pairing reset"
    }
    func applicationWillTerminate(_ notification: Notification) { pause() }
}

if CommandLine.arguments.contains("--test-server") {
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
