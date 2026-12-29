# Slate

Turn your Android tablet into a wireless drawing tablet for Mac. Hover the S Pen to aim, then draw on the tablet while looking at your Mac display.

**[Download Slate for Android ↓](https://github.com/marcoazzurrini/drawing-tablet/releases/download/v0.3/Slate-0.3.apk)** · APK · 10.2 MB · Android 10 or later

[Release notes and checksum](https://github.com/marcoazzurrini/drawing-tablet/releases/tag/v0.3) · [Mac setup](#set-up-the-mac) · [Bluetooth mode](#try-bluetooth-without-the-mac-app)

## Install on Android

1. Open this page on your tablet and tap **Download Slate for Android** above.
2. Open **Slate-0.3.apk** from your browser's downloads or **My Files → Downloads**.
3. If Android asks for permission, allow this browser or file manager to install unknown apps, return to the installer and tap **Install**. You can turn that permission off again afterward.
4. Open **Slate** and turn the tablet to landscape.

**Upgrading from 0.2?** Tap **Update** to keep your saved pairing. Your Mac companion can stay as it is.

**Upgrading from 0.1?** Tap **Update** when Android asks. Rebuild and reopen the Mac companion too, then pair once with the QR code.

**Preview build.** Version 0.3 is debug-signed. The apps build and the local protocol test passes. Physical S Pen behavior, latency, Bluetooth and pressure recognition in drawing apps still need device testing.

## Set up the Mac

If Slate is already in your Mac menu bar, [skip to pairing](#connect-over-wi-fi). Otherwise, build the Wi-Fi companion from source with Xcode Command Line Tools installed. The APK above is ready to use independently of the Android build tools.

```sh
git clone https://github.com/marcoazzurrini/drawing-tablet.git
cd drawing-tablet
./mac/build.sh
open build/Slate.app
```

The build uses an available Apple Development certificate. To select a specific signing identity, set `SLATE_SIGN_IDENTITY` before building. Without a certificate the script falls back to ad hoc signing, which may require renewed Accessibility approval after updates.

If macOS shows Slate enabled but pointer access still fails after an update, remove only the old Slate row in **System Settings → Privacy & Security → Accessibility**. Use **+** to add the current `build/Slate.app`, then enable it. Slate can reveal the correct copy with **Show in Finder**. Retry **Pair tablet** if it does not resume automatically.

## Connect over Wi-Fi

1. Connect the tablet and Mac to the same trusted Wi-Fi network.
2. On the Mac, choose **Slate → Pair tablet**. Allow Accessibility and local network access if prompted. If you had to open Settings, return to **Pair tablet** afterward.
3. On Android, tap **Scan Mac QR code**, allow camera access and point it at the code on the Mac. The pairing window closes when connected. Hover to aim and draw inside the outline.
4. Next time, choose **Enable input** if Slate is paused, then tap **Connect to my Mac**. Slate looks up the paired Mac with Bonjour and can also try its saved address.

**Drawing fullscreen.** The four corner marks frame the 16:9 active area. Use the dot grid and center cross to orient your pen. Swipe inward from the bottom edge to reveal Android navigation temporarily. Use Back to disconnect.

**Troubleshooting.** If the code expires, choose **Pair tablet** again. If reconnecting fails, press Back, check that both devices can communicate on the local network and choose **Pair again**. Guest networks may block connections. Slate uses UDP port 47321. Press Back to disconnect or choose **Pause input** on the Mac. Sleep and display changes pause input.

**Privacy.** Camera decoding runs locally. The QR contains a private pairing key. An unused invitation expires in two minutes or when closed. After pairing, that key remains valid until you choose **Forget tablet** or successfully pair a replacement. Keep the QR private and avoid screenshots. Both apps save the key in local preferences. Anyone with the key and network access can control the pointer while input is enabled.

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
