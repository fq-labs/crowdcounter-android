#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$PROJECT_DIR"

if command -v brew >/dev/null 2>&1 && [ -d "$(brew --prefix openjdk@17 2>/dev/null)/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

export ANDROID_HOME="$HOME/Library/Android/sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"

echo "[CrowdCounter Android] JAVA: $(java -version 2>&1 | head -n 1)"
echo "[CrowdCounter Android] Running unit tests + building compressed arm64 Release APK..."
gradle --no-daemon testDebugUnitTest assembleRelease

mkdir -p dist
APK_SRC="app/build/outputs/apk/release/app-release.apk"
APK_DST="dist/CrowdCounter-v0.2.2-arm64.apk"
cp "$APK_SRC" "$APK_DST"
ls -lh "$APK_DST"
echo "[CrowdCounter Android] 构建完成: $PROJECT_DIR/$APK_DST"
