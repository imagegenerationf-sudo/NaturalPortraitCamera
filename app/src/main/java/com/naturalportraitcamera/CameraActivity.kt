package com.naturalportraitcamera

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.Surface
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class CameraActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var imageCapture: ImageCapture
    private lateinit var cameraExecutor: ExecutorService
    private var camera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var zoom = 1f
    private var portraitAvailable = false
    private var portraitEnabled = false
    private var processingLabel = "Camera HAL Auto"
    private lateinit var zoomButtons: List<TextView>
    private lateinit var portraitButton: TextView
    private lateinit var shutter: TextView
    private lateinit var status: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraExecutor = Executors.newSingleThreadExecutor()
        makeUi()
        startCamera()
    }

    private fun makeUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF08090B.toInt()) }
        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        root.addView(previewView, FrameLayout.LayoutParams(-1, -1))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(12))
            setBackgroundColor(0x66000000)
        }
        top.addView(TextView(this).apply {
            text = "NATURAL PORTRAIT CAMERA"
            textSize = 15f
            setTextColor(-1)
            letterSpacing = .1f
        })
        status = TextView(this).apply {
            text = "Rear Main Camera • 3:4 Save"
            textSize = 12f
            setTextColor(0xFFD5D8DF.toInt())
            setPadding(0, dp(5), 0, 0)
        }
        top.addView(status)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(14), dp(20), dp(24))
            setBackgroundColor(0x88000000.toInt())
        }
        val zoomRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        zoomButtons = listOf(1f, 2f, 3f).map { value ->
            TextView(this).apply {
                text = "${value.toInt()}x"
                textSize = 16f
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(12), dp(18), dp(12))
                setTextColor(-1)
                setOnClickListener { setZoom(value) }
                zoomRow.addView(this, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                    setMargins(dp(5), 0, dp(5), 0)
                })
            }
        }
        bottom.addView(zoomRow, LinearLayout.LayoutParams(-1, -2))

        portraitButton = TextView(this).apply {
            text = "Portrait Blur: checking…"
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setTextColor(-1)
            setOnClickListener {
                if (portraitAvailable) {
                    portraitEnabled = !portraitEnabled
                    bindCamera()
                } else {
                    Toast.makeText(this@CameraActivity,
                        "এই ফোনের CameraX extension-এ Portrait/Bokeh mode পাওয়া যায়নি।",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
        bottom.addView(portraitButton, LinearLayout.LayoutParams(-1, dp(44)))

        shutter = TextView(this).apply {
            text = "●"
            textSize = 38f
            gravity = Gravity.CENTER
            setTextColor(-1)
            setOnClickListener { takePhoto() }
        }
        bottom.addView(shutter, LinearLayout.LayoutParams(-1, dp(78)))
        bottom.addView(TextView(this).apply {
            text = "2x / 3x ডিজিটাল জুম • Rear Main Camera • 3:4"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(0xFFD5D8DF.toInt())
        })
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
        refreshZoomButtons()
        refreshPortraitButton()
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                val extFuture = ExtensionsManager.getInstanceAsync(this, provider)
                extFuture.addListener({
                    try {
                        extensionsManager = extFuture.get()
                        val back = CameraSelector.DEFAULT_BACK_CAMERA
                        portraitAvailable = extensionsManager?.isExtensionAvailable(back, ExtensionMode.BOKEH) == true
                        portraitEnabled = portraitAvailable
                        refreshPortraitButton()
                        bindCamera()
                    } catch (_: Exception) {
                        portraitAvailable = false
                        portraitEnabled = false
                        refreshPortraitButton()
                        bindCamera()
                    }
                }, ContextCompat.getMainExecutor(this))
            } catch (e: Exception) {
                Toast.makeText(this, "ক্যামেরা চালু হয়নি: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera() {
        val provider = cameraProvider ?: return
        try {
            val baseSelector = CameraSelector.DEFAULT_BACK_CAMERA
            val selector = if (portraitEnabled && portraitAvailable) {
                extensionsManager?.getExtensionEnabledCameraSelector(baseSelector, ExtensionMode.BOKEH)
                    ?: baseSelector
            } else baseSelector

            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val captureBuilder = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_4_3)
                .setTargetRotation(previewView.display?.rotation ?: Surface.ROTATION_0)

            // Use only Camera2 modes explicitly advertised by this camera.
            // Keep the vendor BOKEH extension in control when portrait mode is active.
            processingLabel = if (portraitEnabled && portraitAvailable) {
                "Device Bokeh"
            } else {
                try {
                    val info = Camera2CameraInfo.from(provider.getCameraInfo(selector))
                    val sceneModes = info.getCameraCharacteristic(
                        CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES
                    )?.toSet().orEmpty()
                    val noiseModes = info.getCameraCharacteristic(
                        CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES
                    )?.toSet().orEmpty()
                    val edgeModes = info.getCameraCharacteristic(
                        CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES
                    )?.toSet().orEmpty()
                    val extender = Camera2Interop.Extender(captureBuilder)
                    if (CaptureRequest.CONTROL_SCENE_MODE_HDR in sceneModes) {
                        extender.setCaptureRequestOption(
                            CaptureRequest.CONTROL_MODE,
                            CaptureRequest.CONTROL_MODE_USE_SCENE_MODE
                        )
                        extender.setCaptureRequestOption(
                            CaptureRequest.CONTROL_SCENE_MODE,
                            CaptureRequest.CONTROL_SCENE_MODE_HDR
                        )
                    } else {
                        extender.setCaptureRequestOption(
                            CaptureRequest.CONTROL_MODE,
                            CaptureRequest.CONTROL_MODE_AUTO
                        )
                    }
                    if (CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY in noiseModes) {
                        extender.setCaptureRequestOption(
                            CaptureRequest.NOISE_REDUCTION_MODE,
                            CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
                        )
                    }
                    if (CaptureRequest.EDGE_MODE_HIGH_QUALITY in edgeModes) {
                        extender.setCaptureRequestOption(
                            CaptureRequest.EDGE_MODE,
                            CaptureRequest.EDGE_MODE_HIGH_QUALITY
                        )
                    }
                    if (CaptureRequest.CONTROL_SCENE_MODE_HDR in sceneModes) {
                        "HDR Scene + HQ NR/Edge"
                    } else {
                        "HAL Auto + HQ NR/Edge"
                    }
                } catch (_: Exception) {
                    "Camera HAL Auto"
                }
            }
            imageCapture = captureBuilder.build()

            provider.unbindAll()
            camera = provider.bindToLifecycle(this, selector, preview, imageCapture)
            camera?.cameraControl?.setZoomRatio(zoom)
            val maxZoom = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f
            status.text = "Rear Main • ${maxZoom}x max • ${processingLabel} • 3:4"
            refreshZoomButtons()
            refreshPortraitButton()
        } catch (e: Exception) {
            portraitEnabled = false
            refreshPortraitButton()
            Toast.makeText(this, "Camera mode চালু হয়নি: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private fun setZoom(value: Float) {
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        zoom = value.coerceIn(state.minZoomRatio, kotlin.math.min(state.maxZoomRatio, 3f))
        camera?.cameraControl?.setZoomRatio(zoom)
        refreshZoomButtons()
    }

    private fun refreshZoomButtons() {
        if (!::zoomButtons.isInitialized) return
        val max = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 3f
        zoomButtons.forEachIndexed { index, button ->
            val active = zoom.toInt() == index + 1
            button.setBackgroundColor(if (active) -1 else 0x55333333)
            button.setTextColor(if (active) 0xFF111111.toInt() else -1)
            button.alpha = if (index + 1 == 1 || max >= index + 1) 1f else .35f
            button.isEnabled = index == 0 || max >= index + 1
        }
    }

    private fun refreshPortraitButton() {
        if (!::portraitButton.isInitialized) return
        portraitButton.text = when {
            !portraitAvailable -> "Portrait Blur: not supported on this device"
            portraitEnabled -> "Portrait Blur: ON"
            else -> "Portrait Blur: OFF"
        }
        portraitButton.alpha = if (portraitAvailable) 1f else .65f
    }

    private fun takePhoto() {
        shutter.isEnabled = false
        status.text = "ছবি তোলা হচ্ছে…"
        val file = File(cacheDir, "shot_${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        imageCapture.takePicture(options, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                try {
                    save3x4(file)
                    runOnUiThread {
                        status.text = "3:4 ছবি Gallery-তে সেভ হয়েছে"
                        Toast.makeText(this@CameraActivity, "ছবি সেভ হয়েছে", Toast.LENGTH_SHORT).show()
                        shutter.isEnabled = true
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        status.text = "ছবি সেভ করা যায়নি"
                        Toast.makeText(this@CameraActivity, e.localizedMessage ?: "Save failed", Toast.LENGTH_LONG).show()
                        shutter.isEnabled = true
                    }
                } finally {
                    file.delete()
                }
            }

            override fun onError(exception: ImageCaptureException) {
                runOnUiThread {
                    status.text = "Capture failed"
                    Toast.makeText(this@CameraActivity, exception.message ?: "Capture failed", Toast.LENGTH_LONG).show()
                    shutter.isEnabled = true
                }
                file.delete()
            }
        })
    }

    private fun save3x4(file: File) {
        val exif = ExifInterface(file.absolutePath)
        val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val source = BitmapFactory.decodeFile(file.absolutePath) ?: error("Image decode failed")
        val bitmap = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> rotate(source, 90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> rotate(source, 180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> rotate(source, 270f)
            else -> source
        }
        try {
            val width = bitmap.width
            val height = bitmap.height
            val ratio = 3f / 4f
            val cropWidth: Int
            val cropHeight: Int
            if (width.toFloat() / height > ratio) {
                cropHeight = height
                cropWidth = (height * ratio).toInt()
            } else {
                cropWidth = width
                cropHeight = (width / ratio).toInt()
            }
            val cropped = Bitmap.createBitmap(bitmap, (width - cropWidth) / 2, (height - cropHeight) / 2, cropWidth, cropHeight)
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "NaturalPortrait_${System.currentTimeMillis()}.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NaturalPortraitCamera")
                    if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Gallery entry failed")
                try {
                    contentResolver.openOutputStream(uri)?.use {
                        if (!cropped.compress(Bitmap.CompressFormat.JPEG, 100, it)) error("JPEG encode failed")
                    } ?: error("Output stream failed")
                    if (Build.VERSION.SDK_INT >= 29) {
                        contentResolver.update(uri, ContentValues().apply {
                            put(MediaStore.Images.Media.IS_PENDING, 0)
                        }, null, null)
                    }
                } catch (e: Exception) {
                    contentResolver.delete(uri, null, null)
                    throw e
                }
            } finally {
                if (cropped !== bitmap) cropped.recycle()
            }
        } finally {
            if (bitmap !== source) bitmap.recycle()
            source.recycle()
        }
    }

    private fun rotate(bitmap: Bitmap, degrees: Float): Bitmap =
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)

    override fun onDestroy() {
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
        super.onDestroy()
    }
}
