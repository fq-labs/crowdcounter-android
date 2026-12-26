package com.airdix.crowdcounter

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.airdix.crowdcounter.ml.CountTarget
import com.airdix.crowdcounter.ml.ManualPoint
import com.airdix.crowdcounter.ml.PersonBox
import com.airdix.crowdcounter.ml.PersonDetector
import com.airdix.crowdcounter.ml.SliceMode
import com.airdix.crowdcounter.ui.CountRenderer
import com.airdix.crowdcounter.ui.LiveOverlayView
import com.airdix.crowdcounter.ui.PhotoCountView
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 华为 P40 纯本地离线人数统计主界面（0 联网权限）。
 * 默认极简首屏：仅保留拍照/实时切换、设置按钮、拍照/选图、单行人数结果条、交互画布与保存按钮。
 */
class MainActivity : AppCompatActivity() {

    private sealed class UndoAction {
        data class AddManual(val id: Int) : UndoAction()
        data class DelManual(val point: ManualPoint) : UndoAction()
        data class DelAi(val id: Int) : UndoAction()
    }

    private val inferenceExecutor = Executors.newSingleThreadExecutor()
    private val liveBusy = AtomicBoolean(false)
    private val manualIdGen = AtomicInteger(1)

    @Volatile
    private var detector: PersonDetector? = null
    @Volatile
    private var latestLiveFrame: Bitmap? = null

    private var activePhotoBitmap: Bitmap? = null
    private var rawAiBoxes: List<PersonBox> = emptyList()
    private val removedAiIds = HashSet<Int>()
    private val manualPoints = ArrayList<ManualPoint>()
    private val undoStack = ArrayList<UndoAction>()

    private var isLiveTab = false
    private var settingsOpen = false
    private var currentTarget = CountTarget.PERSON
    private var sliceMode = SliceMode.STANDARD
    private var markerStyle = "dot"
    private var blurHeads = true
    private var confThreshold = 0.25f
    private var lastInferMs = 0L
    private var useBackCamera = true
    private var livePeak = 0
    private var captureUri: Uri? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private val targetChipViews = LinkedHashMap<CountTarget, TextView>()

    // UI references
    private lateinit var tabPhoto: TextView
    private lateinit var tabLive: TextView
    private lateinit var btnSettings: TextView
    private lateinit var settingsDrawer: LinearLayout
    private lateinit var targetChipsRow: LinearLayout
    private lateinit var btnModeStd: TextView
    private lateinit var btnModeSlice: TextView
    private lateinit var btnModeUltra: TextView
    private lateinit var btnStyleDot: TextView
    private lateinit var btnStyleBox: TextView
    private lateinit var seekConf: SeekBar
    private lateinit var tvConfValue: TextView
    private lateinit var switchBlur: SwitchCompat
    private lateinit var btnResetAi: TextView
    private lateinit var etPlace: EditText

    private lateinit var photoPanel: LinearLayout
    private lateinit var btnTakePhoto: TextView
    private lateinit var btnPickPhoto: TextView
    private lateinit var tvTotalCount: TextView
    private lateinit var tvTotalUnit: TextView
    private lateinit var tvResultMeta: TextView
    private lateinit var btnUndo: TextView
    private lateinit var photoCountView: PhotoCountView
    private lateinit var tvPhotoEmpty: TextView
    private lateinit var photoProgress: ProgressBar
    private lateinit var tvTapHint: TextView
    private lateinit var btnSaveAnnotated: TextView
    private lateinit var btnSaveCard: TextView

    private lateinit var livePanel: LinearLayout
    private lateinit var btnFlipCamera: TextView
    private lateinit var btnFreeze: TextView
    private lateinit var tvLiveCount: TextView
    private lateinit var tvLiveUnit: TextView
    private lateinit var tvLiveMeta: TextView
    private lateinit var previewView: PreviewView
    private lateinit var liveOverlayView: LiveOverlayView

