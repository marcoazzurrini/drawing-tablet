# Slate

Use an Android stylus as an absolute pointing device for the main Mac display. Look at the monitor while drawing on a dim tablet. Slate sends pen input over the local network and renders no screen mirror.

**Early prototype.** Android and macOS builds and a loopback protocol test have passed. Physical S Pen behavior, Bluetooth support, latency, and pressure recognition in browsers and native editors still need device tests.

## Build

Use a Mac with Xcode command line tools, a Gradle-compatible JDK (tested with 27), Android SDK platform 36 and build tools 36.0.0. Set JAVA_HOME and ANDROID_HOME for your installation.

```sh
./gradlew assembleDebug
./mac/build.sh
open build/Slate.app
```

Install the built APK at `app/build/outputs/apk/debug/app-debug.apk` from your own build on Android 10 or later. Transfer it wirelessly using a trusted file-sharing service or Android wireless debugging. For an already paired wireless debugging device, run `adb install -r app/build/outputs/apk/debug/app-debug.apk`. Both apps are development builds. The Mac app is locally signed and may need permission again after a rebuild.

## Connect over Wi-Fi

1. Put both devices on the same trusted local network. Use landscape orientation for the largest drawing surface.
2. On the Mac, open **Slate → Pairing details** in the menu bar. Enter the Mac's local IPv4 address and the 22-character key in Slate on the tablet. If multiple addresses appear, use the one for the shared network.
3. Choose **Enable input** on the Mac and allow Accessibility and local network access if prompted. Retry Enable after granting access. Allow incoming UDP on port 47321 on your private network if the firewall asks.
4. Tap **Connect over Wi-Fi**. Hover to aim, then draw inside the outline. Fingers are ignored. The active area assumes a 16:9 main display.
5. Press Back on Android to disconnect or choose **Pause input** on the Mac to stop listening. After sleep or a display change, enable input again. On connection loss, press Back and reconnect.

Treat the key like a password. Anyone with it and network access can control the pointer while Slate is enabled. Both apps save the key in local preferences. **Forget tablet** invalidates the key for all clients. Use a trusted network and never forward this port to the internet.

## Try Bluetooth without the Mac app

Pair the Mac and tablet in system Bluetooth settings, then choose **Bluetooth tablet** in Slate and select the Mac. Android must support the Bluetooth HID Device profile and the Mac must accept the digitizer descriptor. If either step fails, try Wi-Fi. The Bluetooth report includes a barrel button. Wi-Fi currently uses the pen tip only.

## Test

```sh
java tests/Wire.java
swift experiments/Pressure.swift
open experiments/pen.html
```

The first command launches the built Mac receiver on loopback with desktop event posting disabled. It tests a Java sender against Swift, including loss of contact and invalid packets. The second checks in-memory pressure conversion. On the test page, draw light to firm, verify the pointer type and pressure range, and confirm the stroke ends on lift. Then try the same brush gesture in your regular apps. No browser extension is needed. Some apps may see mouse events or fixed pressure.

## Current implementation

Kotlin reads stylus and hover samples, including motion history. The Wi-Fi sender requests low-latency mode, queues samples on a dedicated worker and repeats transitions. A random client nonce and an encrypted server challenge establish a session. AES-GCM protects pen data with the session challenge as associated data. Sequence numbers reject stale input. Acknowledgements are liveness hints only. A 200 ms inactivity watchdog releases held input. UDP can lose very short strokes. This prototype uses a custom protocol and has not been independently reviewed.

Swift posts tablet-subtype mouse events through Core Graphics. The [design notes](PLAN.md) cover future work including pressure compatibility, tilt, discovery, transport comparisons and measurement targets.
