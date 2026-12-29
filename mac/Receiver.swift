import Foundation
import Network
import CryptoKit

enum ReceiverState {
    case waiting, connected, paused, failed(String)

    var title: String {
        switch self {
        case .waiting: return "Waiting for tablet"
        case .connected: return "Connected"
        case .paused: return "Paused"
        case .failed(let reason): return reason
        }
    }
}

private final class Peer {
    let connection: NWConnection
    var challenge: Data?
    var legacy = false
    var last = ProcessInfo.processInfo.systemUptime
    var lastHello = -Double.infinity
    var lastAck = -Double.infinity
    var previous: Sample?

    init(_ connection: NWConnection) { self.connection = connection }
    func send(_ bytes: Data) { connection.send(content: bytes, completion: .idempotent) }
}

// All peer, timer and pointer state belongs to this serial queue. Only the
// status callback crosses to AppKit. stop() drains in-flight work before return.
final class Receiver {
    private static let idleTimeout = 0.20
    private static let handshakeTimeout = 2.0
    private let queue = DispatchQueue(label: "io.marco.slate.input", qos: .userInteractive,
                                      autoreleaseFrequency: .workItem)
    private let pen: Pen
    private let key: SymmetricKey
    private var listener: NWListener?
    private var peers: [Peer] = []
    private var active: Peer?
    private var timer: DispatchSourceTimer?
    var status: (ReceiverState) -> Void = { _ in }

    init(key: Data, dryRun: Bool = false) {
        self.key = SymmetricKey(data: key)
        pen = Pen(dryRun: dryRun)
    }

    private func notify(_ state: ReceiverState) {
        // Keep dry-run status and event logs ordered on the same queue.
        if pen.dryRun { status(state); return }
        DispatchQueue.main.async { [weak self] in self?.status(state) }
    }

    func start() throws {
        let options = NWParameters.udp
        if pen.dryRun { options.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: 47322) }
        let server = try NWListener(using: options, on: pen.dryRun ? .any : 47321)
        if !pen.dryRun {
            let id = key.withUnsafeBytes { SHA256.hash(data: Data($0)).prefix(6).map { String(format: "%02x", $0) }.joined() }
            server.service = NWListener.Service(name: "Slate-" + id, type: "_slatepen._udp")
        }
        queue.sync {
            listener = server
            server.stateUpdateHandler = { [weak self, weak server] state in
                guard let self, let server, self.listener === server else { return }
                switch state {
                case .ready: self.notify(.waiting)
                case .failed(let error): self.shutdown(); self.notify(.failed(error.localizedDescription))
                default: break
                }
            }
            server.newConnectionHandler = { [weak self, weak server] connection in
                guard let self, let server, self.listener === server,
                      self.active == nil, self.peers.count < 12 else { connection.cancel(); return }
                let peer = Peer(connection)
                self.peers.append(peer)
                if self.peers.count == 1 { self.scheduleTimeout() }
                connection.start(queue: self.queue)
                self.read(peer)
            }
            server.start(queue: queue)
            let watchdog = DispatchSource.makeTimerSource(queue: queue)
            watchdog.setEventHandler { [weak self] in
                guard let self else { return }
                let now = ProcessInfo.processInfo.systemUptime
                for peer in self.peers where now - peer.last >= (peer === self.active ? Self.idleTimeout : Self.handshakeTimeout) {
                    self.drop(peer)
                }
                self.scheduleTimeout()
            }
            timer = watchdog
            watchdog.resume()
        }
    }

    // No wakeups with an empty listener. Recheck the latest deadline when
    // the timer fires, instead of rescheduling for each stylus sample.
    private func scheduleTimeout() {
        let deadline: Double
        if let active { deadline = active.last + Self.idleTimeout }
        else if let oldest = peers.first { deadline = oldest.last + Self.handshakeTimeout }
        else { return }
        let delay = max(0, deadline - ProcessInfo.processInfo.systemUptime)
        timer?.schedule(deadline: .now() + delay, leeway: .milliseconds(2))
    }

    private func read(_ peer: Peer) {
        peer.connection.receiveMessage { [weak self, weak peer] data, _, _, error in
            guard let self, let peer, self.peers.contains(where: { $0 === peer }) else { return }
            if error != nil { self.drop(peer); return }
            if let data { self.handle(data, peer) }
            if self.peers.contains(where: { $0 === peer }) { self.read(peer) }
        }
    }

    private func handle(_ data: Data, _ peer: Peer) {
        let now = ProcessInfo.processInfo.systemUptime
        if active === peer && now - peer.last >= Self.idleTimeout { drop(peer); return }
        // 0.2 and 0.3 use a 16-byte nonce. 0.4 adds a version byte to the
        // authenticated echo and requires a sealed acknowledgement.
        if active == nil && (data.count == 16 || (data.count == 17 && data.first == 3)) {
            guard now - peer.lastHello >= 0.25 else { return }
            peer.lastHello = now
            peer.legacy = data.count == 16
            let challenge = randomBytes()
            peer.challenge = challenge
            if let reply = try? AES.GCM.seal(data + challenge, using: key).combined { peer.send(reply) }
            return
        }
        guard data.count == 54, let challenge = peer.challenge,
              let box = try? AES.GCM.SealedBox(combined: data),
              let plain = try? AES.GCM.open(box, using: key, authenticating: challenge),
              let sample = Sample(plain), sample.number > (peer.previous?.number ?? 0) else { return }
        peer.last = now
        if active == nil {
            active = peer
            scheduleTimeout()
            for other in peers where other !== peer { drop(other) }
            notify(.connected)
        }
        if now - peer.lastAck >= 0.1 {
            peer.lastAck = now
            let number = plain.prefix(8)
            if peer.legacy { peer.send(number) }
            else if let reply = try? AES.GCM.seal(number, using: key, authenticating: challenge).combined {
                peer.send(reply)
            }
        }
        if !sample.sameInput(as: peer.previous) { pen.apply(sample) }
        peer.previous = sample
    }

    private func drop(_ peer: Peer) {
        if active === peer { pen.release(); active = nil; notify(.waiting) }
        peers.removeAll { $0 === peer }
        peer.connection.cancel()
    }

    private func shutdown() {
        timer?.cancel()
        timer = nil
        listener?.cancel()
        listener = nil
        for peer in peers { drop(peer) }
        pen.release()
    }

    func stop() { queue.sync { shutdown() } }
}
