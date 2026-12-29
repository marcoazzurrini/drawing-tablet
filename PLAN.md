# Galaxy Tab to Mac drawing tablet

Design goals and further experiments. For implemented features and the current UDP transport, see [README](README.md).

Wireless only, including setup and testing. Build for eyes on the Studio Display. Hover aims the cursor, contact starts ink, pressure controls the brush, and lifting the pen ends the stroke while retaining hover. A dim tablet shows only the active boundary and connection state. No video stream, screen capture, cloud service or account is needed.

## System-wide input and everyday setup

The Mac desktop is the target. Use the same input path for Finder, native editors and unmodified drawing websites. No per-site integration, browser extension, custom drawing window or app-specific pairing. Separate basic pointing and dragging from full pen support in compatibility reports.

Try direct Bluetooth HID first for setup simplicity. Keep it if pairing alone delivers accurate mapping, consistent latency and pressure across browsers and native editors. For Wi-Fi, ship a signed, notarized menu bar helper. Guide the user through local network access and event-posting permissions as needed, pair once, select the main display by default and offer launch at login. Remember the trusted tablet and reconnect when the tablet app opens. Start drawing with one tap on the tablet. Keep the helper out of focus and make pause and forget-device controls easy to find.

## First decision — prove brush behavior on the Mac

