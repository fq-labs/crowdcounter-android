package com.airdix.crowdcounter.ml

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 切片密度模式：标准 (1×1) / 2×2 高密 / 4×4 超密（专治虹桥机场远景车龙与百人大合影）。
 */
enum class SliceMode(val gridN: Int, val label: String) {
    STANDARD(1, "标准"),
    DENSE_2X2(2, "2×2 高密"),
    ULTRA_4X4(4, "4×4 超密"),
}

/**
 * 支持的 8 组计数目标（均直接复用内置 COCO 80 类权重，0 额外模型体积）。
 */
enum class CountTarget(
    val label: String,
    val unit: String,
    val classIds: Set<Int>,
    val defaultBlur: Boolean,
) {
    PERSON("人", "人", setOf(0), true),
    POULTRY("鸡鸭禽鸟", "只", setOf(14), false),
    PETS("猫狗", "只", setOf(15, 16), false),
    LIVESTOCK("牛羊马", "头", setOf(17, 18, 19), false),
    VEHICLES("车辆", "辆", setOf(1, 2, 3, 5, 7, 8), false),
    CONTAINERS("瓶杯碗", "个", setOf(39, 40, 41, 45), false),
    FRUITS("水果", "个", setOf(46, 47, 49), false),
    ALL_OBJECTS("全部物体", "个", (0..79).toSet(), false),
}

/**
 * 检测目标框。sourceTile=0 表示全图推理，1..4 表示 2×2 切片，用于跨切片重复抑制。
 */
data class PersonBox(
    val id: Int,
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val score: Float,
    val classId: Int = 0,
    val sourceTile: Int = 0,
)

data class ManualPoint(
    val id: Int,
    val x: Float,
    val y: Float,
)

data class LetterboxMeta(
    val scale: Float,
    val padX: Int,
    val padY: Int,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val regionW: Float = 0f,
    val regionH: Float = 0f,
)

data class TileRegion(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
)

/**
 * 纯 Kotlin YOLO11 输出解码与去重工具（零 Android 依赖，便于 JVM 单测）。
 */
object YoloPostProcessor {
    const val INPUT_SIZE = 640
    const val NUM_ANCHORS = 8400
    const val DEFAULT_IOU_THRESH = 0.50f
    const val SLICE_MERGE_IOU_THRESH = 0.48f
    const val CROSS_TILE_IOMIN_THRESH = 0.78f

    /**
     * 生成 n×n 均匀重叠切片坐标，专用于远景大合影 / 机场车龙 / 鸡鸭群防漏检。
     */
    fun buildDenseTiles(
        width: Int,
        height: Int,
        gridN: Int = 2,
        overlap: Float = 0.20f,
    ): List<TileRegion> {
        if (gridN <= 1) return emptyList()
        val tileW = max(1, (width / (gridN - (gridN - 1) * overlap)).toInt())
        val tileH = max(1, (height / (gridN - (gridN - 1) * overlap)).toInt())
        val xs = (0 until gridN).map { i -> ((i.toFloat() * (width - tileW)) / (gridN - 1)).toInt() }
        val ys = (0 until gridN).map { i -> ((i.toFloat() * (height - tileH)) / (gridN - 1)).toInt() }
        val tiles = ArrayList<TileRegion>(gridN * gridN)
        for (ty in ys) {
            for (tx in xs) {
                tiles.add(TileRegion(tx, ty, min(tileW, width - tx), min(tileH, height - ty)))
            }
        }
        return tiles
    }

