#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
bundle=${SLATE_BUILD_DIR:-build}/Slate.app
dest=$bundle/Contents
mkdir -p "$dest/MacOS"
cat > "$dest/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>CFBundleExecutable</key><string>Slate</string>
<key>CFBundleIdentifier</key><string>io.marco.slate</string>
<key>CFBundleName</key><string>Slate</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleVersion</key><string>4</string>
<key>LSUIElement</key><true/>
<key>NSBonjourServices</key><array><string>_slatepen._udp</string></array>
<key>NSLocalNetworkUsageDescription</key><string>Receive S Pen input from your paired tablet.</string>
</dict></plist>
PLIST
swiftc -O -whole-module-optimization mac/*.swift -o "$dest/MacOS/Slate"
# Keep the designated requirement stable across rebuilds when a development
# certificate is available. Set SLATE_SIGN_IDENTITY to select one explicitly.
identity=${SLATE_SIGN_IDENTITY:-}
if [ -z "$identity" ]; then
    identity=$(security find-identity -v -p codesigning | awk '/"Apple Development:/ {print $2; exit}')
fi
if [ -z "$identity" ]; then
    echo "No Apple Development identity found. Ad hoc builds may need fresh Accessibility approval." >&2
    identity=-
fi
codesign --force --sign "$identity" "$bundle"
codesign --verify --strict "$bundle"
