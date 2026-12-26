package com.airdix.crowdcounter.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.airdix.crowdcounter.ml.PersonBox
import kotlin.math.max
import kotlin.math.min

/**
 * 实时摄像头叠加层：在 PreviewView (FIT_CENTER) 之上绘制角标追踪框与轻量隐私遮罩。
 */
class LiveOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var boxes: List<PersonBox> = emptyList()
    private var frameW: Int = 1
    private var frameH: Int = 1
    private var blurHeads: Boolean = true
    private var mirrorX: Boolean = false

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B8F24A")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 6f
    }
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 26, 30, 26)
        style = Paint.Style.FILL
    }
    private val maskBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(140, 184, 242, 74)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    fun updateDetections(
        boxes: List<PersonBox>,
        frameW: Int,
        frameH: Int,
        blurHeads: Boolean,
        mirrorX: Boolean,
    ) {
        this.boxes = boxes
        this.frameW = max(1, frameW)
        this.frameH = max(1, frameH)
        this.blurHeads = blurHeads
        this.mirrorX = mirrorX
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (boxes.isEmpty() || width <= 0 || height <= 0) return

        // 与 PreviewView.ScaleType.FIT_CENTER 严格对齐的映射坐标
        val scale = min(width.toFloat() / frameW, height.toFloat() / frameH)
        val drawW = frameW * scale
        val drawH = frameH * scale
        val offsetX = (width - drawW) * 0.5f
        val offsetY = (height - drawH) * 0.5f

        for (box in boxes) {
            val rawX1 = if (mirrorX) frameW - box.x2 else box.x1
            val rawX2 = if (mirrorX) frameW - box.x1 else box.x2
            val mapped = PersonBox(
                id = box.id,
                x1 = offsetX + rawX1 * scale,
                y1 = offsetY + box.y1 * scale,
                x2 = offsetX + rawX2 * scale,
                y2 = offsetY + box.y2 * scale,
                score = box.score,
            )
            if (blurHeads) {
                val bw = mapped.x2 - mapped.x1
                val bh = mapped.y2 - mapped.y1
                val cx = (mapped.x1 + mapped.x2) * 0.5f
                val cy = mapped.y1 + bh * 0.14f
                val rx = max(10f, bw * 0.30f)
                val ry = max(10f, bh * 0.15f)
                val oval = RectF(cx - rx, cy - ry, cx + rx, cy + ry)
                canvas.drawOval(oval, maskPaint)
                canvas.drawOval(oval, maskBorder)
            }
            CountRenderer.drawCornerBox(canvas, mapped, boxPaint)
        }
    }
}
