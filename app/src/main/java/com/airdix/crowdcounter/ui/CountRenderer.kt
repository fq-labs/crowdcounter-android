package com.airdix.crowdcounter.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.airdix.crowdcounter.ml.CountTarget
import com.airdix.crowdcounter.ml.ManualPoint
import com.airdix.crowdcounter.ml.PersonBox
import com.airdix.crowdcounter.ml.SliceMode
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 统一的标注绘制、头部椭圆隐私模糊、3:4 账单卡导出与相册写入器。
 */
object CountRenderer {

    private val COLOR_OBSIDIAN = Color.parseColor("#111311")
    private val COLOR_PANEL = Color.parseColor("#1A1E1A")
    private val COLOR_BORDER = Color.parseColor("#333832")
    private val COLOR_LIME = Color.parseColor("#B8F24A")
    private val COLOR_CORAL = Color.parseColor("#FF6B4A")
    private val COLOR_IVORY = Color.parseColor("#F7F5F1")
    private val COLOR_MUTED = Color.parseColor("#9C9A91")

    fun dotCenter(box: PersonBox): Pair<Float, Float> {
        val cx = (box.x1 + box.x2) * 0.5f
        // 人像圆点置于上身/头部位置；动物/物体（如鸡鸭、车辆、水果）居中落点更直观
        val yRatio = if (box.classId == 0) 0.18f else 0.50f
        val cy = box.y1 + (box.y2 - box.y1) * yRatio
        return cx to cy
    }