Open [the offline pen check](experiments/pen.html) in Safari, Chrome and Firefox. Use a mouse as a control. For each backend check hover, taps, slow light-to-firm strokes, release outside the canvas and switching tabs. Expect [Pointer Events](https://www.w3.org/TR/pointerevents3/) with pointerType equal to pen and variable pressure during contact. A constant 0.5 while pressed can be the default for a device without pressure. Confirm one stroke per contact in an unmodified drawing website with a pressure-sensitive brush enabled, then switch to a native editor without reconnecting. Record browser, version, backend, pointer type, pressure range and observed brush behavior.

Use [VirtualTablet](https://www.sunnysidesoft.com/virtualtablet/download/) over local Wi-Fi as a reference if available. Compare the same brush, canvas, zoom and stabilization settings. If it already feels right and works in the intended editor, it may cover the whole personal use case.

For a custom build, start with a Swift replay tool and a separate AppKit event viewer. Require a real tapered stroke in both a web app and a native editor. Use Krita as a reference and test the actual daily editor separately. Keep the receiver independent of the output backend.

Run `swift experiments/Pressure.swift` to repeat the offline experiment. On this Mac (macOS 27.2.1) a synthetic ramp of 4,096 inputs yielded the following distinct readings.

| Event constructed | Quartz tablet pressure | AppKit pressure |
| --- | ---: | ---: |
| Left drag with tablet subtype | 4,096 | 272 |
| Tablet pointer | 4,096 | 4,096 |

Both readings were monotonic. This tests local conversion only. It measures neither S Pen resolution nor delivery through the window server. The 272 count is specific to this experiment.

1. With explicit user activation and macOS event-posting permission, replay a slow pressure ramp inside a designated test canvas. Start with proximity enter, hover, down, drags with tablet subtype, up and proximity exit. Set consistent device ID, button mask, coordinates and both pressure fields. Inspect the receiving process for dropped samples, subtype, pressure, and duplicate strokes.
2. Test dedicated tablet points with the required mouse transitions separately. Compare against a physical tablet trace if available. Never blindly send two motion streams. Select the sequence that produces one continuous stroke with fine light-pressure control, clean taps and no ink on hover. Test app switching and coalescing.
3. If apps ignore or excessively quantize pressure, investigate a virtual HID digitizer with tip, in-range, X/Y and tip pressure reports. Check signing, entitlements and actual macOS digitizer routing before investing in a driver. A mouse-only backend remains useful for diagnostics. Do not promise pressure support per editor until verified.

Apple documents [pressure fields](https://developer.apple.com/documentation/coregraphics/cgeventfield/tableteventpointpressure), [tablet subtypes](https://developer.apple.com/documentation/appkit/nsevent/eventsubtype/tabletpoint), [tablet events](https://developer.apple.com/documentation/appkit/nsevent/eventtype/tabletpoint) and [Core HID](https://developer.apple.com/documentation/corehid/hidvirtualdevice). These APIs alone do not guarantee brush compatibility.

## Capture and transport

- **Android** — Kotlin, a single immersive custom View and a dedicated socket writer. Request unbuffered stylus dispatch and measure its effect. Handle hover and touch separately. Track the stylus by pointer ID through multi-touch, ignore fingers, process historical samples oldest first, and handle cancellation, focus loss and rotation. Copy primitives before returning the recycled MotionEvent. Record raw pressure, tilt, orientation, buttons and tool availability. Keep pressure linear initially, calibrate against the device range and defer any curve to the Mac. Test Samsung Air Command interference. See [Android stylus input](https://developer.android.com/develop/ui/views/touch-and-input/stylus-input/advanced-stylus-features).
- **Wi-Fi helper** — both devices on the same local network, preferably a strong 5 GHz signal on the same access point. No internet dependency. Use Android’s [low-latency Wi-Fi lock](https://developer.android.com/reference/android/net/wifi/WifiManager#WIFI_MODE_FULL_LOW_LATENCY) while armed, foreground and screen on. Release on pause. Measure the effect on jitter and battery. Install the APK via wireless debugging or a signed download.
- **Mac** — Swift menu bar app with SwiftUI settings, Network.framework and a serial queue for decoding, mapping and posting. Keep UI updates and disk logging off the input queue. Advertise via Bonjour and discover via Android NSD. Offer QR pairing with a pinned host identity and single-use invitation. Require explicit approval on the Mac, authenticate returning clients, allow revocation and arm only one session. Provide a visible stop action and emergency shortcut.
- **Transport** — prototype [QUIC datagrams](https://developer.apple.com/documentation/network/nwparameters) for motion and a reliable stream in the same encrypted session for configuration and stroke boundaries. Verify Android library interoperability and datagram negotiation first. Benchmark against a simpler TLS socket with TCP_NODELAY. Prefer the simpler implementation if tail latency under packet loss is comparable. Never accept unauthenticated input or replayable early data.
- **Protocol** — use a versioned hello carrying capabilities, active bounds and rotation. Each datagram includes a stroke ID and the latest complete state, optionally repeating the previous sample for loss recovery. Use 40-byte little-endian samples with u32 sequence, u64 monotonic sample time in ns, five float32 values (normalized x/y, raw pressure, tilt and orientation), u32 buttons, u8 phase, u8 tool and u16 flags. Send transitions immediately on both channels. Deduplicate by stroke and sequence, recover a missing down from active state, and never reopen a closed stroke on late delivery. Preserve short taps via reliable down/up records. Validate finite values and ranges, and test shared binary fixtures on both platforms. Never wait for a frame or batch.
- **Failure handling** — bound the queue by age, replace redundant hover first, and abort a stalled session instead of replaying old strokes. Send heartbeats every 50 ms even with a stationary tip. On disconnect, timeout (initially 200 ms), cancellation or display change, release held buttons, exit proximity, discard stale input and require a fresh down. Test network loss mid-stroke. Cancellation can stop future ink but cannot safely undo another app's work.

### Bluetooth comparison

Test [Android Bluetooth HID Device](https://developer.android.com/reference/android/bluetooth/BluetoothHidDevice) as a direct digitizer. Verify the Galaxy exposes the profile, then send a pen descriptor with absolute X/Y, in-range, tip switch, barrel button and pressure. Check macOS mapping, hover, pressure and lift in the same editor. This could eliminate the Mac helper and work without a router. Profile availability and correct app recognition are open questions. If direct HID wins on feel and features, prefer it. Bluetooth LE GATT is a separate option with negotiated connection intervals. Do not infer Classic HID performance from BLE timing.

[T3 Connect](https://github.com/pingdotgg/t3code/blob/main/infra/relay/README.md) separates connection setup from direct traffic. Borrow that separation and keep all pen data local.

## Geometry and feel

The connected Studio Display reports 5120 × 2880 pixels, 2560 × 1440 Quartz bounds at 60 Hz. [Samsung lists the S8 Ultra](https://www.samsung.com/uk/business/tablets/galaxy-tab-s/galaxy-tab-s8-ultra-wi-fi-graphite-256gb-sm-x900nzaeeub/) at 14.6 inches and 2960 × 1848. Confirm the model and measure the actual usable View after insets. At full resolution in landscape, use a centered 2960 × 1665 area, leaving about 92 pixels above and below. This keeps circles round.

Compute scale = min(viewWidth / displayWidth, viewHeight / displayHeight). Center the scaled display rectangle in the View. Map normalized coordinates into the selected CGDisplayBounds including its origin, clamping just inside the last edge. Keep floating point precision. Ignore downs outside the rectangle and clamp active strokes at its edge until lift. Freeze the transform during contact. Offer a smaller adjustable area for wrist drawing. Check a nine-point grid, diagonals and circles before adding calibration or smoothing.

## Build and acceptance order

1. **System input** — run the browser and native tests for Bluetooth HID and Mac replay. Record app version, brush and observed event sequence.
2. **Wireless vertical slice** — capture S Pen input and compare raw, received and posted traces. Check slow lines, fast loops, light taps, pressure ramps, palm contact and all corners. Target under one logical point of software mapping error in deterministic grid tests. Measure human targeting separately.
3. **Latency pass** — target p95 below 5 ms from Android callback to Mac post over Wi-Fi as a stretch goal. Estimate clock offset with repeated minimum-RTT exchanges, report uncertainty, and log source sample age separately. Report median, p95, p99, queue depth, missed transitions and longest gap over a ten-minute run. Use a 240 fps camera framing pen and display together for actual tip-to-ink delay (4.17 ms per camera frame). At 60 Hz each display refresh takes 16.7 ms. Compare Wi-Fi and Bluetooth HID with the same camera setup, both on a quiet network and during competing traffic. Test after idle as well as during sustained strokes. Choose by visible p95 delay, pauses, stroke accuracy and pressure fidelity. Never equate socket RTT with visible lag.
4. **Reliability and polish** — require zero stuck drags across repeated disconnects, sleep, lock, focus loss and reconnects. Add pressure curves, barrel button mapping, optional tilt after axis verification, dimming and saved display profiles. Keep smoothing and prediction disabled by default until measured traces justify them.
