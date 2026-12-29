# Slate

Turn your Android tablet into a wireless drawing tablet for Mac. Hover the S Pen to aim, then draw on the tablet while looking at your Mac display.

**[Download Slate for Android ↓](https://github.com/marcoazzurrini/drawing-tablet/releases/download/v0.1/Slate-0.1.apk)** · APK · 2.6 MB · Android 10 or later

[Release notes and checksum](https://github.com/marcoazzurrini/drawing-tablet/releases/tag/v0.1) · [Mac setup](#set-up-the-mac) · [Bluetooth mode](#try-bluetooth-without-the-mac-app)

## Install on Android

1. Open this page on your tablet and tap **Download Slate for Android** above.
2. Open **Slate-0.1.apk** from your browser's downloads or **My Files → Downloads**.
3. If Android asks for permission, allow this browser or file manager to install unknown apps, return to the installer and tap **Install**. You can turn that permission off again afterward.
4. Open **Slate** and turn the tablet to landscape.

**Preview build.** Version 0.1 is debug-signed. The apps build and the local protocol test passes. Physical S Pen behavior, latency, Bluetooth and pressure recognition in drawing apps still need device testing.

## Set up the Mac

If Slate is already in your Mac menu bar, [skip to pairing](#connect-over-wi-fi). Otherwise, build the Wi-Fi companion from source with Xcode Command Line Tools installed. The APK above is ready to use independently of the Android build tools.

```sh
git clone https://github.com/marcoazzurrini/drawing-tablet.git
cd drawing-tablet
./mac/build.sh
open build/Slate.app
```

The Mac app is locally signed and may need permission again after a rebuild.

## Connect over Wi-Fi

1. Put both devices on the same trusted local network. Use landscape orientation for the largest drawing surface.
2. On the Mac, open **Slate → Pairing details** in the menu bar. Enter the Mac's local IPv4 address and the 22-character key in Slate on the tablet. If multiple addresses appear, use the one for the shared network.
3. Choose **Enable input** on the Mac and allow Accessibility and local network access if prompted. Retry Enable after granting access. Allow incoming UDP on port 47321 on your private network if the firewall asks.
4. Tap **Connect over Wi-Fi**. Hover to aim, then draw inside the outline. Fingers are ignored. The active area assumes a 16:9 main display.
5. Press Back on Android to disconnect or choose **Pause input** on the Mac to stop listening. After sleep or a display change, enable input again. On connection loss, press Back and reconnect.

Treat the key like a password. Anyone with it and network access can control the pointer while Slate is enabled. Both apps save the key in local preferences. **Forget tablet** invalidates the key for all clients. Use a trusted network and never forward this port to the internet.

## Try Bluetooth without the Mac app

Pair the Mac and tablet in system Bluetooth settings, then choose **Bluetooth tablet** in Slate and select the Mac. Android must support the Bluetooth HID Device profile and the Mac must accept the digitizer descriptor. If either step fails, try Wi-Fi. The Bluetooth report includes a barrel button. Wi-Fi currently uses the pen tip only.

## Build Android from source

For development, use a Gradle-compatible JDK (tested with 27), Android SDK platform 36 and build tools 36.0.0. Set JAVA_HOME and ANDROID_HOME for your installation.

```sh
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. With wireless debugging already paired, run `adb install -r app/build/outputs/apk/debug/app-debug.apk`. A build signed with a different key requires uninstalling the previous app first, which clears saved pairing details.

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
