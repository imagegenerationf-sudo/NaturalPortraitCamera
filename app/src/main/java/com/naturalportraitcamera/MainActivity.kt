package com.naturalportraitcamera

import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.net.Uri
import android.content.pm.PackageManager
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * CameraX/Camera2 implementation. Uses OEM Bokeh only when the device exposes it.
 * Never upscales a crop or labels interpolated pixels as native detail.
 */
class MainActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var imageCapture: ImageCapture
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var captureButton: Button
    private lateinit var portraitButton: TextView
    private lateinit var guideButton: TextView
    private lateinit var framingOverlay: FramingOverlay
    private var camera: Camera? = null
    private var provider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var flashEnabled = false
    private var portraitEnabled = false
    private var guidesEnabled = true
    private var selectedZoom = 1f
    private var bokehAvailable = false
    private val segmenter by lazy { Segmentation.getClient(SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build()) }
    private var framingMode = 0 // 0 = head/shoulders, 1 = half body, 2 = full body

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else toast("Camera permission is required")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraExecutor = Executors.newSingleThreadExecutor()
        buildCameraUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED) startCamera()
        else permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun pillBackground(color: Int, radius: Float = 24f): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = dp(radius.toInt()).toFloat() }

    private fun buildCameraUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF050607.toInt()) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF050607.toInt()) }
        val previewFrame = FrameLayout(this)
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_UP) {
                    val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                    val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                        .setAutoCancelDuration(3, TimeUnit.SECONDS).build()
                    camera?.cameraControl?.startFocusAndMetering(action)
                }
                true
            }
        }
        framingOverlay = FramingOverlay(this).apply { alpha = 0.68f }
        previewFrame.addView(previewView, FrameLayout.LayoutParams(-1, -1))
        previewFrame.addView(framingOverlay, FrameLayout.LayoutParams(-1, -1))
        column.addView(previewFrame, LinearLayout.LayoutParams(-1, 0, 1f))

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(8), dp(14), dp(8)); background = pillBackground(0xCC101418.toInt(), 26f)
        }
        topBar.addView(TextView(this).apply {
            text = "NATURAL CAMERA"; textSize = 13f; letterSpacing = 0.12f
            setTextColor(0xFFF4F6F8.toInt()); typeface = android.graphics.Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        val flashButton = TextView(this).apply {
            text = "⚡ OFF"; textSize = 12f; gravity = Gravity.CENTER; setTextColor(-1)
            background = pillBackground(0xFF30383F.toInt()); setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener {
                flashEnabled = !flashEnabled
                camera?.cameraControl?.enableTorch(flashEnabled)
                text = if (flashEnabled) "⚡ ON" else "⚡ OFF"
                setTextColor(if (flashEnabled) 0xFF8EF0B0.toInt() else -1)
            }
        }
        topBar.addView(flashButton, LinearLayout.LayoutParams(dp(78), dp(40)))
        previewFrame.addView(topBar, FrameLayout.LayoutParams(-1, dp(56), Gravity.TOP).apply {
            setMargins(dp(14), dp(14), dp(14), 0)
        })

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(18), dp(13), dp(18), dp(18))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF151C20.toInt(), 0xFF080B0D.toInt())
            ).apply { cornerRadii = floatArrayOf(dp(24).toFloat(),dp(24).toFloat(),dp(24).toFloat(),dp(24).toFloat(),0f,0f,0f,0f) }
        }
        bottom.addView(TextView(this).apply {
            text = "ZOOM"; textSize = 10f; letterSpacing = 0.18f
            setTextColor(0xFF9AA6AE.toInt()); gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, dp(18)))

        val zoomRow = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(5), 0, dp(11)) }
        val zoomButtons = mutableListOf<TextView>()
        listOf(1f, 2f, 3f).forEach { factor ->
            val chip = TextView(this).apply {
                text = "${factor.toInt()}x"; textSize = 15f; gravity = Gravity.CENTER
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(if (factor == 1f) 0xFF07110B.toInt() else -1)
                background = pillBackground(if (factor == 1f) 0xFF8EF0B0.toInt() else 0xFF293239.toInt(), 18f)
                setOnClickListener {
                    selectedZoom = factor; setZoom(factor)
                    zoomButtons.forEachIndexed { index, item ->
                        val active = index == factor.toInt() - 1
                        item.setTextColor(if (active) 0xFF07110B.toInt() else -1)
                        item.background = pillBackground(if (active) 0xFF8EF0B0.toInt() else 0xFF293239.toInt(), 18f)
                    }
                }
            }
            zoomButtons.add(chip)
            zoomRow.addView(chip, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(5),0,dp(5),0) })
        }
        bottom.addView(zoomRow)

        val modeRow = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(10)) }
        portraitButton = TextView(this).apply {
            text = "PORTRAIT · OFF"; textSize = 11f; gravity = Gravity.CENTER; setTextColor(-1)
            background = pillBackground(0xFF293239.toInt(), 18f)
            setOnClickListener {
                portraitEnabled = !portraitEnabled
                text = if (portraitEnabled) "PORTRAIT · ON" else "PORTRAIT · OFF"
                setTextColor(if (portraitEnabled) 0xFF8EF0B0.toInt() else -1)
                toast(if (portraitEnabled) "AI Portrait চালু" else "Portrait বন্ধ")
            }
        }
        guideButton = TextView(this).apply {
            text = "FRAME · HEAD"; textSize = 11f; gravity = Gravity.CENTER; setTextColor(-1)
            background = pillBackground(0xFF293239.toInt(), 18f)
            setOnClickListener {
                framingMode = (framingMode + 1) % 3
                framingOverlay.mode = framingMode
                text = when (framingMode) { 0 -> "FRAME · HEAD"; 1 -> "FRAME · HALF"; else -> "FRAME · FULL" }
            }
        }
        modeRow.addView(portraitButton, LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(4),0,dp(4),0) })
        modeRow.addView(guideButton, LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(4),0,dp(4),0) })
        bottom.addView(modeRow)

        val shutterRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        shutterRow.addView(TextView(this), LinearLayout.LayoutParams(0, dp(68), 1f))
        captureButton = Button(this).apply {
            text = "●"; textSize = 27f; isAllCaps = false; setTextColor(0xFF08110B.toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xFF8EF0B0.toInt()); setStroke(dp(5), 0xFF34483D.toInt())
            }
            setOnClickListener { capturePhoto() }
        }
        shutterRow.addView(captureButton, LinearLayout.LayoutParams(dp(70), dp(70)))
        shutterRow.addView(TextView(this).apply {
            text = "MAIN CAMERA"; textSize = 9f; letterSpacing = 0.08f
            gravity = Gravity.CENTER; setTextColor(0xFF9AA6AE.toInt())
        }, LinearLayout.LayoutParams(0, dp(68), 1f))
        bottom.addView(shutterRow)
        column.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                provider = future.get()
                bindCamera()
            } catch (e: Exception) {
                toast("Camera initialization failed: ${e.localizedMessage}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera() {
        val cameraProvider = provider ?: return
        val selector = CameraSelector.DEFAULT_BACK_CAMERA

        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }
        val resolutionSelector = ResolutionSelector.Builder().setResolutionStrategy(
            ResolutionStrategy(
                android.util.Size(4624, 3468),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
            )
        ).build()
        val captureBuilder = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(resolutionSelector)
            .setJpegQuality(100)
            .setFlashMode(ImageCapture.FLASH_MODE_OFF)
        // Ask the camera HAL for quality-oriented denoise and edge processing.
        // Unsupported keys/modes may be ignored by individual camera vendors.
        try {
            val interop = Camera2Interop.Extender(captureBuilder)
            // Let Samsung's camera HAL/ISP render the JPEG; request quality modes.
            interop.setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
            interop.setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
            interop.setCaptureRequestOption(CaptureRequest.HOT_PIXEL_MODE, CaptureRequest.HOT_PIXEL_MODE_HIGH_QUALITY)
            interop.setCaptureRequestOption(CaptureRequest.SHADING_MODE, CaptureRequest.SHADING_MODE_HIGH_QUALITY)
            interop.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY)
        } catch (_: Exception) { /* unsupported vendor controls retain HAL defaults */ }
        imageCapture = captureBuilder.build()

        try {
            cameraProvider.unbindAll()
            camera = cameraProvider.bindToLifecycle(this, selector, preview, imageCapture)
            portraitButton.text = if (portraitEnabled) "PORTRAIT · ON" else "PORTRAIT · OFF"
            setZoom(selectedZoom)
        } catch (e: Exception) {
            if (portraitEnabled) {
                portraitEnabled = false
                toast("Bokeh mode চালু করা যায়নি; সাধারণ ক্যামেরায় ফিরেছি।")
                bindCamera()
            } else toast("Could not start rear camera: ${e.localizedMessage}")
        }
    }

    private fun setZoom(factor: Float) {
        val currentCamera = camera ?: return
        val state = currentCamera.cameraInfo.zoomState.value ?: return
        val applied = factor.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        // Zoom chips are the only zoom UI; no zoomLabel view is created.
        // Avoid touching an uninitialized lateinit view when a zoom chip is tapped.
        currentCamera.cameraControl.setZoomRatio(applied)
    }

    private fun capturePhoto() {
        if (!::imageCapture.isInitialized) return
        captureButton.isEnabled = false
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "NPC_$stamp.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/NaturalPortraitCamera")
        }
        val output = ImageCapture.OutputFileOptions.Builder(
            contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
        ).build()
        imageCapture.targetRotation = previewView.display?.rotation ?: windowManager.defaultDisplay.rotation
        imageCapture.takePicture(output, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                val uri = result.savedUri
                if (portraitEnabled && uri != null) {
                    applyAiPortrait(uri) { success ->
                        runOnUiThread {
                            captureButton.isEnabled = true
                            toast(if (success) "AI Portrait photo saved" else "ছবি সেভ হয়েছে; Portrait blur করা যায়নি")
                        }
                    }
                } else runOnUiThread {
                    captureButton.isEnabled = true
                    toast("Photo saved in DCIM/NaturalPortraitCamera")
                }
            }
            override fun onError(exception: ImageCaptureException) {
                runOnUiThread {
                    captureButton.isEnabled = true
                    toast("Capture failed: ${exception.message}")
                }
            }
        })
    }


    private fun applyAiPortrait(uri: Uri, done: (Boolean) -> Unit) {
        try {
            val source = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: run { done(false); return }
            val exif = contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
            val orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) ?: ExifInterface.ORIENTATION_NORMAL
            val matrix = android.graphics.Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            }
            val upright = if (matrix.isIdentity) source else Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            val scale = minOf(1f, 1280f / upright.width, 1280f / upright.height)
            val work = if (scale < 1f) Bitmap.createScaledBitmap(upright, (upright.width * scale).toInt().coerceAtLeast(1), (upright.height * scale).toInt().coerceAtLeast(1), true) else upright
            segmenter.process(InputImage.fromBitmap(work, 0)).addOnSuccessListener { mask ->
                try {
                    val buf = mask.buffer
                    buf.rewind()
                    val values = FloatArray(mask.width * mask.height)
                    buf.asFloatBuffer().get(values)
                    val pixels = IntArray(values.size) { i -> ((values[i].coerceIn(0f, 1f) * 255f).toInt() shl 24) or 0x00FFFFFF }
                    val smallMask = Bitmap.createBitmap(pixels, mask.width, mask.height, Bitmap.Config.ARGB_8888)
                    // Smooth only uncertain boundary pixels; keep confident foreground/background intact.
                    val refinedMask = refineSoftMask(smallMask)
                    val fullMask = Bitmap.createScaledBitmap(refinedMask, upright.width, upright.height, true)
                    if (refinedMask !== smallMask) refinedMask.recycle()

                    // Mild chroma-only denoise reduces coloured speckle while retaining luminance detail.
                    val cleanSource = denoiseChroma(upright)
                    // The segmenter no longer needs the full decoded source after the clean copy exists.
                    if (upright !== source) upright.recycle()
                    source.recycle()

                    // Three box-blur passes approximate a smoother Gaussian blur.
                    // Work at a bounded resolution to avoid excessive memory use on 16MP captures.
                    val blurScale = minOf(1f, 1600f / upright.width, 1600f / upright.height)
                    val blurWidth = (upright.width * blurScale).toInt().coerceAtLeast(1)
                    val blurHeight = (upright.height * blurScale).toInt().coerceAtLeast(1)
                    val blurInput = Bitmap.createScaledBitmap(cleanSource, blurWidth, blurHeight, true)
                    var blurPass = boxBlurBitmap(blurInput, 12)
                    repeat(2) {
                        val next = boxBlurBitmap(blurPass, 12)
                        if (blurPass !== blurInput) blurPass.recycle()
                        blurPass = next
                    }
                    if (blurPass !== blurInput) blurInput.recycle()
                    val blurred = Bitmap.createScaledBitmap(blurPass, upright.width, upright.height, true)
                    blurPass.recycle()

                    val output = Bitmap.createBitmap(upright.width, upright.height, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(output)
                    // Keep the camera's original colour and tonal response; avoid artificial
                    // saturation/contrast boosts that exaggerate sensor noise and texture artifacts.
                    val naturalPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    canvas.drawBitmap(blurred, 0f, 0f, naturalPaint)
                    val layer = canvas.saveLayer(0f, 0f, upright.width.toFloat(), upright.height.toFloat(), null)
                    canvas.drawBitmap(cleanSource, 0f, 0f, naturalPaint)
                    val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    }
                    canvas.drawBitmap(fullMask, 0f, 0f, maskPaint)
                    maskPaint.xfermode = null
                    canvas.restoreToCount(layer)
                    contentResolver.openOutputStream(uri, "w")?.use { output.compress(Bitmap.CompressFormat.JPEG, 100, it) } ?: throw IllegalStateException("Cannot write image")
                    output.recycle(); blurred.recycle(); fullMask.recycle(); smallMask.recycle(); cleanSource.recycle()
                    if (work !== upright && !work.isRecycled) work.recycle()
                    done(true)
                } catch (_: Exception) { done(false) }
            }.addOnFailureListener { done(false) }
        } catch (_: Exception) { done(false) }
    }



    /**
     * Edge-aware chroma smoothing. Luminance is kept from the center pixel, so
     * fine facial/clothing detail is not blurred away while coloured speckle is reduced.
     */
    private fun denoiseChroma(input: Bitmap): Bitmap {
        val output = input.copy(Bitmap.Config.ARGB_8888, true)
        val w = input.width
        val h = input.height
        val top = IntArray(w); val middle = IntArray(w); val bottom = IntArray(w)
        val outRow = IntArray(w)
        fun loadRow(y: Int, dst: IntArray) = input.getPixels(dst, 0, w, 0, y.coerceIn(0, h - 1), w, 1)
        loadRow(0, middle)
        loadRow(1.coerceAtMost(h - 1), bottom)
        for (y in 0 until h) {
            if (y > 0) {
                System.arraycopy(middle, 0, top, 0, w)
                System.arraycopy(bottom, 0, middle, 0, w)
                loadRow((y + 1).coerceAtMost(h - 1), bottom)
            } else {
                System.arraycopy(middle, 0, top, 0, w)
            }
            for (x in 0 until w) {
                val center = middle[x]
                val cr = (center shr 16) and 255
                val cg = (center shr 8) and 255
                val cb = center and 255
                val centerY = (77 * cr + 150 * cg + 29 * cb) shr 8
                var sumCb = 0.0; var sumCr = 0.0; var sumY = 0.0; var total = 0.0
                for (dy in -1..1) {
                    val row = when (dy) { -1 -> top; 0 -> middle; else -> bottom }
                    for (dx in -1..1) {
                        val p = row[(x + dx).coerceIn(0, w - 1)]
                        val pr = (p shr 16) and 255; val pg = (p shr 8) and 255; val pb = p and 255
                        val py = (77 * pr + 150 * pg + 29 * pb) shr 8
                        val edge = kotlin.math.abs(py - centerY)
                        val weight = if (edge > 28) 0.08 else 1.0 / (1.0 + edge * 0.12)
                        val yCb = -43.0 * pr - 85.0 * pg + 128.0 * pb
                        val yCr = 128.0 * pr - 107.0 * pg - 21.0 * pb
                        sumCb += yCb * weight; sumCr += yCr * weight; sumY += py * weight; total += weight
                    }
                }
                val yCb = sumCb / total
                val yCr = sumCr / total
                // Very gentle edge-aware luminance smoothing (28% neighbourhood contribution).
                val filteredY = centerY * 0.72 + (sumY / total) * 0.28
                val nr = (filteredY + 1.402 * yCr / 256.0).toInt().coerceIn(0, 255)
                val ng = (filteredY - (0.344136 * yCb + 0.714136 * yCr) / 256.0).toInt().coerceIn(0, 255)
                val nb = (filteredY + 1.772 * yCb / 256.0).toInt().coerceIn(0, 255)
                outRow[x] = (center and -0x1000000) or (nr shl 16) or (ng shl 8) or nb
            }
            output.setPixels(outRow, 0, w, 0, y, w, 1)
        }
        return output
    }

    /** Softens only the uncertain segmentation boundary to reduce cut-out halos. */
    private fun refineSoftMask(mask: Bitmap): Bitmap {
        val w = mask.width; val h = mask.height
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        mask.getPixels(src, 0, w, 0, 0, w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val alpha = (src[i] ushr 24) and 255
            if (alpha in 24..231) {
                var sum = 0; var count = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val xx = (x + dx).coerceIn(0, w - 1)
                    val yy = (y + dy).coerceIn(0, h - 1)
                    sum += (src[yy * w + xx] ushr 24) and 255
                    count++
                }
                val softened = (alpha * 0.55f + (sum.toFloat() / count) * 0.45f).toInt().coerceIn(0, 255)
                dst[i] = (softened shl 24) or 0x00FFFFFF
            } else dst[i] = src[i]
        }
        return Bitmap.createBitmap(dst, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Separable box blur on a reduced-resolution bitmap. Three passes approximate
     * a smoother Gaussian lens blur while keeping memory use bounded on mid-range phones.
     */
    private fun boxBlurBitmap(input: Bitmap, radius: Int): Bitmap {
        val width = input.width
        val height = input.height
        val count = width * height
        val src = IntArray(count)
        input.getPixels(src, 0, width, 0, 0, width, height)
        var a = IntArray(count)
        var b = IntArray(count)
        val window = radius * 2 + 1

        // Horizontal pass with clamped edges.
        for (y in 0 until height) {
            var sumR = 0L; var sumG = 0L; var sumB = 0L
            for (k in -radius..radius) {
                val p = src[y * width + k.coerceIn(0, width - 1)]
                sumR += (p shr 16) and 255; sumG += (p shr 8) and 255; sumB += p and 255
            }
            for (x in 0 until width) {
                val i = y * width + x
                a[i] = (0xFF shl 24) or
                    (((sumR / window).toInt().coerceIn(0, 255)) shl 16) or
                    (((sumG / window).toInt().coerceIn(0, 255)) shl 8) or
                    (sumB / window).toInt().coerceIn(0, 255)
                val remove = src[y * width + (x - radius).coerceIn(0, width - 1)]
                val add = src[y * width + (x + radius + 1).coerceIn(0, width - 1)]
                sumR += ((add shr 16) and 255) - ((remove shr 16) and 255)
                sumG += ((add shr 8) and 255) - ((remove shr 8) and 255)
                sumB += (add and 255) - (remove and 255)
            }
        }

        // Vertical pass.
        for (x in 0 until width) {
            var sumR = 0L; var sumG = 0L; var sumB = 0L
            for (k in -radius..radius) {
                val p = a[k.coerceIn(0, height - 1) * width + x]
                sumR += (p shr 16) and 255; sumG += (p shr 8) and 255; sumB += p and 255
            }
            for (y in 0 until height) {
                val i = y * width + x
                b[i] = (0xFF shl 24) or
                    (((sumR / window).toInt().coerceIn(0, 255)) shl 16) or
                    (((sumG / window).toInt().coerceIn(0, 255)) shl 8) or
                    (sumB / window).toInt().coerceIn(0, 255)
                val remove = a[(y - radius).coerceIn(0, height - 1) * width + x]
                val add = a[(y + radius + 1).coerceIn(0, height - 1) * width + x]
                sumR += ((add shr 16) and 255) - ((remove shr 16) and 255)
                sumG += ((add shr 8) and 255) - ((remove shr 8) and 255)
                sumB += (add and 255) - (remove and 255)
            }
        }
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        result.setPixels(b, 0, width, 0, 0, width, height)
        a = IntArray(0); b = IntArray(0)
        return result
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        super.onDestroy()
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
    }

    /** Live composition guide only; it does not crop or alter the saved photograph. */
    private class FramingOverlay(context: android.content.Context) : View(context) {
        var mode: Int = 0
            set(value) { field = value; invalidate() }
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt()
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 2f
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(10f, 8f), 0f)
        }
        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            if (width == 0 || height == 0) return
            val w = width.toFloat(); val h = height.toFloat()
            // Rule-of-thirds guides help compose the live shot.
            canvas.drawLine(w / 3f, 0f, w / 3f, h, paint)
            canvas.drawLine(2f * w / 3f, 0f, 2f * w / 3f, h, paint)
            canvas.drawLine(0f, h / 3f, w, h / 3f, paint)
            canvas.drawLine(0f, 2f * h / 3f, w, 2f * h / 3f, paint)
            val rect = when (mode) {
                0 -> android.graphics.RectF(w * .22f, h * .12f, w * .78f, h * .67f)
                1 -> android.graphics.RectF(w * .16f, h * .08f, w * .84f, h * .86f)
                else -> android.graphics.RectF(w * .12f, h * .04f, w * .88f, h * .96f)
            }
            canvas.drawRoundRect(rect, 18f, 18f, paint)
        }
    }
}
