# Slate 0.4 engineering notes

## Ownership and threading

| Component | Owner | Responsibility |
| --- | --- | --- |
| Android `MainActivity`, `Pad`, `Surface` | Main thread | Manage a single foreground link, render connection state and capture stylus samples. Reject callbacks from earlier connection attempts. |
| `MacDiscovery`, `PairingStore` | Main thread for discovery results, serial executor for storage | Resolve a saved Mac, migrate older settings and persist confirmed pairings. |
| `WifiLink`, `Wire` | One socket writer and one acknowledgement reader | Bound the queue, encode samples, confirm the peer and detect a missing receiver. Each direction owns its cipher. |
| `BluetoothLink` | Android main thread | Register the experimental HID profile and reuse a seven-byte pen report. |
| Mac `Menu`, `Pairing`, `PairingStore` | AppKit main thread | Handle permission, QR lifetime, Keychain access and receiver start/stop. |
| `Receiver`, `Sample`, `Pen` | One serial input queue | Validate packets, enforce one active peer, recover from missing transitions and post Quartz events. |

The tablet copies each stylus sample before Android recycles the motion event. Connection changes redraw the pad. Motion leaves the static grid untouched. The Mac takes a display bounds snapshot at enable time and pauses when the display changes, the session resigns or the system sleeps.

The receiver never waits for AppKit. Pause drains its queue synchronously, releases a held drag and cancels outstanding connections. Queued notifications check receiver identity. The watchdog uses a single deadline timer, with no repeating timer while waiting for a peer.

## Wi-Fi protocol

The QR format stays at version 2 so existing pairings survive. A QR contains the Mac address and a random 16-byte secret. Anyone with this secret can impersonate the paired peer. Only scan codes you just opened on your own Mac. Bonjour provides an address hint and exposes a stable identifier derived from the pairing key. Treat it as visible on the LAN.

All integers and IEEE 754 floats use big-endian byte order. Each sealed message contains the provider-generated 12-byte IV, ciphertext and 16-byte AES-GCM tag.

| Datagram | Bytes | Contents |
| --- | ---: | --- |
| Hello | 17 | Version 3 followed by a random 16-byte client nonce |
| Reply | 61 | Sealed echo of the complete hello and a fresh 16-byte server challenge |
| Sample | 54 | Sealed state with the challenge as associated data |
| Acknowledgement | 36 | Sealed sequence number with the same challenge as associated data |

A sample contains a 64-bit sequence number, 32-bit stroke number, one-byte state (out, hover or contact), three floats for normalized X, Y and pressure, and one byte for the button. The receiver checks the length, authentication, ranges and strictly increasing sequence before changing state. Repeated states keep a session alive without posting duplicate input. A new stroke number while pressed releases the previous stroke first.

The Mac also accepts the 16-byte hello from Android 0.2 and 0.3. Only those clients receive legacy eight-byte liveness hints. Android 0.4 requires authenticated replies and acknowledgements. Acknowledgements must advance and cannot claim a future sample. The Mac limits pending peers to 12, expires them after two seconds and drops all other peers on the first valid sample.

## Failure behavior

- Android waits for a confirmed connection before accepting strokes. The bounded 128-entry queue keeps the UI independent of network delays. Overflow or a queued sample older than 100 ms ends the connection. This age measures time since Android captured the sample in the app.
- A state transition is sent twice. A stationary pen sends a full state after 45 ms idle. UDP can still lose a very short tap. Android ends the session after 1.5 seconds without a valid acknowledgement.
- Back, pause and overload attempt a final lift. If a tablet disappears, the receiver releases the pointer after 200 ms without valid progress, subject to OS scheduling. A timed-out session must handshake again.
- The Mac requires Accessibility permission. Use **Pause input** to stop network input and **Forget tablet** to revoke the saved credential. An older Mac build cannot read a migrated Keychain item. Re-pair if reverting versions.

## Verification

Run `./tests/check.sh` on macOS with JDK 21 and Android SDK 36. It builds an isolated companion, runs Kotlin against Swift on loopback, checks legacy Java interoperability, tests QR decoding, runs lint and assembles the non-debuggable preview APK. The receiver prints events instead of posting desktop input. The test process needs UDP port 47322 free.

Run `./tests/benchmark.sh` to compare sample encoding against a Java equivalent of the 0.3 allocation pattern. Discard the first warm-up round. With OpenJDK 27 on the development Mac, the last two rounds of 50,000 samples measured 3,835 versus 1,027 allocated bytes per sample. This diagnostic excludes queueing, Android's crypto provider, network transport and event posting. It cannot predict physical pen latency.

For the 0.4 upgrade check, a 2960 × 1848 Android emulator retained an existing pairing across an in-place install and cold restart. Simulated strokes ended on lift, Back during contact and forced process exit. Four five-second synthetic stroke runs showed approximately 20 MiB of proportional set size. Physical pressure, long-session memory, Bluetooth compatibility and end-to-end Wi-Fi latency still require hardware testing. See [the measurement plan](PLAN.md).
