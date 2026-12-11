package com.naturalportraitcamera

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.File

class MainActivity : ComponentActivity() {
    @Composable
    private fun NaturalCameraScreen() {
        val context = LocalContext.current
        var pendingPhoto by remember { mutableStateOf<File?>(null) }
        var processing by remember { mutableStateOf(false) }

        val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            val photo = pendingPhoto
            if (success && photo != null && photo.exists() && photo.length() > 0L) {
                processing = true
                try {
                    saveCroppedPhoto(photo)
                    Toast.makeText(context, "3:4 ছবি Gallery-তে সেভ হয়েছে", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(context, "ছবি সেভ করা যায়নি: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                } finally {
                    photo.delete()
                    pendingPhoto = null
                    processing = false
                }
            } else {
                photo?.delete()
                pendingPhoto = null
                Toast.makeText(context, "ছবি তোলা বাতিল হয়েছে", Toast.LENGTH_SHORT).show()
            }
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
                    Text("Samsung Camera ব্যবহার করুন", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "ফোকাস, HDR, ব্লার ও ছবির সব প্রসেসিং আপনার ফোনের আসল Camera অ্যাপ করবে। আমরা শুধু ছবিটি 3:4 অনুপাতে Crop করে সেভ করব।",
                        color = Color(0xFFB8BBC3), fontSize = 14.sp, lineHeight = 22.sp
                    )
                    Spacer(Modifier.height(32.dp))
                    Button(
                        onClick = {
                            if (processing || pendingPhoto != null) return@Button
                            try {
                                val file = File(cacheDir, "samsung_camera_${System.currentTimeMillis()}.jpg")
                                pendingPhoto = file
                                val uri = FileProvider.getUriForFile(
                                    this@MainActivity,
                                    "${packageName}.fileprovider",
                                    file
                                )
                                cameraLauncher.launch(uri)
                            } catch (e: Exception) {
                                pendingPhoto?.delete()
                                pendingPhoto = null
                                Toast.makeText(context, "Samsung Camera চালু করা যায়নি: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                            }
                        },
                        enabled = !processing && pendingPhoto == null,
                        modifier = Modifier.fillMaxWidth().height(58.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                    ) {
                        Text(if (processing) "ছবি প্রসেস হচ্ছে..." else "Samsung Camera খুলুন", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("ছবি তোলার পর স্বয়ংক্রিয়ভাবে 3:4 সেভ হবে", color = Color(0xFF8F939D), fontSize = 12.sp)
                }
                Text("ORIGINAL CAMERA PROCESSING  •  3:4 SAVE", color = Color(0xFF8F939D), fontSize = 9.sp, letterSpacing = 1.sp)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                NaturalCameraScreen()
            }
        }
    }

    private fun saveCroppedPhoto(source: File) {
        val exif = ExifInterface(source.absolutePath)
        val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val decoded = BitmapFactory.decodeFile(source.absolutePath, options) ?: error("ছবি পড়া যায়নি")
        val rotated = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> rotate(decoded, 90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> rotate(decoded, 180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> rotate(decoded, 270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> flip(decoded, true, false)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> flip(decoded, false, true)
            else -> decoded
        }

        try {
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

            try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "NaturalPortrait_${System.currentTimeMillis()}.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NaturalPortraitCamera")
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Gallery entry তৈরি হয়নি")
                try {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        if (!cropped.compress(Bitmap.CompressFormat.JPEG, 100, out)) error("JPEG লেখা যায়নি")
                    } ?: error("ফাইল খোলা যায়নি")
                } catch (e: Exception) {
                    contentResolver.delete(uri, null, null)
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
