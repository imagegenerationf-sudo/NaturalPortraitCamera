package com.naturalportraitcamera

import android.Manifest
import android.content.ContentValues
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
    private lateinit var zoomLabel: TextView
    private lateinit var captureButton: Button
    private lateinit var portraitButton: Button
    private lateinit var guideButton: Button
    private lateinit var framingOverlay: FramingOverlay
    private var camera: Camera? = null
    private var provider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var flashEnabled = false
    private var portraitEnabled = false
    private var guidesEnabled = true
    private var selectedZoom = 1f
    private var bokehAvailable = false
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

    private fun buildCameraUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF080808.toInt())
        }
        val previewFrame = FrameLayout(this)
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_UP) {
                    val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                    val action = FocusMeteringAction.Builder(
                        point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                    ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
                    camera?.cameraControl?.startFocusAndMetering(action)
                }
                true
            }
        }
        framingOverlay = FramingOverlay(this)
        previewFrame.addView(previewView, FrameLayout.LayoutParams(-1, -1))
        previewFrame.addView(framingOverlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(previewFrame, LinearLayout.LayoutParams(-1, 0, 1f))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(12, 8, 12, 18)
        }
        zoomLabel = TextView(this).apply {
            text = "1x"; textSize = 15f; setTextColor(-1); gravity = Gravity.CENTER
        }
        controls.addView(zoomLabel)

        val zoomRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        listOf(1f, 2f, 3f).forEach { factor ->
            zoomRow.addView(Button(this).apply {
                text = "${factor.toInt()}x"
                setOnClickListener { selectedZoom = factor; setZoom(factor) }
            }, LinearLayout.LayoutParams(0, 48, 1f).apply { setMargins(4, 5, 4, 5) })
        }
        controls.addView(zoomRow)

        val modeRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        portraitButton = Button(this).apply {
            text = "Portrait: OFF"
            setOnClickListener {
                if (!bokehAvailable) {
                    toast("এই ফোনের CameraX Bokeh extension পাওয়া যায়নি; Portrait blur চালু করা যাচ্ছে না।")
                } else {
                    portraitEnabled = !portraitEnabled
                    bindCamera()
                }
            }
        }
        guideButton = Button(this).apply {
            text = "Framing: Head"
            setOnClickListener {
                framingMode = (framingMode + 1) % 3
                framingOverlay.mode = framingMode
                text = when (framingMode) {
                    0 -> "Framing: Head"
                    1 -> "Framing: Half"
                    else -> "Framing: Full"
                }
            }
        }
        modeRow.addView(portraitButton, LinearLayout.LayoutParams(0, 48, 1f))
        modeRow.addView(guideButton, LinearLayout.LayoutParams(0, 48, 1f))
        controls.addView(modeRow)

        val actionRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val flashButton = Button(this).apply {
            text = "Torch off"
            setOnClickListener {
                flashEnabled = !flashEnabled
                camera?.cameraControl?.enableTorch(flashEnabled)
                text = if (flashEnabled) "Torch on" else "Torch off"
            }
        }
        captureButton = Button(this).apply {
            text = "TAKE PHOTO"; textSize = 15f
            setOnClickListener { capturePhoto() }
        }
        actionRow.addView(flashButton, LinearLayout.LayoutParams(0, 54, 1f))
        actionRow.addView(captureButton, LinearLayout.LayoutParams(0, 54, 2f))
        controls.addView(actionRow)
        root.addView(controls)
        setContentView(root)
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                provider = future.get()
                val baseSelector = CameraSelector.DEFAULT_BACK_CAMERA
                val managerFuture = ExtensionsManager.getInstanceAsync(this, provider!!)
                managerFuture.addListener({
                    try {
                        extensionsManager = managerFuture.get()
                        bokehAvailable = extensionsManager!!.isExtensionAvailable(
                            baseSelector, ExtensionMode.BOKEH
                        )
                        portraitButton.text = if (bokehAvailable) "Portrait: OFF" else "Portrait unavailable"
                        bindCamera()
                    } catch (e: Exception) {
                        bokehAvailable = false
                        portraitButton.text = "Portrait unavailable"
                        bindCamera()
                    }
                }, ContextCompat.getMainExecutor(this))
            } catch (e: Exception) {
                toast("Camera initialization failed: ${e.localizedMessage}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera() {
        val cameraProvider = provider ?: return
        val baseSelector = CameraSelector.DEFAULT_BACK_CAMERA
        val selector = try {
            if (portraitEnabled && bokehAvailable) {
                extensionsManager?.getExtensionEnabledCameraSelector(baseSelector, ExtensionMode.BOKEH)
                    ?: baseSelector
            } else baseSelector
        } catch (_: Exception) { baseSelector }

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
            Camera2Interop.Extender(captureBuilder)
                .setCaptureRequestOption(
                    CaptureRequest.NOISE_REDUCTION_MODE,
                    CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
                )
                .setCaptureRequestOption(
                    CaptureRequest.EDGE_MODE,
                    CaptureRequest.EDGE_MODE_HIGH_QUALITY
                )
        } catch (_: Exception) { /* retain CameraX defaults */ }
        imageCapture = captureBuilder.build()

        try {
            cameraProvider.unbindAll()
            camera = cameraProvider.bindToLifecycle(this, selector, preview, imageCapture)
            portraitButton.text = if (portraitEnabled) "Portrait: ON" else "Portrait: OFF"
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
        currentCamera.cameraControl.setZoomRatio(applied)
        zoomLabel.text = if (applied == applied.toInt().toFloat())
            "${applied.toInt()}x" else String.format(Locale.US, "%.1fx", applied)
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
                runOnUiThread {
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
