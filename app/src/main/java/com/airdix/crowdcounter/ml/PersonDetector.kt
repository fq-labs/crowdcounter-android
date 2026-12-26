package com.airdix.crowdcounter.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import java.io.File
import java.nio.FloatBuffer
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 纯本地离线双模型检测器（零联网、支持 COCO 80 类计数）：
 * - 拍照模式默认使用 `yolo11s.onnx`（召回率更高，减少漏检）
 * - 实时模式默认使用 `yolo11n.onnx`（速度更快，保证流畅 FPS）
 */
class PersonDetector(private val context: Context) : AutoCloseable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val idCounter = AtomicInteger(1)

    private var photoSession: OrtSession? = null
    private var photoInputName: String = "images"
    private var liveSession: OrtSession? = null
    private var liveInputName: String = "images"

    private val letterboxBitmap = Bitmap.createBitmap(
        YoloPostProcessor.INPUT_SIZE,
        YoloPostProcessor.INPUT_SIZE,
        Bitmap.Config.ARGB_8888,
    )
    private val letterboxCanvas = Canvas(letterboxBitmap)
    private val pixelBuffer = IntArray(YoloPostProcessor.INPUT_SIZE * YoloPostProcessor.INPUT_SIZE)
    private val floatInput = FloatArray(3 * YoloPostProcessor.INPUT_SIZE * YoloPostProcessor.INPUT_SIZE)

    private fun copyAssetToInternalFile(assetName: String): File {
        val target = File(context.filesDir, assetName)
        if (target.exists() && target.length() > 1_000_000L) {
            return target
        }
        context.assets.open(assetName).use { input ->
            target.outputStream().use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }
        return target
    }

    private fun createSession(assetName: String): Pair<OrtSession, String> {
        val modelFile = copyAssetToInternalFile(assetName)
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val session = env.createSession(modelFile.absolutePath, opts)
        return session to session.inputNames.iterator().next()
    }

    private fun ensureSession(useHighAccuracyModel: Boolean): Pair<OrtSession, String> {
        return if (useHighAccuracyModel) {
            val s = photoSession
            if (s != null) {
                s to photoInputName
            } else {
                // 清理旧版 FP32 缓存文件，避免占用手机存储
                val legacy = File(context.filesDir, "yolo11s.onnx")
                if (legacy.exists()) legacy.delete()
                createSession("yolo11s_int8.onnx").also {
                    photoSession = it.first
                    photoInputName = it.second
                }
            }
        } else {
            val s = liveSession
            if (s != null) {
                s to liveInputName
            } else {
                createSession("yolo11n.onnx").also {
                    liveSession = it.first
                    liveInputName = it.second
                }
            }
        }
    }

    /** 预加载高精度拍照模型，减少首次拍照等待。 */
    @Synchronized
    fun warmupPhotoModel() {
        ensureSession(useHighAccuracyModel = true)
    }

    private fun preprocessRegion(bitmap: Bitmap, srcRect: Rect): LetterboxMeta {
        val inputSize = YoloPostProcessor.INPUT_SIZE
        val sw = max(1, srcRect.width())
        val sh = max(1, srcRect.height())
        val scale = min(inputSize.toFloat() / sw, inputSize.toFloat() / sh)
        val nw = max(1, (sw * scale).roundToInt())
        val nh = max(1, (sh * scale).roundToInt())
        val padX = (inputSize - nw) / 2
        val padY = (inputSize - nh) / 2

        letterboxCanvas.drawColor(Color.rgb(114, 114, 114))
        val dstRect = RectF(
            padX.toFloat(),
            padY.toFloat(),
            (padX + nw).toFloat(),
            (padY + nh).toFloat(),
        )
        letterboxCanvas.drawBitmap(bitmap, srcRect, dstRect, null)
        letterboxBitmap.getPixels(pixelBuffer, 0, inputSize, 0, 0, inputSize, inputSize)

        val planeSize = inputSize * inputSize
        val inv255 = 1f / 255f
        for (i in 0 until planeSize) {
            val px = pixelBuffer[i]
            floatInput[i] = ((px shr 16) and 0xFF) * inv255
            floatInput[planeSize + i] = ((px shr 8) and 0xFF) * inv255
            floatInput[planeSize * 2 + i] = (px and 0xFF) * inv255
        }

        return LetterboxMeta(
            scale = scale,
            padX = padX,
            padY = padY,
            offsetX = srcRect.left.toFloat(),
            offsetY = srcRect.top.toFloat(),
            regionW = sw.toFloat(),
            regionH = sh.toFloat(),
        )
    }

    private fun runRegion(
        session: OrtSession,
        inputName: String,
        bitmap: Bitmap,
        srcRect: Rect,
        target: CountTarget,
        confFloor: Float,
        sourceTile: Int,
    ): List<PersonBox> {
        val meta = preprocessRegion(bitmap, srcRect)
        val inputSize = YoloPostProcessor.INPUT_SIZE.toLong()
        val shape = longArrayOf(1, 3, inputSize, inputSize)

        OnnxTensor.createTensor(env, FloatBuffer.wrap(floatInput), shape).use { tensor ->
            session.run(Collections.singletonMap(inputName, tensor)).use { result ->
                val outTensor = result[0] as OnnxTensor
                val numBoxes = outTensor.info.shape[2].toInt()
                val rawBuf = outTensor.floatBuffer
                val flat = FloatArray(rawBuf.remaining())
                rawBuf.get(flat)
                return YoloPostProcessor.decodeBoxes(
                    output = flat,
                    numBoxes = numBoxes,
                    meta = meta,
                    target = target,
                    confFloor = confFloor,
                    sourceTile = sourceTile,
                    nextIdProvider = { idCounter.getAndIncrement() },
                )
            }
        }
    }

    @Synchronized
    fun detect(
        bitmap: Bitmap,
        target: CountTarget = CountTarget.PERSON,
        sliceMode: SliceMode = SliceMode.STANDARD,
        useHighAccuracyModel: Boolean = true,
        confFloor: Float = 0.10f,
        onTileProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): List<PersonBox> {
        val (session, inputName) = ensureSession(useHighAccuracyModel)
        val tiles = YoloPostProcessor.buildDenseTiles(
            bitmap.width,
            bitmap.height,
            gridN = sliceMode.gridN,
            overlap = 0.20f,
        )
        val totalPasses = 1 + tiles.size

        val fullRect = Rect(0, 0, bitmap.width, bitmap.height)
        val fullRaw = runRegion(session, inputName, bitmap, fullRect, target, confFloor, sourceTile = 0)
        // 单片内只跑纯 IoU 去重，避免误杀前后遮挡目标
        val fullClean = YoloPostProcessor.nms(
            fullRaw,
            enableCrossTileIoMin = false,
            iouThresh = YoloPostProcessor.DEFAULT_IOU_THRESH,
        )
        onTileProgress?.invoke(1, totalPasses)

        if (tiles.isEmpty()) {
            return fullClean
        }

        val merged = ArrayList<PersonBox>(fullClean)
        tiles.forEachIndexed { idx, tile ->
            val rect = Rect(tile.x, tile.y, tile.x + tile.w, tile.y + tile.h)
            val tileRaw = runRegion(session, inputName, bitmap, rect, target, confFloor, sourceTile = idx + 1)
            val tileClean = YoloPostProcessor.nms(
                tileRaw,
                enableCrossTileIoMin = false,
                iouThresh = YoloPostProcessor.DEFAULT_IOU_THRESH,
            )
            merged.addAll(tileClean)
            onTileProgress?.invoke(idx + 2, totalPasses)
        }

        // 跨切片合并时仅针对不同 sourceTile 且水平中心对齐的半身重复框做 IoMin 抑制
        return YoloPostProcessor.nms(
            merged,
            enableCrossTileIoMin = true,
            iouThresh = YoloPostProcessor.SLICE_MERGE_IOU_THRESH,
            ioMinThresh = YoloPostProcessor.CROSS_TILE_IOMIN_THRESH,
        )
    }

    override fun close() {
        photoSession?.close()
        liveSession?.close()
        photoSession = null
        liveSession = null
        letterboxBitmap.recycle()
    }
}
