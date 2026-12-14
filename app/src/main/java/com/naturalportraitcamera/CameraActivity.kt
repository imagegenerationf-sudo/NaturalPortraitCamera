package com.naturalportraitcamera

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.Surface
import android.view.View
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
    private lateinit var ratioMask: View
    private lateinit var imageCapture: ImageCapture
    private lateinit var cameraExecutor: ExecutorService
    private var camera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var zoom = 1f
    private var portraitAvailable = true
    private var portraitEnabled = false
    private var hdrEnabled = true
    private var noiseReductionEnabled = true
    private var edgeEnhancementEnabled = true
    private var processingLabel = "Camera HAL Auto"
    private val portraitProcessor by lazy { PortraitImageProcessor() }
    private var selectedRatio = "3:4"
    private var cropFullTo3x4 = false
    private var flashEnabled = false
    private lateinit var zoomButtons: List<TextView>
    private lateinit var ratioButtons: List<TextView>
    private lateinit var cropOption: TextView
    private lateinit var flashButton: TextView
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

    private fun pill(color: Int, stroke: Int = 0x00FFFFFF): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(24).toFloat()
            setColor(color)
            if (stroke != 0x00FFFFFF) setStroke(dp(1), stroke)
        }

    private fun makeUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF050608.toInt()) }
        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        root.addView(previewView, FrameLayout.LayoutParams(-1, -1))
        ratioMask = object : View(this) {
            private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA000000.toInt() }
            private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                style = Paint.Style.STROKE
                strokeWidth = dp(1).toFloat()
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                if (selectedRatio == "Full" || width == 0 || height == 0) return
                val target = if (selectedRatio == "1:1") 1f else 3f / 4f
                val screen = width.toFloat() / height
                val frameW: Float
                val frameH: Float
                if (screen < target) {
                    frameW = width.toFloat()
                    frameH = frameW / target
                } else {
                    frameH = height.toFloat()
                    frameW = frameH * target
                }
                val left = (width - frameW) / 2f
                val top = (height - frameH) / 2f
                val right = left + frameW
                val bottom = top + frameH
                canvas.drawRect(0f, 0f, width.toFloat(), top, shade)
                canvas.drawRect(0f, bottom, width.toFloat(), height.toFloat(), shade)
                canvas.drawRect(0f, top, left, bottom, shade)
                canvas.drawRect(right, top, width.toFloat(), bottom, shade)
                canvas.drawRect(left, top, right, bottom, frame)
            }
        }.apply { isClickable = false }
        root.addView(ratioMask, FrameLayout.LayoutParams(-1, -1))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(28), dp(18), dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xCC050608.toInt(), 0x00050608)
            )
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(TextView(this).apply {
            text = "NATURAL PORTRAIT"
            textSize = 15f
            setTextColor(-1)
            letterSpacing = .13f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        brand.addView(TextView(this).apply {
            text = "CAMERA  •  REAR MAIN"
            textSize = 10f
            setTextColor(0xFFCFD3DA.toInt())
            letterSpacing = .08f
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        flashButton = TextView(this).apply {
            text = "⚡ OFF"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(-1)
            setPadding(dp(15), dp(9), dp(15), dp(9))
            background = pill(0x66000000)
            setOnClickListener {
                flashEnabled = !flashEnabled
                if (::imageCapture.isInitialized) {
                    imageCapture.flashMode = if (flashEnabled) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
                }
                refreshFlashButton()
            }
        }
        header.addView(flashButton)
        top.addView(header)
        status = TextView(this).apply {
            text = "Camera ready  •  3:4"
            textSize = 11f
            setTextColor(0xFFE0E3E8.toInt())
            setPadding(0, dp(10), 0, 0)
        }
        top.addView(status)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(18), dp(18), dp(26))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00101012, 0xE6101012.toInt(), 0xF5050608.toInt())
            )
        }

        val ratioLabel = TextView(this).apply {
            text = "PHOTO RATIO"
            textSize = 10f
            letterSpacing = .12f
            setTextColor(0xFFBFC4CC.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        }
        bottom.addView(ratioLabel)
        val ratioRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        ratioButtons = listOf("1:1", "3:4", "Full").map { value ->
            TextView(this).apply {
                text = value
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(10), dp(20), dp(10))
                setOnClickListener { setRatio(value) }
                ratioRow.addView(this, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                })
            }
        }
        bottom.addView(ratioRow, LinearLayout.LayoutParams(-1, -2))

        cropOption = TextView(this).apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener {
                cropFullTo3x4 = !cropFullTo3x4
                refreshCropOption()
            }
        }
        bottom.addView(cropOption, LinearLayout.LayoutParams(-1, dp(36)))

        val zoomRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(7), 0, dp(7))
        }
        zoomButtons = listOf(1f, 2f, 3f).map { value ->
            TextView(this).apply {
                text = "${value.toInt()}x"
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(17), dp(9), dp(17), dp(9))
                setOnClickListener { setZoom(value) }
                zoomRow.addView(this, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    setMargins(dp(5), 0, dp(5), 0)
                })
            }
        }
        bottom.addView(zoomRow, LinearLayout.LayoutParams(-1, -2))

        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(5), dp(5), dp(5), 0)
        }
        val portraitColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        portraitButton = TextView(this).apply {
            text = "PORTRAIT"
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(dp(13), dp(10), dp(13), dp(10))
            setTextColor(-1)
            background = pill(0x55333333, 0x66FFFFFF)
            setOnClickListener {
                portraitEnabled = !portraitEnabled
                refreshPortraitButton()
            }
        }
        portraitColumn.addView(portraitButton)
        controls.addView(portraitColumn, LinearLayout.LayoutParams(0, -2, 1f))

        shutter = TextView(this).apply {
            text = ""
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFFFFFFF.toInt())
                setStroke(dp(5), 0x66FFFFFF)
            }
            setOnClickListener { takePhoto() }
        }
        controls.addView(shutter, LinearLayout.LayoutParams(dp(76), dp(76)).apply {
            setMargins(dp(12), 0, dp(12), 0)
        })

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        right.addView(TextView(this).apply {
            text = "HDR: ON"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(0xFFE6E8EC.toInt())
            setPadding(dp(13), dp(10), dp(13), dp(10))
            background = pill(0x55333333, 0x66FFFFFF)
            setOnClickListener {
                hdrEnabled = !hdrEnabled
                text = if (hdrEnabled) "HDR: ON" else "HDR: OFF"
                bindCamera()
            }
        })
        right.addView(TextView(this).apply {
            text = "NR + EDGE: ON"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(0xFFE6E8EC.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener {
                noiseReductionEnabled = !noiseReductionEnabled
                edgeEnhancementEnabled = noiseReductionEnabled
                text = if (noiseReductionEnabled) "NR + EDGE: ON" else "NR + EDGE: OFF"
                bindCamera()
            }
        })
        controls.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(controls)

        bottom.addView(TextView(this).apply {
            text = "Digital zoom  •  Main camera processing"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(0xFFBFC4CC.toInt())
            setPadding(0, dp(9), 0, 0)
        })
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
        refreshZoomButtons()
        refreshPortraitButton()
        refreshRatioButtons()
        refreshCropOption()
        refreshFlashButton()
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
            // Always capture from the rear main camera; portrait blur is applied after capture.
            val selector = baseSelector

            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val captureBuilder = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_4_3)
                .setTargetRotation(previewView.display?.rotation ?: Surface.ROTATION_0)

            // Use only Camera2 modes explicitly advertised by this camera.
            // Keep the vendor BOKEH extension in control when portrait mode is active.
            processingLabel = try {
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
                    if (hdrEnabled && CaptureRequest.CONTROL_SCENE_MODE_HDR in sceneModes) {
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
                    if (noiseReductionEnabled && CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY in noiseModes) {
                        extender.setCaptureRequestOption(
                            CaptureRequest.NOISE_REDUCTION_MODE,
                            CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
                        )
                    }
                    if (edgeEnhancementEnabled && CaptureRequest.EDGE_MODE_HIGH_QUALITY in edgeModes) {
                        extender.setCaptureRequestOption(
                            CaptureRequest.EDGE_MODE,
                            CaptureRequest.EDGE_MODE_HIGH_QUALITY
                        )
                    }
                    buildString {
                        append(if (hdrEnabled && CaptureRequest.CONTROL_SCENE_MODE_HDR in sceneModes) "HDR Scene" else "HDR Auto")
                        append(if (noiseReductionEnabled && CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY in noiseModes) " + HQ NR" else " + NR Auto")
                        append(if (edgeEnhancementEnabled && CaptureRequest.EDGE_MODE_HIGH_QUALITY in edgeModes) " + HQ Edge" else " + Edge Auto")
                    }
                } catch (_: Exception) {
                    "Camera HAL Auto (device modes unavailable)"
                }
            imageCapture = captureBuilder.build().also { it.flashMode = if (flashEnabled) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF }

            provider.unbindAll()
            camera = provider.bindToLifecycle(this, selector, preview, imageCapture)
            camera?.cameraControl?.setZoomRatio(zoom)
            val maxZoom = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f
            status.text = "Rear Main  •  ${maxZoom}x max  •  ${processingLabel}  •  ${selectedRatio}"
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

    private fun setRatio(value: String) {
        selectedRatio = value
        if (::ratioMask.isInitialized) ratioMask.invalidate()
        refreshRatioButtons()
        refreshCropOption()
        if (::status.isInitialized) status.text = "Rear Main  •  ${processingLabel}  •  ${selectedRatio}"
    }

    private fun refreshRatioButtons() {
        if (!::ratioButtons.isInitialized) return
        ratioButtons.forEachIndexed { index, button ->
            val active = listOf("1:1", "3:4", "Full")[index] == selectedRatio
            button.background = pill(if (active) -1 else 0x55333333, if (active) -1 else 0x44FFFFFF)
            button.setTextColor(if (active) 0xFF111111.toInt() else -1)
            button.typeface = if (active) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }
    }

    private fun refreshCropOption() {
        if (!::cropOption.isInitialized) return
        cropOption.text = if (cropFullTo3x4) "✓  Full photo → 3:4 crop  (Optional: ON)" else "＋  Full photo → 3:4 crop  (Optional: OFF)"
        cropOption.visibility = if (selectedRatio == "Full") android.view.View.VISIBLE else android.view.View.GONE
        cropOption.setTextColor(if (cropFullTo3x4) 0xFFFFFFFF.toInt() else 0xFFBFC4CC.toInt())
    }

    private fun refreshFlashButton() {
        if (!::flashButton.isInitialized) return
        flashButton.text = if (flashEnabled) "⚡ ON" else "⚡ OFF"
        flashButton.background = pill(if (flashEnabled) 0xCCFFFFFF.toInt() else 0x66000000)
        flashButton.setTextColor(if (flashEnabled) 0xFF111111.toInt() else -1)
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
        portraitButton.text = if (portraitEnabled) "Portrait Blur: ON" else "Portrait Blur: OFF"
        portraitButton.alpha = 1f
    }

    private fun takePhoto() {
        shutter.isEnabled = false
        status.text = "ছবি তোলা হচ্ছে…"
        val file = File(cacheDir, "shot_${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        imageCapture.takePicture(options, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                try {
                    saveSelectedRatio(file)
                    runOnUiThread {
                        status.text = "${selectedRatio} ছবি Gallery-তে সেভ হয়েছে"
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

    private fun saveSelectedRatio(file: File) {
        val exif = ExifInterface(file.absolutePath)
        val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val source = BitmapFactory.decodeFile(file.absolutePath) ?: error("Image decode failed")
        val oriented = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> rotate(source, 90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> rotate(source, 180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> rotate(source, 270f)
            else -> source
        }
        val bitmap = if (portraitEnabled) {
            try { portraitProcessor.applyPortraitBlur(oriented) } catch (_: Exception) { oriented }
        } else oriented
        try {
            val cropRatio = when (selectedRatio) {
                "1:1" -> 1f
                "3:4" -> 3f / 4f
                "Full" -> if (cropFullTo3x4) 3f / 4f else null
                else -> 3f / 4f
            }
            val output = if (cropRatio == null) bitmap else cropToRatio(bitmap, cropRatio)
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "NaturalPortrait_${selectedRatio.replace(":", "x")}_${System.currentTimeMillis()}.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NaturalPortraitCamera")
                    if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Gallery entry failed")
                try {
                    contentResolver.openOutputStream(uri)?.use {
                        if (!output.compress(Bitmap.CompressFormat.JPEG, 100, it)) error("JPEG encode failed")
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
                if (output !== bitmap) output.recycle()
            }
        } finally {
            if (bitmap !== oriented) bitmap.recycle()
            if (oriented !== source) oriented.recycle()
            source.recycle()
        }
    }

    private fun cropToRatio(bitmap: Bitmap, targetRatio: Float): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val currentRatio = width.toFloat() / height
        val cropWidth: Int
        val cropHeight: Int
        if (currentRatio > targetRatio) {
            cropHeight = height
            cropWidth = (height * targetRatio).toInt().coerceAtLeast(1)
        } else {
            cropWidth = width
            cropHeight = (width / targetRatio).toInt().coerceAtLeast(1)
        }
        return if (cropWidth == width && cropHeight == height) bitmap
        else Bitmap.createBitmap(bitmap, (width - cropWidth) / 2, (height - cropHeight) / 2, cropWidth, cropHeight)
    }

    private fun rotate(bitmap: Bitmap, degrees: Float): Bitmap {
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}
