package com.naturalportraitcamera

import android.Manifest
import android.content.ContentValues
import android.database.ContentObserver
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    @Composable
    private fun NaturalCameraScreen() {
        val context = LocalContext.current
        var busy by remember { mutableStateOf(false) }

        val permissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { result ->
            val fullAccess = if (Build.VERSION.SDK_INT >= 33) {
                result[Manifest.permission.READ_MEDIA_IMAGES] == true ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
            } else {
                result[Manifest.permission.READ_EXTERNAL_STORAGE] == true ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            }
            if (fullAccess) openSamsungCamera()
            else Toast.makeText(context, "স্বয়ংক্রিয়ভাবে নতুন ছবি খুঁজতে Photos and videos-এ Allow all access দিন।", Toast.LENGTH_LONG).show()
            busy = false
        }

        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF101114)) {
            Column(
                modifier = Modifier.fillMaxSize().padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(36.dp))
                    Text("NATURAL", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                    Text("PORTRAIT CAMERA", color = Color(0xFFB8BBC3), fontSize = 11.sp, letterSpacing = 2.sp)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Samsung Portrait Camera", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Samsung-এর আসল Portrait Mode-এ ছবি তুলুন—এতে ফোনের নিজস্ব Portrait blur ও ক্যামেরার প্রসেসিং অক্ষত থাকবে। Portrait Mode-এ 2x না থাকলে 1x-এই ছবি তুলুন; এই অ্যাপ জোর করে জুম বা কৃত্রিম blur যোগ করবে না। ছবি তোলার পর নোটিফিকেশনের 3:4 Save বাটনে চাপ দিন।",
                        color = Color(0xFFB8BBC3), fontSize = 14.sp, lineHeight = 22.sp
                    )
                    Spacer(Modifier.height(32.dp))
                    Button(
                        onClick = {
                            if (busy) return@Button
                            busy = true
                            val permissions = when {
                                Build.VERSION.SDK_INT >= 34 -> arrayOf(
                                    Manifest.permission.READ_MEDIA_IMAGES,
                                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                                    Manifest.permission.POST_NOTIFICATIONS
                                )
                                Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.POST_NOTIFICATIONS)
                                else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                            }
                            val needed = permissions.filter {
                                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                            }
                            if (needed.isEmpty()) {
                                busy = false
                                openSamsungCamera()
                            } else {
                                permissionLauncher.launch(needed.toTypedArray())
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().height(58.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                    ) {
                        Text(if (busy) "অনুমতি যাচাই হচ্ছে..." else "Samsung Camera খুলুন", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("ছবি তোলার পর নোটিফিকেশনে 3:4 Save চাপুন", color = Color(0xFF8F939D), fontSize = 12.sp)
                }
                Text("SAMSUNG PORTRAIT  •  MANUAL 3:4 SAVE", color = Color(0xFF8F939D), fontSize = 9.sp, letterSpacing = 1.sp)
            }
        }
    }

    private fun openSamsungCamera() {
        val launchIntent = packageManager.getLaunchIntentForPackage("com.sec.android.app.camera")
            ?: Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        val serviceIntent = Intent(this, ImageWatchService::class.java).apply {
            putExtra(ImageWatchService.EXTRA_START_MILLIS, System.currentTimeMillis())
        }
        try {
            androidx.core.content.ContextCompat.startForegroundService(this, serviceIntent)
            startActivity(launchIntent)
        } catch (e: Exception) {
            Toast.makeText(this, "ক্যামেরা বা অটো-সেভ সার্ভিস চালু করা যায়নি: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { NaturalCameraScreen() } }
    }

    private fun saveCroppedPhoto(source: File) {
        val exif = ExifInterface(source.absolutePath)
        val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val decoded = BitmapFactory.decodeFile(source.absolutePath, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: error("ছবি পড়া যায়নি")
        val rotated = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> rotate(decoded, 90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> rotate(decoded, 180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> rotate(decoded, 270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> flip(decoded, true, false)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> flip(decoded, false, true)
            else -> decoded
        }
        try {
            val ratio = 3f / 4f
            val sourceRatio = rotated.width.toFloat() / rotated.height.toFloat()
            val cropWidth: Int
            val cropHeight: Int
            if (sourceRatio > ratio) {
                cropHeight = rotated.height
                cropWidth = (cropHeight * ratio).toInt()
            } else {
                cropWidth = rotated.width
                cropHeight = (cropWidth / ratio).toInt()
            }
            val cropped = Bitmap.createBitmap(rotated, (rotated.width - cropWidth) / 2, (rotated.height - cropHeight) / 2, cropWidth, cropHeight)
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "NaturalPortrait_${System.currentTimeMillis()}.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NaturalPortraitCamera")
                    if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val outputUri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Gallery entry তৈরি হয়নি")
                try {
                    contentResolver.openOutputStream(outputUri)?.use { out ->
                        if (!cropped.compress(Bitmap.CompressFormat.JPEG, 100, out)) error("JPEG লেখা যায়নি")
                    } ?: error("ফাইল খোলা যায়নি")
                    if (Build.VERSION.SDK_INT >= 29) {
                        val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                        contentResolver.update(outputUri, done, null, null)
                    }
                } catch (e: Exception) {
                    contentResolver.delete(outputUri, null, null)
                    throw e
                }
            } finally {
                if (cropped !== rotated) cropped.recycle()
            }
        } finally {
            if (rotated !== decoded) rotated.recycle()
            decoded.recycle()
        }
    }

    private fun rotate(bitmap: Bitmap, degrees: Float): Bitmap =
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)

    private fun flip(bitmap: Bitmap, horizontal: Boolean, vertical: Boolean): Bitmap =
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply {
            postScale(if (horizontal) -1f else 1f, if (vertical) -1f else 1f)
        }, true)
}
