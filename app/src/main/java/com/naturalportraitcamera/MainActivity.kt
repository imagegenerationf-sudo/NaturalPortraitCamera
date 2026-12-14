package com.naturalportraitcamera
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
class MainActivity : ComponentActivity() {
 private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
  if (ok) openCamera() else Toast.makeText(this, "ক্যামেরা চালাতে Camera permission প্রয়োজন।", Toast.LENGTH_LONG).show()
 }
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera()
  else permission.launch(Manifest.permission.CAMERA)
 }
 private fun openCamera() { startActivity(Intent(this, CameraActivity::class.java)); finish() }
}
