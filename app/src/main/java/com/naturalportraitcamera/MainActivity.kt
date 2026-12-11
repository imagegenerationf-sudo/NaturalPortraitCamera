package com.naturalportraitcamera

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Bundle
import android.provider.MediaStore
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.min

class MainActivity : ComponentActivity() {
    private lateinit var cameraExecutor: ExecutorService

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraExecutor = Executors.newSingleThreadExecutor()
        setContent { NaturalCameraScreen() }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
    }

    @Composable
    private fun NaturalCameraScreen() {
        val context = LocalContext.current
        var hasPermission by remember {
            mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        }
        val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            hasPermission = it
        }
        var previewView by remember { mutableStateOf<PreviewView?>(null) }
        var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
        var camera by remember { mutableStateOf<Camera?>(null) }
        var flashEnabled by remember { mutableStateOf(false) }
        var zoom by remember { mutableFloatStateOf(1f) }
        var capturing by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
        }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (hasPermission) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PreviewView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            previewView = this
                            val providerFuture = ProcessCameraProvider.getInstance(ctx)
                            providerFuture.addListener({
                                val provider = providerFuture.get()
                                val preview = Preview.Builder().build().also { it.surfaceProvider = surfaceProvider }
                                val capture = ImageCapture.Builder()
                                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                                    .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                                    .build()
                                try {
                                    provider.unbindAll()
                                    camera = provider.bindToLifecycle(
                                        this@MainActivity,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview,
                                        capture
                                    )
                                    imageCapture = capture
                                } catch (e: Exception) {
                                    Toast.makeText(ctx, "Camera চালু করা যায়নি: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                        }
                    }
                )
                LaunchedEffect(flashEnabled, imageCapture) {
                    imageCapture?.flashMode = if (flashEnabled) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
                }
                LaunchedEffect(zoom, camera) {
                    camera?.cameraControl?.setZoomRatio(zoom)
                }

                Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 28.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("NATURAL", color = Color.White, fontSize = 16.sp, letterSpacing = 2.sp)
                        Text("PORTRAIT CAMERA", color = Color.White.copy(alpha = .8f), fontSize = 11.sp, letterSpacing = 1.sp)
                        TextButton(onClick = { flashEnabled = !flashEnabled }) {
                            Text(if (flashEnabled) "FLASH ON" else "FLASH OFF", color = Color.White)
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf(1f, 2f, 3f).forEach { factor ->
                                TextButton(onClick = { zoom = factor }) {
                                    Text(if (zoom == factor) "${factor.toInt()}×" else "${factor.toInt()}×", color = if (zoom == factor) Color.White else Color.White.copy(alpha = .65f), fontSize = 17.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.size(54.dp))
                            Button(
                                onClick = {
                                    val capture = imageCapture ?: return@Button
                                    if (capturing) return@Button
                                    capturing = true
                                    val raw = File(cacheDir, "capture_${System.currentTimeMillis()}.jpg")
                                    val options = ImageCapture.OutputFileOptions.Builder(raw).build()
                                    capture.takePicture(options, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
                                        override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                            runOnUiThread {
                                                try {
                                                    saveCroppedPhoto(raw)
                                                    Toast.makeText(context, "ছবি Gallery-তে সেভ হয়েছে", Toast.LENGTH_SHORT).show()
                                                } catch (e: Exception) {
                                                    Toast.makeText(context, "ছবি সেভ করা যায়নি: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                                                } finally {
                                                    raw.delete()
                                                    capturing = false
                                                }
                                            }
                                        }
                                        override fun onError(exception: ImageCaptureException) {
                                            runOnUiThread {
                                                capturing = false
                                                Toast.makeText(context, "ছবি তোলা যায়নি: ${exception.message}", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    })
                                },
                                enabled = !capturing,
                                shape = CircleShape,
                                modifier = Modifier.size(76.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                contentPadding = PaddingValues(0.dp)
                            ) { Box(Modifier.size(62.dp).background(Color.White, CircleShape)) }
                            Text("3:4", color = Color.White, fontSize = 14.sp, modifier = Modifier.width(54.dp))
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("MAIN CAMERA  •  NATURAL LOOK", color = Color.White.copy(alpha = .8f), fontSize = 10.sp, letterSpacing = 1.sp)
                    }
                }
            } else {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("ক্যামেরা ব্যবহারের অনুমতি প্রয়োজন", color = Color.White)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) { Text("অনুমতি দিন") }
                }
            }
        }
    }

    private fun saveCroppedPhoto(source: File) {
        val exif = ExifInterface(source.absolutePath)
        val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val decoded = BitmapFactory.decodeFile(source.absolutePath) ?: error("ছবি পড়া যায়নি")
        val rotated = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> rotate(decoded, 90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> rotate(decoded, 180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> rotate(decoded, 270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> flip(decoded, true, false)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> flip(decoded, false, true)
            else -> decoded
        }
        val targetRatio = 3f / 4f
        val sourceRatio = rotated.width.toFloat() / rotated.height.toFloat()
        val cropWidth: Int
        val cropHeight: Int
        if (sourceRatio > targetRatio) {
            cropHeight = rotated.height
            cropWidth = (cropHeight * targetRatio).toInt()
        } else {
            cropWidth = rotated.width
            cropHeight = (cropWidth / targetRatio).toInt()
        }
        val x = (rotated.width - cropWidth) / 2
        val y = (rotated.height - cropHeight) / 2
        val cropped = Bitmap.createBitmap(rotated, x, y, cropWidth, cropHeight)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "NaturalPortrait_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NaturalPortraitCamera")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("Gallery entry তৈরি হয়নি")
        contentResolver.openOutputStream(uri)?.use { out ->
            if (!cropped.compress(Bitmap.CompressFormat.JPEG, 98, out)) error("JPEG লেখা যায়নি")
        } ?: error("ফাইল খোলা যায়নি")
        if (cropped !== rotated) cropped.recycle()
        if (rotated !== decoded) rotated.recycle()
        decoded.recycle()
    }

    private fun rotate(bitmap: Bitmap, degrees: Float): Bitmap =
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)

    private fun flip(bitmap: Bitmap, horizontal: Boolean, vertical: Boolean): Bitmap =
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postScale(if (horizontal) -1f else 1f, if (vertical) -1f else 1f) }, true)
}