    private val cameraPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            if (isLiveTab) startCameraAnalysis() else launchSystemCamera()
        } else {
            toast("需要相机权限才能拍照或实时数人")
        }
    }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        val uri = captureUri
        if (success && uri != null) {
            loadPhotoFromUri(uri)
        }
    }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            loadPhotoFromUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bindViews()
        bindEvents()
        previewView.scaleType = PreviewView.ScaleType.FIT_CENTER
        preloadDetectorAsync()
        refreshPhotoUi()
    }

    private fun bindViews() {
        tabPhoto = findViewById(R.id.tabPhoto)
        tabLive = findViewById(R.id.tabLive)
        btnSettings = findViewById(R.id.btnSettings)
        settingsDrawer = findViewById(R.id.settingsDrawer)
        targetChipsRow = findViewById(R.id.targetChipsRow)
        btnModeStd = findViewById(R.id.btnModeStd)
        btnModeSlice = findViewById(R.id.btnModeSlice)
        btnModeUltra = findViewById(R.id.btnModeUltra)
        btnStyleDot = findViewById(R.id.btnStyleDot)
        btnStyleBox = findViewById(R.id.btnStyleBox)
        seekConf = findViewById(R.id.seekConf)
        tvConfValue = findViewById(R.id.tvConfValue)
        switchBlur = findViewById(R.id.switchBlur)
        btnResetAi = findViewById(R.id.btnResetAi)
        etPlace = findViewById(R.id.etPlace)

        photoPanel = findViewById(R.id.photoPanel)
        btnTakePhoto = findViewById(R.id.btnTakePhoto)
        btnPickPhoto = findViewById(R.id.btnPickPhoto)
        tvTotalCount = findViewById(R.id.tvTotalCount)
        tvTotalUnit = findViewById(R.id.tvTotalUnit)
        tvResultMeta = findViewById(R.id.tvResultMeta)
        btnUndo = findViewById(R.id.btnUndo)
        photoCountView = findViewById(R.id.photoCountView)
        tvPhotoEmpty = findViewById(R.id.tvPhotoEmpty)
        photoProgress = findViewById(R.id.photoProgress)
        tvTapHint = findViewById(R.id.tvTapHint)
        btnSaveAnnotated = findViewById(R.id.btnSaveAnnotated)
        btnSaveCard = findViewById(R.id.btnSaveCard)

        livePanel = findViewById(R.id.livePanel)
        btnFlipCamera = findViewById(R.id.btnFlipCamera)
        btnFreeze = findViewById(R.id.btnFreeze)
        tvLiveCount = findViewById(R.id.tvLiveCount)
        tvLiveUnit = findViewById(R.id.tvLiveUnit)
        tvLiveMeta = findViewById(R.id.tvLiveMeta)
        previewView = findViewById(R.id.previewView)
        liveOverlayView = findViewById(R.id.liveOverlayView)

        buildTargetChips()
    }

    private fun buildTargetChips() {
        val density = resources.displayMetrics.density
        val padH = (12 * density).roundToInt()
        val gap = (6 * density).roundToInt()
        targetChipsRow.removeAllViews()
        targetChipViews.clear()

        for (target in CountTarget.entries) {
            val chip = TextView(this).apply {
                text = target.label
                textSize = 12.5f
                paint.isFakeBoldText = true
                gravity = android.view.Gravity.CENTER
                setPadding(padH, 0, padH, 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                ).apply { marginEnd = gap }
                setOnClickListener { selectTarget(target) }
            }
            targetChipViews[target] = chip
            targetChipsRow.addView(chip)
        }
        updateTargetChipsStyle()
    }

    private fun updateTargetChipsStyle() {
        for ((target, view) in targetChipViews) {
            val active = target == currentTarget
            view.setBackgroundResource(if (active) R.drawable.bg_dark_round else R.drawable.bg_card_light)
            view.setTextColor(
                ContextCompat.getColor(this, if (active) R.color.accent_lime else R.color.ink_muted),
            )
        }
        tvTotalUnit.text = " ${currentTarget.unit}"
        tvLiveUnit.text = " ${currentTarget.unit}"
        btnTakePhoto.text = if (currentTarget == CountTarget.PERSON) "拍照数人" else "拍照数${currentTarget.label}"
    }

    private fun selectTarget(target: CountTarget) {
        if (currentTarget == target) return
        currentTarget = target
        blurHeads = target.defaultBlur
        switchBlur.isChecked = blurHeads
        livePeak = 0
        updateTargetChipsStyle()
        activePhotoBitmap?.let { runPhotoInference(it) } ?: refreshPhotoUi()
    }

    private fun bindEvents() {
        tabPhoto.setOnClickListener { switchTab(false) }
        tabLive.setOnClickListener { switchTab(true) }

        btnSettings.setOnClickListener {
            settingsOpen = !settingsOpen
            settingsDrawer.visibility = if (settingsOpen) View.VISIBLE else View.GONE
            btnSettings.text = if (settingsOpen) "收起" else "设置"
            btnSettings.setBackgroundResource(if (settingsOpen) R.drawable.bg_dark_round else R.drawable.bg_card_light)
            btnSettings.setTextColor(
                ContextCompat.getColor(this, if (settingsOpen) R.color.accent_lime else R.color.ink_obsidian),
            )
        }

        btnModeStd.setOnClickListener { selectSliceMode(SliceMode.STANDARD) }
        btnModeSlice.setOnClickListener { selectSliceMode(SliceMode.DENSE_2X2) }
        btnModeUltra.setOnClickListener { selectSliceMode(SliceMode.ULTRA_4X4) }

        btnStyleDot.setOnClickListener {
            markerStyle = "dot"
            styleTogglePair(btnStyleDot, btnStyleBox, true)
            refreshPhotoUi()
        }
        btnStyleBox.setOnClickListener {
            markerStyle = "box"
            styleTogglePair(btnStyleDot, btnStyleBox, false)
            refreshPhotoUi()
        }

        seekConf.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                confThreshold = 0.10f + progress * 0.01f
                tvConfValue.text = String.format(Locale.US, "%.2f", confThreshold)
                if (!isLiveTab) refreshPhotoUi()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        switchBlur.setOnCheckedChangeListener { _, isChecked ->
            blurHeads = isChecked
            refreshPhotoUi()
        }

        btnResetAi.setOnClickListener {
            removedAiIds.clear()
            manualPoints.clear()
            undoStack.clear()
            refreshPhotoUi()
        }

        btnTakePhoto.setOnClickListener {
            if (hasCameraPermission()) launchSystemCamera()
            else cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
        btnPickPhoto.setOnClickListener {
            pickImageLauncher.launch("image/*")
        }

        btnUndo.setOnClickListener { undoLastAction() }
        btnSaveAnnotated.setOnClickListener { saveCurrentOutput(isCard = false) }
        btnSaveCard.setOnClickListener { saveCurrentOutput(isCard = true) }

        photoCountView.onImageTap = { imgX, imgY, hitRadius ->
            handlePhotoTap(imgX, imgY, hitRadius)
        }

        btnFlipCamera.setOnClickListener {
            useBackCamera = !useBackCamera
            livePeak = 0
            if (isLiveTab && hasCameraPermission()) startCameraAnalysis()
        }

        btnFreeze.setOnClickListener {
            val snap = latestLiveFrame ?: run {
                toast("等待摄像头画面就绪...")
                return@setOnClickListener
            }
            val copied = snap.copy(Bitmap.Config.ARGB_8888, false)
            switchTab(false)
            setPhotoAndAnalyze(copied)
        }
    }

    private fun selectSliceMode(mode: SliceMode) {
        sliceMode = mode
        val pairs = listOf(
            btnModeStd to (mode == SliceMode.STANDARD),
            btnModeSlice to (mode == SliceMode.DENSE_2X2),
            btnModeUltra to (mode == SliceMode.ULTRA_4X4),
        )
        for ((view, active) in pairs) {
            view.setBackgroundResource(if (active) R.drawable.bg_dark_round else R.drawable.bg_card_light)
            view.setTextColor(ContextCompat.getColor(this, if (active) R.color.text_ivory else R.color.ink_muted))
        }
        activePhotoBitmap?.let { runPhotoInference(it) }
    }

    private fun styleTogglePair(first: TextView, second: TextView, firstActive: Boolean) {
        first.setBackgroundResource(if (firstActive) R.drawable.bg_dark_round else R.drawable.bg_card_light)
        first.setTextColor(ContextCompat.getColor(this, if (firstActive) R.color.text_ivory else R.color.ink_muted))
        second.setBackgroundResource(if (!firstActive) R.drawable.bg_dark_round else R.drawable.bg_card_light)
        second.setTextColor(ContextCompat.getColor(this, if (!firstActive) R.color.text_ivory else R.color.ink_muted))
    }

    private fun switchTab(toLive: Boolean) {
        isLiveTab = toLive
        photoPanel.visibility = if (toLive) View.GONE else View.VISIBLE
        livePanel.visibility = if (toLive) View.VISIBLE else View.GONE

        tabPhoto.setBackgroundResource(if (!toLive) R.drawable.bg_dark_round else 0)
        tabPhoto.setTextColor(ContextCompat.getColor(this, if (!toLive) R.color.accent_lime else R.color.ink_muted))
        tabLive.setBackgroundResource(if (toLive) R.drawable.bg_dark_round else 0)
        tabLive.setTextColor(ContextCompat.getColor(this, if (toLive) R.color.accent_lime else R.color.ink_muted))

        if (toLive) {
            livePeak = 0
            if (hasCameraPermission()) startCameraAnalysis()
            else cameraPermLauncher.launch(Manifest.permission.CAMERA)
        } else {
            cameraProvider?.unbindAll()
        }
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }

    private fun preloadDetectorAsync() {
        tvResultMeta.text = "初始化离线 YOLO11s..."
        inferenceExecutor.execute {
            try {
                val det = detector ?: PersonDetector(applicationContext).also { detector = it }
                det.warmupPhotoModel()
                runOnUiThread {
                    if (activePhotoBitmap == null) {
                        tvResultMeta.text = "离线 YOLO11s 就绪"
                    }
                }
            } catch (ex: Exception) {
                runOnUiThread {
                    tvResultMeta.text = "模型加载失败"
                    toast("模型初始化失败: ${ex.message}")
                }
            }
        }
    }

    private fun launchSystemCamera() {
        val dir = File(cacheDir, "captures").apply { mkdirs() }
        val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        captureUri = uri
        takePictureLauncher.launch(uri)
    }

    private fun loadPhotoFromUri(uri: Uri) {
        photoProgress.visibility = View.VISIBLE
        inferenceExecutor.execute {
            try {
                // 提升至 2048px 保留远景小人/鸡鸭细节，配合 YOLO11s 提升召回率
                val bmp = decodeUprightScaledBitmap(uri, maxEdge = 2048)
                runOnUiThread {
                    setPhotoAndAnalyze(bmp)
                }
            } catch (ex: Exception) {
                runOnUiThread {
                    photoProgress.visibility = View.GONE
                    toast("读取图片失败: ${ex.message}")
                }
            }
        }
    }

    /**
     * 解码并按 EXIF 方向旋转，保证华为 P40 竖拍照片方向正确且控制内存峰值。
     */
    private fun decodeUprightScaledBitmap(uri: Uri, maxEdge: Int): Bitmap {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
        var sampleSize = 1
        while (max(boundsOpts.outWidth, boundsOpts.outHeight) / sampleSize > maxEdge * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: throw IllegalStateException("无法解码图片")

        val rotation = contentResolver.openInputStream(uri)?.use { input ->
            val exif = ExifInterface(input)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

        val rotated = if (rotation != 0f) {
            val m = Matrix().apply { postRotate(rotation) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val edge = max(rotated.width, rotated.height)
        return if (edge > maxEdge) {
            val scale = maxEdge.toFloat() / edge
            val nw = (rotated.width * scale).roundToInt()
            val nh = (rotated.height * scale).roundToInt()
            Bitmap.createScaledBitmap(rotated, nw, nh, true).also {
                if (it !== rotated) rotated.recycle()
            }
        } else {
            rotated
        }
    }

    private fun setPhotoAndAnalyze(bitmap: Bitmap) {
        activePhotoBitmap = bitmap
        rawAiBoxes = emptyList()
        removedAiIds.clear()
        manualPoints.clear()
        undoStack.clear()
        tvPhotoEmpty.visibility = View.GONE
        photoCountView.visibility = View.VISIBLE
        tvTapHint.visibility = View.VISIBLE
        refreshPhotoUi()
        runPhotoInference(bitmap)
    }

    private fun runPhotoInference(bitmap: Bitmap) {
        photoProgress.visibility = View.VISIBLE
        val target = currentTarget
        val mode = sliceMode
        tvResultMeta.text = if (mode == SliceMode.STANDARD) {
            "识别${target.label}中..."
        } else {
            "${mode.label}识别${target.label}中..."
        }

        inferenceExecutor.execute {
            try {
                val det = detector ?: PersonDetector(applicationContext).also { detector = it }
                val t0 = SystemClock.elapsedRealtime()
                val boxes = det.detect(
                    bitmap = bitmap,
                    target = target,
                    sliceMode = mode,
                    useHighAccuracyModel = true,
                    confFloor = 0.10f,
                    onTileProgress = { done, total ->
                        if (mode != SliceMode.STANDARD) {
                            runOnUiThread {
                                if (activePhotoBitmap === bitmap && sliceMode == mode) {
                                    tvResultMeta.text = "${mode.label}识别中 $done/$total..."
                                }
                            }
                        }
                    },
                )
                val cost = SystemClock.elapsedRealtime() - t0
                runOnUiThread {
                    if (activePhotoBitmap !== bitmap || currentTarget != target) return@runOnUiThread
                    rawAiBoxes = boxes
                    removedAiIds.clear()
                    manualPoints.clear()
                    undoStack.clear()
                    lastInferMs = cost
                    photoProgress.visibility = View.GONE
                    refreshPhotoUi()
                }
            } catch (ex: Exception) {
                runOnUiThread {
                    photoProgress.visibility = View.GONE
                    tvResultMeta.text = "识别失败"
                    toast("识别失败: ${ex.message}")
                }
            }
        }
    }

    private fun activeAiBoxes(): List<PersonBox> {
        return rawAiBoxes.filter { it.score >= confThreshold && !removedAiIds.contains(it.id) }
    }

    private fun handlePhotoTap(imgX: Float, imgY: Float, hitRadius: Float) {
        if (activePhotoBitmap == null) return
        // 先命中手动补点删除
        for (i in manualPoints.indices.reversed()) {
            val pt = manualPoints[i]
            if (hypot(imgX - pt.x, imgY - pt.y) <= hitRadius) {
                manualPoints.removeAt(i)
                undoStack.add(UndoAction.DelManual(pt))
                refreshPhotoUi()
                return
            }
        }
        // 再命中已有 AI 点删除
        for (box in activeAiBoxes()) {
            val (cx, cy) = CountRenderer.dotCenter(box)
            if (hypot(imgX - cx, imgY - cy) <= hitRadius) {
                removedAiIds.add(box.id)
                undoStack.add(UndoAction.DelAi(box.id))
                refreshPhotoUi()
                return
            }
        }
        // 点空白新增手动点 (+1)
        val newPt = ManualPoint(manualIdGen.getAndIncrement(), imgX, imgY)
        manualPoints.add(newPt)
        undoStack.add(UndoAction.AddManual(newPt.id))
        refreshPhotoUi()
    }

    private fun undoLastAction() {
        if (undoStack.isEmpty()) return
        when (val last = undoStack.removeAt(undoStack.lastIndex)) {
            is UndoAction.AddManual -> manualPoints.removeAll { it.id == last.id }
            is UndoAction.DelManual -> manualPoints.add(last.point)
            is UndoAction.DelAi -> removedAiIds.remove(last.id)
        }
        refreshPhotoUi()
    }

    private fun refreshPhotoUi() {
        val boxes = activeAiBoxes()
        val removedVisible = rawAiBoxes.count { it.score >= confThreshold && removedAiIds.contains(it.id) }
        val total = boxes.size + manualPoints.size
        val netAdj = manualPoints.size - removedVisible
        val adjStr = if (netAdj == 0) "0" else if (netAdj > 0) "+$netAdj" else "$netAdj"

        tvTotalCount.text = total.toString()
        if (activePhotoBitmap != null && lastInferMs > 0) {
            val prefix = if (currentTarget == CountTarget.PERSON) "" else "${currentTarget.label} · "
            tvResultMeta.text = "${prefix}AI ${boxes.size} · 手动 $adjStr · ${lastInferMs}ms"
        }

        val hasPhoto = activePhotoBitmap != null
        btnUndo.alpha = if (undoStack.isNotEmpty()) 1f else 0.4f
        btnUndo.isEnabled = undoStack.isNotEmpty()
        btnSaveAnnotated.alpha = if (hasPhoto) 1f else 0.45f
        btnSaveCard.alpha = if (hasPhoto) 1f else 0.45f
        btnSaveAnnotated.isEnabled = hasPhoto
        btnSaveCard.isEnabled = hasPhoto

        // 核对阶段始终保持原图 100% 清晰，避免密集人群糊成一片；隐私模糊仅在导出存相册时执行
        photoCountView.setState(activePhotoBitmap, boxes, manualPoints, false, markerStyle)
    }

    private fun saveCurrentOutput(isCard: Boolean) {
        val bmp = activePhotoBitmap ?: return
        val boxes = activeAiBoxes()
        val manualCopy = ArrayList(manualPoints)
        val removedVisible = rawAiBoxes.count { it.score >= confThreshold && removedAiIds.contains(it.id) }
        val place = etPlace.text?.toString().orEmpty()
        val blur = blurHeads
        val style = markerStyle
        val mode = sliceMode
        val target = currentTarget

        inferenceExecutor.execute {
            try {
                val exported = if (isCard) {
                    CountRenderer.exportReportCard3x4(
                        bmp, boxes, manualCopy, removedVisible, target, mode, blur, style, place,
                    )
                } else {
                    CountRenderer.exportAnnotatedPhoto(bmp, boxes, manualCopy, target, blur, style, place)
                }
                val name = CountRenderer.saveBitmapToGallery(
                    applicationContext,
                    exported,
                    if (isCard) "crowdcounter_card" else "crowdcounter_photo",
                )
                exported.recycle()
                runOnUiThread { toast("已保存至相册 Pictures/CrowdCounter/$name") }
            } catch (ex: Exception) {
                runOnUiThread { toast("保存失败: ${ex.message}") }
            }
        }
    }

    private fun startCameraAnalysis() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            cameraProvider = provider
            provider.unbindAll()

            val selector = if (useBackCamera) {
                CameraSelector.DEFAULT_BACK_CAMERA
            } else {
                CameraSelector.DEFAULT_FRONT_CAMERA
            }

            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }

            val analysis = ImageAnalysis.Builder()
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(inferenceExecutor) { imageProxy ->
                processLiveFrame(imageProxy)
            }

            try {
                provider.bindToLifecycle(this, selector, preview, analysis)
            } catch (ex: Exception) {
                toast("摄像头启动失败: ${ex.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun processLiveFrame(imageProxy: ImageProxy) {
        if (!isLiveTab || !liveBusy.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }
        try {
            val det = detector ?: PersonDetector(applicationContext).also { detector = it }
            val t0 = SystemClock.elapsedRealtime()
            val target = currentTarget
            val upright = imageProxyToUprightBitmap(imageProxy)
            val boxes = det.detect(
                bitmap = upright,
                target = target,
                sliceMode = SliceMode.STANDARD,
                useHighAccuracyModel = false,
                confFloor = 0.15f,
            ).filter { it.score >= confThreshold }
            val dt = max(1L, SystemClock.elapsedRealtime() - t0)
            val fps = 1000f / dt

            latestLiveFrame = upright
            if (boxes.size > livePeak) livePeak = boxes.size

            // 实时预览保持清晰角标框，不叠加遮挡人头的椭圆块
            liveOverlayView.updateDetections(
                boxes = boxes,
                frameW = upright.width,
                frameH = upright.height,
                blurHeads = false,
                mirrorX = !useBackCamera,
            )
            runOnUiThread {
                tvLiveCount.text = boxes.size.toString()
                tvLiveMeta.text = String.format(Locale.US, "峰值 %d · %.1f FPS", livePeak, fps)
            }
        } catch (_ex: Exception) {
            // 忽略单帧异常，保证预览不中断
        } finally {
            liveBusy.set(false)
            imageProxy.close()
        }
    }

    private fun imageProxyToUprightBitmap(proxy: ImageProxy): Bitmap {
        val raw = Bitmap.createBitmap(proxy.width, proxy.height, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(proxy.planes[0].buffer)
        val rot = proxy.imageInfo.rotationDegrees
        return if (rot != 0) {
            val m = Matrix().apply { postRotate(rot.toFloat()) }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also {
                if (it !== raw) raw.recycle()
            }
        } else {
            raw
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraProvider?.unbindAll()
        inferenceExecutor.execute { detector?.close() }
        inferenceExecutor.shutdown()
    }
}
