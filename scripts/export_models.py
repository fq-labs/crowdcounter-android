#!/usr/bin/env python3
"""
导出 CrowdCounter Android 所需的两套本地 ONNX 模型：
1. yolo11n.onnx（FP32，用于实时摄像头高帧率检测）
2. yolo11s_int8.onnx（动态 QUInt8 量化，用于拍照/选图高召回率检测）

Export the two offline ONNX models bundled in CrowdCounter Android:
1. yolo11n.onnx (FP32, fast live-camera detection)
2. yolo11s_int8.onnx (dynamic QUInt8 quantized, high-recall photo counting)

依赖 / Requirements:
    pip install ultralytics onnxruntime
"""

from __future__ import annotations

import logging
import shutil
from pathlib import Path

logger = logging.getLogger(__name__)

PROJECT_ROOT = Path(__file__).resolve().parent.parent
ASSETS_DIR = PROJECT_ROOT / "app" / "src" / "main" / "assets"
WORK_DIR = PROJECT_ROOT / "build" / "model-export"


def export_fp32_onnx(model_name: str, img_size: int = 640) -> Path:
    """
    使用 ultralytics 将指定 YOLO11 权重导出为 ONNX（FP32）
    """
    from ultralytics import YOLO  # 延迟导入，避免无依赖环境下导入失败

    WORK_DIR.mkdir(parents=True, exist_ok=True)
    logger.info("Loading %s ...", model_name)
    model = YOLO(model_name)
    exported = model.export(format="onnx", imgsz=img_size, simplify=True)
    exported_path = Path(exported).resolve()
    target = WORK_DIR / f"{Path(model_name).stem}.onnx"
    if exported_path != target:
        shutil.move(str(exported_path), str(target))
    logger.info("Exported FP32 model to %s (%.2f MB)", target, target.stat().st_size / 1024 / 1024)
    return target


def quantize_dynamic_uint8(src_onnx: Path, dst_onnx: Path) -> Path:
    """
    对 ONNX 模型执行动态 QUInt8 权重量化以大幅压缩 APK 体积
    """
    from onnxruntime.quantization import QuantType, quantize_dynamic

    dst_onnx.parent.mkdir(parents=True, exist_ok=True)
    logger.info("Quantizing %s -> %s (QUInt8) ...", src_onnx.name, dst_onnx.name)
    quantize_dynamic(
        model_input=str(src_onnx),
        model_output=str(dst_onnx),
        weight_type=QuantType.QUInt8,
    )
    logger.info("Quantized model size: %.2f MB", dst_onnx.stat().st_size / 1024 / 1024)
    return dst_onnx


def main() -> None:
    """
    执行完整导出流程并将产物复制到 app/src/main/assets/
    """
    logging.basicConfig(level=logging.INFO, format="[%(levelname)s] %(message)s")
    ASSETS_DIR.mkdir(parents=True, exist_ok=True)

    yolo11n_onnx = export_fp32_onnx("yolo11n.pt", img_size=640)
    shutil.copy2(yolo11n_onnx, ASSETS_DIR / "yolo11n.onnx")

    yolo11s_onnx = export_fp32_onnx("yolo11s.pt", img_size=640)
    quantize_dynamic_uint8(yolo11s_onnx, ASSETS_DIR / "yolo11s_int8.onnx")

    logger.info("Done. Assets ready in %s", ASSETS_DIR)


if __name__ == "__main__":
    main()
