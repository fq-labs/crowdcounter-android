# CrowdCounter Android

> 100% offline Android people & object counter powered by **ONNX Runtime + YOLO11**.  
> **27 MB** `arm64-v8a` APK · **0 `INTERNET` permission** · Auditable MIT source.

**[Download APK v0.2.2 (27 MB)](https://github.com/fq-labs/crowdcounter-android/releases/latest)** · **[Product Page](https://studio.airdix.com/crowdcounter)** · **[Privacy Policy](https://studio.airdix.com/privacy)**

---

## Why Offline?

Most counting apps either upload your photos to a remote cloud API or ask for broad network permissions. CrowdCounter removes `android.permission.INTERNET` entirely — the Android OS enforces that no image, box, or telemetry can ever leave your phone.

Verify permissions yourself on any downloaded APK:

```bash
aapt2 dump permissions CrowdCounter-v0.2.2-arm64.apk
```

Expected permissions:
- `android.permission.CAMERA` (for live counting)
- `android.permission.WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="28"`, legacy Android 8–9 gallery export only)
- `com.airdix.crowdcounter.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (AndroidX internal)

## Highlights (`v0.2.2`)

- **Dual-Model Compressed Build (27 MB, −61% vs v0.2.1)**:
  - Photo mode: dynamically quantized **`yolo11s_int8.onnx`** (9.4 MB) for higher small-object recall.
  - Live camera mode: **`yolo11n.onnx`** (10.2 MB) for fast on-device FPS.
  - Compressed `libonnxruntime.so` (`extractNativeLibs="true"`) + R8 code & resource shrinking.
- **3-Tier Tiling (`Standard` / `2×2` / `4×4`)**:
  - Real Huawei P40 benchmark on a nighttime Hongqiao Airport 200-taxi queue photo: **23 → 36 → 87** detected cars.
  - Sensitivity slider range: `0.10–0.65`, with live tile progress indicator.
- **8 COCO Object Groups**: People, Poultry/Birds, Cats/Dogs, Livestock, Vehicles, Bottles/Cups/Bowls, Fruit, and All Objects — units (`人/只/头/辆/个`) switch automatically.
- **Occlusion-Safe De-duplication**: Standard mode uses pure `IoU > 0.50` so occluded back-row people are kept; multi-tile mode only suppresses cross-tile horizontally aligned half-body duplicates.
- **Clean Preview, Optional Export Blur**: Verification and live camera previews stay 100% sharp. Compact elliptical head blur applies only when exporting to gallery with the toggle enabled.
- **Interactive Verification**: Pinch-to-zoom, tap `+1 / −1`, undo, and export annotated photo or `3:4` summary card to `Pictures/CrowdCounter/`.

## Verify Download (v0.2.2)

- **File**: `CrowdCounter-v0.2.2-arm64.apk` (`28,563,329` bytes)
- **SHA-256**: `474e23c2e5c42cd9327f712b059b20cd78a59306de94448f0893d563cd9a8568`
- **Release Signer DN**: `CN=Fengqing Studio, OU=fq-labs, O=Fengqing Studio, L=Shanghai, C=CN`
- **Signer Cert SHA-256**: `6eba19af4872f5af99f38b204d83e472aa73ab0c5589f3e5957788a7b20a69d0`

```bash
shasum -a 256 -c CrowdCounter-v0.2.2-arm64.apk.sha256
```

> **Note**: If upgrading from an earlier debug-signed test build, uninstall the old app once before installing the release-signed APK.

## Build From Source

Binary `.onnx` models and `.apk` files are excluded from Git to keep the repository lightweight.

### Prerequisites
- JDK 17
- Android SDK (`compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`) with `local.properties` pointing to `sdk.dir=/path/to/Android/sdk`
- Gradle 8.x / 9.x
- Python 3.10+ with `ultralytics` and `onnxruntime` (to export models)

### 1. Export ONNX models
```bash
pip install ultralytics onnxruntime
python3 scripts/export_models.py
```
This writes `yolo11n.onnx` and `yolo11s_int8.onnx` into `app/src/main/assets/`.

### 2. Build APK
```bash
bash build-apk.sh
```
Without a release keystore configured, Gradle automatically falls back to debug signing so contributors can build out of the box. For official release signing, set `CROWDCOUNTER_KEYSTORE_PROPS` or create `~/.config/crowdcounter/keystore.properties` (never commit signing keys).

---

## 中文简明说明

- **100% 离线、0 联网权限**：系统级禁止任何照片或数据上传，适合街头/商场/农家禽畜等实拍计数。
- **华为 P40 (`arm64-v8a`) 实测**：虹桥机场夜景 200 辆出租车队列照片，`标准 → 2×2 → 4×4 超密` 检出从 **23 → 36 → 87 辆**。
- **隐私友好**：核对与实时预览全程清晰无模糊；仅导出存相册时按开关施加紧凑头部椭圆模糊。
- **下载安装**：前往 [Releases](https://github.com/fq-labs/crowdcounter-android/releases/latest) 下载 `CrowdCounter-v0.2.2-arm64.apk`（约 27 MB）。若手机上之前装过 debug 测试版，首次安装正式签名版前请先卸载旧版一次。
- **本地推送发布（维护者）**：切换到 `fq-labs` 账号后执行 `bash publish-release.sh`。

## License

[MIT](./LICENSE) — Copyright (c) 2026 Fengqing Studio (`fq-labs`).
