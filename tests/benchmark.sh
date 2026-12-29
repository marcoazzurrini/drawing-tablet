#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
./gradlew :app:compilePreviewKotlin
classes=app/build/intermediates/built_in_kotlinc/preview/compilePreviewKotlin/classes
set -- "${GRADLE_USER_HOME:-$HOME/.gradle}"/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.4.21/*/kotlin-stdlib-2.4.21.jar
java -cp "$classes:$1" tests/EncoderBench.java