    /**
     * 通过缩小再放大裁剪到人物头部椭圆区域，实现零 RenderScript 依赖的自然隐私模糊。
     */
    fun drawHeadBlur(
        canvas: Canvas,
        source: Bitmap,
        boxes: List<PersonBox>,
        manualPoints: List<ManualPoint>,
    ) {
        if (boxes.isEmpty() && manualPoints.isEmpty()) return
        val w = source.width
        val h = source.height
        val downScale = (110f / max(w, h)).coerceIn(0.06f, 0.12f)
        val tinyW = max(12, (w * downScale).roundToInt())
        val tinyH = max(12, (h * downScale).roundToInt())
        val tiny = Bitmap.createScaledBitmap(source, tinyW, tinyH, true)

        val clipPath = Path()
        for (box in boxes) {
            val bw = box.x2 - box.x1
            val bh = box.y2 - box.y1
            val cx = (box.x1 + box.x2) * 0.5f
            // 收紧头部椭圆范围，防止密集人群导出时相邻模糊块糊成一大片
            val cy = box.y1 + bh * 0.12f
            val rx = max(6f, bw * 0.22f)
            val ry = max(6f, bh * 0.11f)
            clipPath.addOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), Path.Direction.CW)
        }
        val manualR = max(10f, min(w, h) * 0.018f)
        for (pt in manualPoints) {
            clipPath.addCircle(pt.x, pt.y, manualR, Path.Direction.CW)
        }

        canvas.save()
        canvas.clipPath(clipPath)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(tiny, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
        canvas.restore()
        tiny.recycle()
    }

    fun drawCornerBox(canvas: Canvas, box: PersonBox, paint: Paint) {
        val bw = box.x2 - box.x1
        val bh = box.y2 - box.y1
        val corner = min(28f, max(8f, min(bw, bh) * 0.24f))
        // 左上
        canvas.drawLine(box.x1, box.y1, box.x1 + corner, box.y1, paint)
        canvas.drawLine(box.x1, box.y1, box.x1, box.y1 + corner, paint)
        // 右上
        canvas.drawLine(box.x2, box.y1, box.x2 - corner, box.y1, paint)
        canvas.drawLine(box.x2, box.y1, box.x2, box.y1 + corner, paint)
        // 左下
        canvas.drawLine(box.x1, box.y2, box.x1 + corner, box.y2, paint)
        canvas.drawLine(box.x1, box.y2, box.x1, box.y2 - corner, paint)
        // 右下
        canvas.drawLine(box.x2, box.y2, box.x2 - corner, box.y2, paint)
        canvas.drawLine(box.x2, box.y2, box.x2, box.y2 - corner, paint)
    }

    fun drawMarkers(
        canvas: Canvas,
        boxes: List<PersonBox>,
        manualPoints: List<ManualPoint>,
        markerStyle: String,
        scaleHint: Float,
    ) {
        val dotR = (scaleHint * 0.022f).coerceIn(15f, 28f)
        val textSize = max(13f, dotR * 1.0f)

        val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_OBSIDIAN }
        val dotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_LIME
            style = Paint.Style.STROKE
            strokeWidth = max(2f, dotR * 0.18f)
        }
        val manualFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CORAL }
        val manualStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = max(2f, dotR * 0.18f)
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_LIME
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            this.textSize = textSize
        }
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_LIME
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = max(2.8f, scaleHint * 0.0034f)
        }
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(225, 17, 19, 17)
        }

        val fm = textPaint.fontMetrics
        val baselineShift = -(fm.ascent + fm.descent) * 0.5f
        var idx = 1

        for (box in boxes) {
            if (markerStyle == "box") {
                drawCornerBox(canvas, box, boxPaint)
                val label = "#$idx"
                val tw = textPaint.measureText(label) + 12f
                val th = textSize + 8f
                val tx = max(0f, box.x1)
                val ty = max(0f, box.y1 - th - 2f)
                canvas.drawRoundRect(RectF(tx, ty, tx + tw, ty + th), 5f, 5f, pillPaint)
                textPaint.color = COLOR_LIME
                canvas.drawText(label, tx + tw * 0.5f, ty + th * 0.5f + baselineShift, textPaint)
            } else {
                val (cx, cy) = dotCenter(box)
                canvas.drawCircle(cx, cy, dotR, dotFill)
                canvas.drawCircle(cx, cy, dotR, dotStroke)
                textPaint.color = COLOR_LIME
                canvas.drawText(idx.toString(), cx, cy + baselineShift, textPaint)
            }
            idx++
        }

        textPaint.color = Color.WHITE
        for (pt in manualPoints) {
            canvas.drawCircle(pt.x, pt.y, dotR, manualFill)
            canvas.drawCircle(pt.x, pt.y, dotR, manualStroke)
            canvas.drawText(idx.toString(), pt.x, pt.y + baselineShift, textPaint)
            idx++
        }
    }

    fun renderAnnotatedBitmap(
        source: Bitmap,
        boxes: List<PersonBox>,
        manualPoints: List<ManualPoint>,
        blurHeads: Boolean,
        markerStyle: String,
    ): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        if (blurHeads) {
            drawHeadBlur(canvas, source, boxes, manualPoints)
        }
        drawMarkers(canvas, boxes, manualPoints, markerStyle, min(out.width, out.height).toFloat())
        return out
    }

    fun exportAnnotatedPhoto(
        source: Bitmap,
        boxes: List<PersonBox>,
        manualPoints: List<ManualPoint>,
        target: CountTarget,
        blurHeads: Boolean,
        markerStyle: String,
        placeLabel: String,
    ): Bitmap {
        val effectiveBlur = blurHeads && target == CountTarget.PERSON
        val annotated = renderAnnotatedBitmap(source, boxes, manualPoints, effectiveBlur, markerStyle)
        val barH = max(62, (source.width * 0.072f).roundToInt())
        val out = Bitmap.createBitmap(source.width, source.height + barH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(COLOR_OBSIDIAN)

        val padX = source.width * 0.03f
        val total = boxes.size + manualPoints.size
        val mainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_LIME
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = max(22f, barH * 0.42f)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = max(14f, barH * 0.24f)
        }
        val place = placeLabel.trim().ifEmpty { "现场${target.label}实测" }
        val privacyTip = if (target == CountTarget.PERSON) "不识别人脸" else "纯本地识别"
        canvas.drawText("实测${target.label}: $total ${target.unit}", padX, barH * 0.48f, mainPaint)
        canvas.drawText("$place · 100% 本地离线估算 · $privacyTip", padX, barH * 0.84f, subPaint)
        canvas.drawBitmap(annotated, 0f, barH.toFloat(), null)
        annotated.recycle()
        return out
    }

    fun exportReportCard3x4(
        source: Bitmap,
        boxes: List<PersonBox>,
        manualPoints: List<ManualPoint>,
        removedCount: Int,
        target: CountTarget,
        sliceMode: SliceMode,
        blurHeads: Boolean,
        markerStyle: String,
        placeLabel: String,
    ): Bitmap {
        val w = 1080
        val h = 1440
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(COLOR_OBSIDIAN)

        val effectiveBlur = blurHeads && target == CountTarget.PERSON
        val annotated = renderAnnotatedBitmap(source, boxes, manualPoints, effectiveBlur, markerStyle)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = COLOR_BORDER
        }

        // 顶栏 Logo
        paint.color = COLOR_LIME
        canvas.drawRoundRect(RectF(56f, 52f, 102f, 98f), 10f, 10f, paint)
        paint.color = COLOR_OBSIDIAN
        paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        paint.textSize = 24f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("f_", 79f, 83f, paint)

        paint.textAlign = Paint.Align.LEFT
        paint.color = COLOR_IVORY
        canvas.drawText("CrowdCounter", 118f, 83f, paint)

        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        paint.textAlign = Paint.Align.RIGHT
        paint.color = COLOR_LIME
        paint.textSize = 20f
        canvas.drawText(dateStr, w - 56f, 82f, paint)

        canvas.drawLine(56f, 122f, w - 56f, 122f, stroke)

        paint.textAlign = Paint.Align.LEFT
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 22f
        paint.color = COLOR_LIME
        canvas.drawText("手机本地离线实测 · ${target.label}账单", 56f, 162f, paint)

        val place = placeLabel.trim().ifEmpty { "现场${target.label}实测" }.take(18)
        paint.color = COLOR_IVORY
        paint.textSize = 48f
        canvas.drawText(place, 56f, 224f, paint)

        // 图片区：contain 居中完整展示所有人与标号
        val imgRect = RectF(56f, 276f, w - 56f, 940f)
        paint.color = Color.parseColor("#191C19")
        canvas.drawRoundRect(imgRect, 20f, 20f, paint)
        val scale = min(imgRect.width() / annotated.width, imgRect.height() / annotated.height)
        val dw = annotated.width * scale
        val dh = annotated.height * scale
        val dx = imgRect.left + (imgRect.width() - dw) * 0.5f
        val dy = imgRect.top + (imgRect.height() - dh) * 0.5f
        canvas.save()
        val clip = Path().apply { addRoundRect(imgRect, 20f, 20f, Path.Direction.CW) }
        canvas.clipPath(clip)
        canvas.drawBitmap(annotated, null, RectF(dx, dy, dx + dw, dy + dh), Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
        canvas.drawRoundRect(imgRect, 20f, 20f, stroke)
        annotated.recycle()

        // 2×2 KPI 卡
        val total = boxes.size + manualPoints.size
        val netAdj = manualPoints.size - removedCount
        val adjStr = if (netAdj == 0) "0" else if (netAdj > 0) "+$netAdj" else "$netAdj"
        val items = listOf(
            Triple("实测总数（${target.unit}）", total.toString(), COLOR_LIME),
            Triple("AI 自动检出", boxes.size.toString(), COLOR_IVORY),
            Triple("手动修正", adjStr, COLOR_CORAL),
            Triple("检测模式", sliceMode.label, COLOR_IVORY),
        )
        val cardW = (w - 112f - 22f) * 0.5f
        val cardH = 152f
        val y0 = 976f
        for (i in items.indices) {
            val col = i % 2
            val row = i / 2
            val cx = 56f + col * (cardW + 22f)
            val cy = y0 + row * (cardH + 22f)
            val rect = RectF(cx, cy, cx + cardW, cy + cardH)
            paint.color = COLOR_PANEL
            canvas.drawRoundRect(rect, 16f, 16f, paint)
            canvas.drawRoundRect(rect, 16f, 16f, stroke)

            paint.color = COLOR_MUTED
            paint.typeface = Typeface.DEFAULT
            paint.textSize = 20f
            canvas.drawText(items[i].first, cx + 28f, cy + 44f, paint)

            paint.color = items[i].third
            paint.typeface = Typeface.create(if (i == 3) Typeface.DEFAULT else Typeface.MONOSPACE, Typeface.BOLD)
            paint.textSize = if (i == 3) 34f else 62f
            canvas.drawText(items[i].second, cx + 28f, cy + 114f, paint)
        }

        val footNote = if (effectiveBlur) {
            "头部已模糊 · 0 联网权限 · YOLO11s-INT8 离线估算 · 不识别人脸"
        } else {
            "目标：${target.label} · 0 联网权限 · YOLO11s-INT8 纯本地离线估算"
        }
        paint.color = COLOR_MUTED
        paint.typeface = Typeface.DEFAULT
        paint.textSize = 20f
        canvas.drawText(footNote, 56f, 1372f, paint)
        return out
    }

    /**
     * 通过 MediaStore 将 PNG 写入系统相册 Pictures/CrowdCounter/（Android 10+ 免存储权限）。
     */
    fun saveBitmapToGallery(context: Context, bitmap: Bitmap, prefix: String): String {
        val fileName = "${prefix}_${System.currentTimeMillis()}.png"
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CrowdCounter")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法创建相册文件")
        try {
            resolver.openOutputStream(uri)?.use { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    throw IOException("PNG 编码失败")
                }
            } ?: throw IOException("无法打开相册输出流")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            return fileName
        } catch (ex: Exception) {
            resolver.delete(uri, null, null)
            throw ex
        }
    }
}
