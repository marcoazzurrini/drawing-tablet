#!/bin/sh
# Build outside the installed companion. No Accessibility permission required.
set -eu
cd "$(dirname "$0")/.."
export SLATE_BUILD_DIR="$PWD/build/check"
export SLATE_TEST_RECEIVER="$SLATE_BUILD_DIR/Slate.app/Contents/MacOS/Slate"
SLATE_SIGN_IDENTITY=- ./mac/build.sh
./gradlew assemblePreview lintPreview :app:testDebugUnitTest --rerun
grep -q 'skipped="0" failures="0" errors="0"' \
    app/build/test-results/testDebugUnitTest/TEST-io.marco.slate.WireTest.xml
java tests/Wire.java
"$SLATE_TEST_RECEIVER" --test-qr
set -- "${GRADLE_USER_HOME:-$HOME/.gradle}"/caches/modules-2/files-2.1/com.google.zxing/core/3.5.3/*/core-3.5.3.jar
java -cp "$1" tests/QR.java
