package com.naturalportraitcamera

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.ResolutionSelector
import androidx.camera.core.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Clean rebuild: rear main camera, live zoom, focus and quality-priority still capture. */
class MainActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var imageCapture: ImageCapture
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var zoomLabel: TextView
    private lateinit var captureButton: Button
    private var camera: Camera? = null
    private var flashEnabled = false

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
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            setOnTouchListener { _, event ->
                if (event.action == android.view.MotionEvent.ACTION_UP) {
                    val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                    val action = FocusMeteringAction.Builder(
                        point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                    ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
                    camera?.cameraControl?.startFocusAndMetering(action)
                }
                true
            }
        }
        root.addView(previewView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(18, 14, 18, 24)
        }
        zoomLabel = TextView(this).apply {
            text = "1x"; textSize = 16f; setTextColor(-1); gravity = Gravity.CENTER
        }
        controls.addView(zoomLabel)
        val zoomRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        listOf(1f, 2f, 3f).forEach { factor ->
            zoomRow.addView(Button(this).apply {
                text = "${factor.toInt()}x"
                setOnClickListener { setZoom(factor) }
            }, LinearLayout.LayoutParams(0, 54, 1f).apply { setMargins(5, 8, 5, 8) })
        }
        controls.addView(zoomRow)
        val actionRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val flashButton = Button(this).apply {
            text = "Flash off"
            setOnClickListener {
                flashEnabled = !flashEnabled
                if (::imageCapture.isInitialized) imageCapture.flashMode =
                    if (flashEnabled) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
                text = if (flashEnabled) "Flash on" else "Flash off"
            }
        }
        captureButton = Button(this).apply {
            text = "TAKE PHOTO"; textSize = 15f
            setOnClickListener { capturePhoto() }
        }
        actionRow.addView(flashButton, LinearLayout.LayoutParams(0, 58, 1f))
        actionRow.addView(captureButton, LinearLayout.LayoutParams(0, 58, 2f))
        controls.addView(actionRow)
        root.addView(controls)
        setContentView(root)
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            // Prefer approximately 16 MP; CameraX chooses the closest supported still size.
            val selector = ResolutionSelector.Builder().setResolutionStrategy(
                ResolutionStrategy(
                    android.util.Size(4624, 3468),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                )
            ).build()
            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setResolutionSelector(selector)
                .setJpegQuality(100)
                .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                .build()
            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture
                )
                setZoom(1f)
            } catch (e: Exception) {
                toast("Could not start rear camera: ${e.localizedMessage}")
            }
        }, ContextCompat.getMainExecutor(this))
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

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        super.onDestroy()
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
    }
}