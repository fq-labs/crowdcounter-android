package com.airdix.crowdcounter.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.airdix.crowdcounter.ml.ManualPoint
import com.airdix.crowdcounter.ml.PersonBox
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 交互式照片计数视图：支持双指缩放（1x–4x）、拖动浏览与单击补点(+1)/删点(-1)。
 */
class PhotoCountView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var onImageTap: ((imgX: Float, imgY: Float, hitRadiusImg: Float) -> Unit)? = null

    private var sourceBitmap: Bitmap? = null
    private var boxes: List<PersonBox> = emptyList()
    private var manualPoints: List<ManualPoint> = emptyList()
    private var blurHeads: Boolean = true
    private var markerStyle: String = "dot"

    private val drawMatrix = Matrix()
    private val inverseMatrix = Matrix()
    private val bgPaint = Paint().apply { color = Color.parseColor("#111311") }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private var baseScale = 1f
    private var userScale = 1f
    private var panX = 0f
    private var panY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isScaling = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                isScaling = true
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val nextScale = (userScale * detector.scaleFactor).coerceIn(1f, 4f)
                val factor = nextScale / userScale
                userScale = nextScale
                panX = detector.focusX - (detector.focusX - panX) * factor
                panY = detector.focusY - (detector.focusY - panY) * factor
                constrainPan()
                invalidate()
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isScaling = false
            }
        },
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val bmp = sourceBitmap ?: return false
                updateMatrix()
                if (!drawMatrix.invert(inverseMatrix)) return false
                val pt = floatArrayOf(e.x, e.y)
                inverseMatrix.mapPoints(pt)
                val imgX = pt[0]
                val imgY = pt[1]
                if (imgX < 0f || imgX > bmp.width || imgY < 0f || imgY > bmp.height) {
                    return false
                }
                val totalScale = max(0.01f, baseScale * userScale)
                val hitPx = max(26f * resources.displayMetrics.density / totalScale, min(bmp.width, bmp.height) * 0.024f)
                onImageTap?.invoke(imgX, imgY, hitPx)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (userScale > 1.2f) {
                    resetZoom()
                } else {
                    userScale = 2.2f
                    constrainPan()
                    invalidate()
                }
                return true
            }
        },
    )

    fun setState(
        bitmap: Bitmap?,
        boxes: List<PersonBox>,
        manualPoints: List<ManualPoint>,
        blurHeads: Boolean,
        markerStyle: String,
    ) {
        val changedImg = bitmap !== sourceBitmap
        sourceBitmap = bitmap
        this.boxes = boxes
        this.manualPoints = manualPoints
        this.blurHeads = blurHeads
        this.markerStyle = markerStyle
        if (changedImg) resetZoom()
        invalidate()
    }

    fun resetZoom() {
        userScale = 1f
        panX = 0f
        panY = 0f
        invalidate()
    }

    private fun computeBaseScale(bmp: Bitmap): Float {
        if (width <= 0 || height <= 0) return 1f
        return min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
    }

    private fun constrainPan() {
        val bmp = sourceBitmap ?: return
        baseScale = computeBaseScale(bmp)
        val totalScale = baseScale * userScale
        val contentW = bmp.width * totalScale
        val contentH = bmp.height * totalScale

        if (contentW <= width) {
            panX = (width - contentW) * 0.5f
        } else {
            panX = panX.coerceIn(width - contentW, 0f)
        }
        if (contentH <= height) {
            panY = (height - contentH) * 0.5f
        } else {
            panY = panY.coerceIn(height - contentH, 0f)
        }
    }

    private fun updateMatrix() {
        val bmp = sourceBitmap ?: return
        baseScale = computeBaseScale(bmp)
        constrainPan()
        val totalScale = baseScale * userScale
        drawMatrix.reset()
        drawMatrix.postScale(totalScale, totalScale)
        drawMatrix.postTranslate(panX, panY)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        val bmp = sourceBitmap ?: return
        updateMatrix()

        canvas.save()
        canvas.concat(drawMatrix)
        canvas.drawBitmap(bmp, 0f, 0f, bitmapPaint)
        if (blurHeads) {
            CountRenderer.drawHeadBlur(canvas, bmp, boxes, manualPoints)
        }
        CountRenderer.drawMarkers(canvas, boxes, manualPoints, markerStyle, min(bmp.width, bmp.height).toFloat())
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isScaling && userScale > 1.01f && event.pointerCount == 1) {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    if (hypot(dx, dy) > 2f) {
                        panX += dx
                        panY += dy
                        constrainPan()
                        invalidate()
                    }
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                lastTouchX = event.x
                lastTouchY = event.y
            }
        }
        return true
    }
}
