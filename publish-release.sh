#!/usr/bin/env bash
set -euo pipefail

# 一键将 CrowdCounter Android 仓库推送到 fq-labs 并发布 v0.2.2 Release APK
REPO_OWNER="fq-labs"
REPO_NAME="crowdcounter-android"
REPO_FULL="${REPO_OWNER}/${REPO_NAME}"
TAG="v0.2.2"
APK_FILE="dist/CrowdCounter-v0.2.2-arm64.apk"
SHA_FILE="dist/CrowdCounter-v0.2.2-arm64.apk.sha256"

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$PROJECT_DIR"

if ! command -v gh >/dev/null 2>&1; then
  echo "[Error] GitHub CLI (gh) not found. Install via: brew install gh"
  exit 1
fi

CURRENT_USER="$(gh api user --jq .login 2>/dev/null || true)"
if [ "$CURRENT_USER" != "$REPO_OWNER" ]; then
  echo "[Action Required] 当前 gh 登录账号为 '${CURRENT_USER:-未登录}'，需要切换或登录为 '${REPO_OWNER}'："
  echo "  1) 登录 fq-labs：gh auth login"
  echo "     （或若已登录多账号：gh auth switch --user ${REPO_OWNER}）"
  echo "  2) 然后重新运行：bash publish-release.sh"
  exit 1
fi

if [ ! -f "$APK_FILE" ] || [ ! -f "$SHA_FILE" ]; then
  echo "[Error] Missing release artifacts ($APK_FILE or $SHA_FILE). Run: bash build-apk.sh"
  exit 1
fi

if gh repo view "$REPO_FULL" >/dev/null 2>&1; then
  echo "[OK] Repo $REPO_FULL already exists. Pushing main..."
  if ! git remote get-url origin >/dev/null 2>&1; then
    git remote add origin "https://github.com/${REPO_FULL}.git"
  fi
  git push -u origin main
else
  echo "[Info] Creating public repo $REPO_FULL and pushing main..."
  gh repo create "$REPO_FULL" \
    --public \
    --source=. \
    --remote=origin \
    --push \
    --description "100% offline Android people & object counter powered by ONNX Runtime + YOLO11 (27 MB, 0 INTERNET permission)"
fi

if gh release view "$TAG" --repo "$REPO_FULL" >/dev/null 2>&1; then
  echo "[Info] Release $TAG already exists. Updating assets..."
  gh release upload "$TAG" "$APK_FILE" "$SHA_FILE" --repo "$REPO_FULL" --clobber
else
  echo "[Info] Creating GitHub Release $TAG with signed APK..."
  gh release create "$TAG" "$APK_FILE" "$SHA_FILE" \
    --repo "$REPO_FULL" \
    --title "CrowdCounter v0.2.2 (Offline arm64-v8a)" \
    --notes "$(cat <<'NOTES'
### Highlights
- **100% Offline & Zero `INTERNET` Permission**: Verified via `aapt2 dump permissions`. Your photos never leave your phone.
- **27 MB Compressed APK (`arm64-v8a`)**: Uses dynamically quantized `yolo11s_int8.onnx` (9.4 MB) for high-recall photo counting, `yolo11n.onnx` (10.2 MB) for fast live-camera detection, compressed `libonnxruntime.so`, and R8 shrinking.
- **3-Tier Tiling (`Standard` / `2×2` / `4×4`)**: Tested on a real Huawei P40 against a nighttime Hongqiao Airport 200-taxi photo — detected cars jumped from **23 → 36 → 87**.
- **8 COCO Object Categories**: People, Poultry/Birds, Cats/Dogs, Livestock, Vehicles, Bottles/Cups/Bowls, Fruit, and All Objects.
- **Clean Preview, Optional Export Blur**: Verification & live camera previews remain 100% sharp; compact head-blur ellipses apply only when saving to gallery (optional toggle).
- **Release-Signed**: Signed with the official Fengqing Studio (`CN=Fengqing Studio, OU=fq-labs`) release certificate. If upgrading from an earlier debug-signed test build (`v0.1.0–v0.2.2` debug), uninstall the old app once before installing this release APK.

### Verify Download
```bash
shasum -a 256 -c CrowdCounter-v0.2.2-arm64.apk.sha256
```

Product page: https://studio.airdix.com/crowdcounter
NOTES
)"
fi

echo "[Done] Published https://github.com/${REPO_FULL}/releases/tag/${TAG}"
