#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ADB="$HOME/Library/Android/sdk/platform-tools/adb"
APK="$PROJECT_DIR/dist/CrowdCounter-v0.2.2-arm64.apk"

if [ ! -f "$APK" ]; then
  echo "未找到 APK，请先运行: bash build-apk.sh"
  exit 1
fi

echo "[CrowdCounter Android] 检查已连接设备..."
"$ADB" devices
"$ADB" install -r "$APK"
echo "[CrowdCounter Android] 安装成功！在手机桌面打开「数人 CrowdCounter」即可离线使用。"
