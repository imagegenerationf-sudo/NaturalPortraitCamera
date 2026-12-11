package com.naturalportraitcamera

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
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
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    private var captureStartedAt: Long? = null
    private var checkingCapture = false
    private val handler = Handler(Looper.getMainLooper())
    private var attempts = 0

    @Composable
    private fun NaturalCameraScreen() {
        val context = LocalContext.current
        var busy by remember { mutableStateOf(false) }

        val permissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) openSamsungCamera()
            else Toast.makeText(context, "নতুন ছবি শনাক্ত করতে Photos permission প্রয়োজন", Toast.LENGTH_LONG).show()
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
                        "Samsung Camera-তে Portrait Mode নির্বাচন করে ছবি তুলুন। ফিরে এলেই নতুন ছবিটি নিজে থেকে খুঁজে 3:4 করে সেভ হবে।",
                        color = Color(0xFFB8BBC3), fontSize = 14.sp, lineHeight = 22.sp
                    )
                    Spacer(Modifier.height(32.dp))
                    Button(
                        onClick = {
                            if (busy || captureStartedAt != null) return@Button
                            busy = true
                            val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
                            if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) {
                                openSamsungCamera()
                            } else {
                                permissionLauncher.launch(permission)
                            }
                            busy = false
                        },
                        enabled = !busy && captureStartedAt == null,
                        modifier = Modifier.fillMaxWidth().height(58.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                    ) {
                        Text("Samsung Camera খুলুন", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("ছবি তুলে এই অ্যাপে ফিরে আসুন — বাকিটা অটো", color = Color(0xFF8F939D), fontSize = 12.sp)
                }
                Text("SAMSUNG PORTRAIT  •  AUTO 3:4 SAVE", color = Color(0xFF8F939D), fontSize = 9.sp, letterSpacing = 1.sp)
            }
        }
    }

    private fun openSamsungCamera() {
        val launchIntent = packageManager.getLaunchIntentForPackage("com.sec.android.app.camera")
            ?: Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        captureStartedAt = System.currentTimeMillis()
        attempts = 0
        try {
            startActivity(launchIntent)
        } catch (e: Exception) {
            captureStartedAt = null
            Toast.makeText(this, "Samsung Camera চালু করা যায়নি", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { NaturalCameraScreen() } }
    }

    override fun onResume() {
        super.onResume()
        if (captureStartedAt != null && !checkingCapture) {
            checkingCapture = true
            attempts = 0
            handler.postDelayed({ findAndProcessNewPhoto() }, 900)
        }
    }

    private fun findAndProcessNewPhoto() {
        val start = captureStartedAt ?: run { checkingCapture = false; return }
        attempts++
        val photo = try { findLatestPhoto(start) } catch (_: SecurityException) { null }
        if (photo != null) {
            captureStartedAt = null
            checkingCapture = false
            try {
                saveCroppedPhoto(photo)
                Toast.makeText(this, "নতুন ছবি 3:4 করে Gallery-তে সেভ হয়েছে", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "ছবি প্রসেস করা যায়নি: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        } else if (attempts < 12) {
            handler.postDelayed({ findAndProcessNewPhoto() }, 700)
        } else {
            checkingCapture = false
            captureStartedAt = null
            Toast.makeText(this, "নতুন ছবি পাওয়া যায়নি। Samsung Camera-তে ছবি তুলে আবার অ্যাপে ফিরুন।", Toast.LENGTH_LONG).show()
        }
    }

    private fun findLatestPhoto(startMillis: Long): Uri? {
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED
        )
        val selection = "${MediaStore.Images.Media.DATE_TAKEN} >= ? OR ${MediaStore.Images.Media.DATE_ADDED} >= ?"
        val args = arrayOf((startMillis - 5000L).toString(), ((startMillis - 5000L) / 1000L).toString())
        contentResolver.query(
            collection, projection, selection, args,
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
                return Uri.withAppendedPath(collection, id.toString())
            }
        }
        return null
    }

    private fun saveCroppedPhoto(uri: Uri) {
        val source = File(cacheDir, "portrait_source_${System.currentTimeMillis()}.jpg")
        try {
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(source).use { output -> input.copyTo(output) }
            } ?: error("ছবির ফাইল পড়া যায়নি")
            saveCroppedPhoto(source)
        } finally {
            source.delete()
        }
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
                }
                val outputUri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Gallery entry তৈরি হয়নি")
                try {
                    contentResolver.openOutputStream(outputUri)?.use { out ->
                        if (!cropped.compress(Bitmap.CompressFormat.JPEG, 100, out)) error("JPEG লেখা যায়নি")
                    } ?: error("ফাইল খোলা যায়নি")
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