    /**
     * 解析 YOLO11 `[1, 84, 8400]` 展平张量中属于目标类别集合的最高置信度候选框。
     */
    fun decodeBoxes(
        output: FloatArray,
        numBoxes: Int,
        meta: LetterboxMeta,
        target: CountTarget,
        confFloor: Float,
        sourceTile: Int = 0,
        nextIdProvider: () -> Int,
    ): List<PersonBox> {
        val cxRow = 0
        val cyRow = numBoxes
        val wRow = numBoxes * 2
        val hRow = numBoxes * 3
        val classList = target.classIds.toIntArray()

        val maxX = meta.offsetX + meta.regionW
        val maxY = meta.offsetY + meta.regionH
        val boxes = ArrayList<PersonBox>(32)

        for (i in 0 until numBoxes) {
            var bestScore = -1f
            var bestClass = -1
            for (cls in classList) {
                val score = output[(4 + cls) * numBoxes + i]
                if (score > bestScore) {
                    bestScore = score
                    bestClass = cls
                }
            }
            if (bestScore < confFloor || bestClass < 0) continue

            val cx = output[cxRow + i]
            val cy = output[cyRow + i]
            val bw = output[wRow + i]
            val bh = output[hRow + i]

            val lx1 = (cx - bw * 0.5f - meta.padX) / meta.scale
            val ly1 = (cy - bh * 0.5f - meta.padY) / meta.scale
            val lx2 = (cx + bw * 0.5f - meta.padX) / meta.scale
            val ly2 = (cy + bh * 0.5f - meta.padY) / meta.scale

            val x1 = (meta.offsetX + lx1).coerceIn(meta.offsetX, maxX)
            val y1 = (meta.offsetY + ly1).coerceIn(meta.offsetY, maxY)
            val x2 = (meta.offsetX + lx2).coerceIn(meta.offsetX, maxX)
            val y2 = (meta.offsetY + ly2).coerceIn(meta.offsetY, maxY)
            if (x2 - x1 < 4f || y2 - y1 < 4f) continue

            boxes.add(
                PersonBox(
                    id = nextIdProvider(),
                    x1 = x1,
                    y1 = y1,
                    x2 = x2,
                    y2 = y2,
                    score = bestScore,
                    classId = bestClass,
                    sourceTile = sourceTile,
                ),
            )
        }
        return boxes
    }

    /** 兼容旧单测/调用的 person 快捷解码函数。 */
    fun decodePersonBoxes(
        output: FloatArray,
        numBoxes: Int,
        meta: LetterboxMeta,
        confFloor: Float,
        sourceTile: Int = 0,
        nextIdProvider: () -> Int,
    ): List<PersonBox> = decodeBoxes(
        output = output,
        numBoxes = numBoxes,
        meta = meta,
        target = CountTarget.PERSON,
        confFloor = confFloor,
        sourceTile = sourceTile,
        nextIdProvider = nextIdProvider,
    )

    fun iou(a: PersonBox, b: PersonBox): Float {
        val ix1 = max(a.x1, b.x1)
        val iy1 = max(a.y1, b.y1)
        val ix2 = min(a.x2, b.x2)
        val iy2 = min(a.y2, b.y2)
        val inter = max(0f, ix2 - ix1) * max(0f, iy2 - iy1)
        if (inter <= 0f) return 0f
        val areaA = max(1f, (a.x2 - a.x1) * (a.y2 - a.y1))
        val areaB = max(1f, (b.x2 - b.x1) * (b.y2 - b.y1))
        return inter / (areaA + areaB - inter)
    }

    fun ioMin(a: PersonBox, b: PersonBox): Float {
        val ix1 = max(a.x1, b.x1)
        val iy1 = max(a.y1, b.y1)
        val ix2 = min(a.x2, b.x2)
        val iy2 = min(a.y2, b.y2)
        val inter = max(0f, ix2 - ix1) * max(0f, iy2 - iy1)
        if (inter <= 0f) return 0f
        val areaA = max(1f, (a.x2 - a.x1) * (a.y2 - a.y1))
        val areaB = max(1f, (b.x2 - b.x1) * (b.y2 - b.y1))
        return inter / min(areaA, areaB)
    }

    /**
     * 非极大值抑制：
     * - NOTE: 标准模式 (`enableCrossTileIoMin = false`) 仅用纯 IoU 去重，彻底修复 v0.1.0 误杀后排半遮挡行人的 Bug。
     * - 切片合并模式 (`enableCrossTileIoMin = true`) 仅在两个框来自不同切片且水平中心几乎重合时才用 IoMin 抑制半身重复框。
     */
    fun nms(
        boxes: List<PersonBox>,
        enableCrossTileIoMin: Boolean = false,
        iouThresh: Float = DEFAULT_IOU_THRESH,
        ioMinThresh: Float = CROSS_TILE_IOMIN_THRESH,
    ): List<PersonBox> {
        val sorted = boxes.sortedByDescending { it.score }
        val kept = ArrayList<PersonBox>(sorted.size)
        for (candidate in sorted) {
            var suppressed = false
            for (k in kept) {
                if (iou(candidate, k) > iouThresh) {
                    suppressed = true
                    break
                }
                if (enableCrossTileIoMin && candidate.sourceTile != k.sourceTile) {
                    val cxA = (candidate.x1 + candidate.x2) * 0.5f
                    val cxB = (k.x1 + k.x2) * 0.5f
                    val minW = min(max(1f, candidate.x2 - candidate.x1), max(1f, k.x2 - k.x1))
                    if (ioMin(candidate, k) > ioMinThresh && abs(cxA - cxB) < 0.25f * minW) {
                        suppressed = true
                        break
                    }
                }
            }
            if (!suppressed) kept.add(candidate)
        }
        return kept
    }
}
