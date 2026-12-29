import AppKit

final class Menu: NSObject, NSApplicationDelegate, NSWindowDelegate {
    private let store = PairingStore()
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
        for name in [NSWorkspace.willSleepNotification, NSWorkspace.screensDidSleepNotification,
                     NSWorkspace.sessionDidResignActiveNotification] {
            NSWorkspace.shared.notificationCenter.addObserver(self, selector: #selector(pause),
                name: name, object: nil)
        }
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
        panel.sharingType = .none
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
        do {
            guard let key = try store.load() else { details(); return }
            if allowed(pair: false) { listen(key) }
        } catch { status.title = "Could not read pairing · check Keychain access" }
    }

    func listen(_ key: Data) {
        let server = Receiver(key: key)
        server.status = { [weak self, weak server] state in
            guard let self, let server, self.receiver === server else { return }
            self.status.title = state.title
            switch state {
            case .connected:
                guard let key = self.pending else { return }
                self.dismissCode()
                do { try self.store.save(key) }
                catch {
                    self.pause()
                    self.status.title = "Could not save pairing · check Keychain access"
                }
            case .failed:
                self.receiver = nil
                self.dismissCode()
                self.toggle.title = "Enable input"
                self.item.button?.title = "Slate"
            default: break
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
        status.title = ReceiverState.paused.title
        receiver = nil
        toggle.title = "Enable input"
        item.button?.title = "Slate"
    }

    @objc func forget() {
        pause()
        do {
            try store.forget()
            status.title = "Pairing reset"
        } catch { status.title = "Pairing still saved · check Keychain access" }
    }
    func applicationWillTerminate(_ notification: Notification) { pause() }
}
