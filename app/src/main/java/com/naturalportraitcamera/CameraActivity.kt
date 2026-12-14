package com.naturalportraitcamera
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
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
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
class CameraActivity : ComponentActivity() {
 private lateinit var preview: PreviewView
 private lateinit var capture: ImageCapture
 private lateinit var executor: ExecutorService
 private var camera: Camera? = null
 private var zoom = 1f
 private lateinit var zoomButtons: List<TextView>
 private lateinit var shutter: TextView
 private lateinit var status: TextView
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 override fun onCreate(savedInstanceState:Bundle?) { super.onCreate(savedInstanceState); executor=Executors.newSingleThreadExecutor(); makeUi(); startCamera() }
 private fun makeUi() {
  val root=FrameLayout(this).apply { setBackgroundColor(0xFF08090B.toInt()) }
  preview=PreviewView(this).apply { scaleType=PreviewView.ScaleType.FILL_CENTER; implementationMode=PreviewView.ImplementationMode.COMPATIBLE }
  root.addView(preview,FrameLayout.LayoutParams(-1,-1))
  val top=LinearLayout(this).apply { orientation=1; setPadding(dp(20),dp(24),dp(20),dp(12)); setBackgroundColor(0x66000000) }
  top.addView(TextView(this).apply { text="NATURAL PORTRAIT CAMERA"; textSize=15f; setTextColor(-1); letterSpacing=.1f })
  status=TextView(this).apply { text="Rear Main Camera"; textSize=12f; setTextColor(0xFFD5D8DF.toInt()); setPadding(0,dp(5),0,0) }
  top.addView(status); root.addView(top,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
  val bottom=LinearLayout(this).apply { orientation=1; gravity=Gravity.CENTER; setPadding(dp(20),dp(16),dp(20),dp(24)); setBackgroundColor(0x88000000.toInt()) }
  val row=LinearLayout(this).apply { gravity=Gravity.CENTER }
  zoomButtons=listOf(1f,2f,3f).map { z -> TextView(this).apply {
   text="${z.toInt()}x"; textSize=16f; gravity=Gravity.CENTER; setPadding(dp(18),dp(12),dp(18),dp(12)); setTextColor(-1); setOnClickListener { setZoom(z) }
   row.addView(this,LinearLayout.LayoutParams(0,dp(48),1f).apply { setMargins(dp(5),0,dp(5),0) })
  } }
  bottom.addView(row,LinearLayout.LayoutParams(-1,-2))
  shutter=TextView(this).apply { text="●"; textSize=38f; gravity=Gravity.CENTER; setTextColor(-1); setOnClickListener { takePhoto() } }
  bottom.addView(shutter,LinearLayout.LayoutParams(-1,dp(86)))
  bottom.addView(TextView(this).apply { text="ডিজিটাল জুম • 3:4 Photo Save"; textSize=11f; gravity=Gravity.CENTER; setTextColor(0xFFD5D8DF.toInt()) })
  root.addView(bottom,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM)); setContentView(root); refreshButtons()
 }
 private fun startCamera() {
  val future=ProcessCameraProvider.getInstance(this)
  future.addListener({
   try {
    val provider=future.get()
    val p=Preview.Builder().build().also { it.surfaceProvider=preview.surfaceProvider }
    capture=ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_4_3).setTargetRotation(Surface.ROTATION_0).build()
    provider.unbindAll()
    camera=provider.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,p,capture)
    setZoom(1f)
    val max=camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f
    status.text="Rear Main Camera • Max ${max}x"
   } catch(e:Exception) { Toast.makeText(this,"ক্যামেরা চালু হয়নি: ${e.localizedMessage}",Toast.LENGTH_LONG).show() }
  },ContextCompat.getMainExecutor(this))
 }
 private fun setZoom(z:Float) {
  val s=camera?.cameraInfo?.zoomState?.value ?: return
  zoom=z.coerceIn(s.minZoomRatio,kotlin.math.min(s.maxZoomRatio,3f))
  camera?.cameraControl?.setZoomRatio(zoom); refreshButtons()
 }
 private fun refreshButtons() {
  if(!::zoomButtons.isInitialized) return
  val max=camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 3f
  zoomButtons.forEachIndexed { i,b -> val active=zoom.toInt()==i+1; b.setBackgroundColor(if(active) -1 else 0x55333333); b.setTextColor(if(active) 0xFF111111.toInt() else -1); b.alpha=if(i+1==1 || max>=i+1) 1f else .35f }
 }
 private fun takePhoto() {
  shutter.isEnabled=false; status.text="ছবি তোলা হচ্ছে…"
  val file=File(cacheDir,"shot_${System.currentTimeMillis()}.jpg")
  capture.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(),executor,object:ImageCapture.OnImageSavedCallback {
   override fun onImageSaved(result:ImageCapture.OutputFileResults) {
    try { save3x4(file); runOnUiThread { status.text="3:4 ছবি সেভ হয়েছে"; Toast.makeText(this@CameraActivity,"Gallery-তে ছবি সেভ হয়েছে",Toast.LENGTH_SHORT).show(); shutter.isEnabled=true } }
    catch(e:Exception) { runOnUiThread { status.text="Save failed"; Toast.makeText(this@CameraActivity,e.localizedMessage ?: "Save failed",Toast.LENGTH_LONG).show(); shutter.isEnabled=true } }
    finally { file.delete() }
   }
   override fun onError(e:ImageCaptureException) { runOnUiThread { status.text="Capture failed"; Toast.makeText(this@CameraActivity,e.message ?: "Capture failed",Toast.LENGTH_LONG).show(); shutter.isEnabled=true }; file.delete() }
  })
 }
 private fun save3x4(file:File) {
  val exif=ExifInterface(file.absolutePath)
  val o=exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL)
  val src=BitmapFactory.decodeFile(file.absolutePath) ?: error("Image decode failed")
  val bmp=when(o) { ExifInterface.ORIENTATION_ROTATE_90->rotate(src,90f); ExifInterface.ORIENTATION_ROTATE_180->rotate(src,180f); ExifInterface.ORIENTATION_ROTATE_270->rotate(src,270f); else->src }
  try {
   val w=bmp.width; val h=bmp.height; val ratio=3f/4f
   val cw:Int; val ch:Int
   if(w.toFloat()/h>ratio) { ch=h; cw=(h*ratio).toInt() } else { cw=w; ch=(w/ratio).toInt() }
   val crop=Bitmap.createBitmap(bmp,(w-cw)/2,(h-ch)/2,cw,ch)
   try {
    val values=ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME,"NaturalPortrait_${System.currentTimeMillis()}.jpg"); put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg"); put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/NaturalPortraitCamera"); if(Build.VERSION.SDK_INT>=29) put(MediaStore.Images.Media.IS_PENDING,1) }
    val uri=contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values) ?: error("Gallery insert failed")
    try {
     contentResolver.openOutputStream(uri)?.use { if(!crop.compress(Bitmap.CompressFormat.JPEG,100,it)) error("JPEG encode failed") } ?: error("Output stream failed")
     if(Build.VERSION.SDK_INT>=29) contentResolver.update(uri,ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING,0) },null,null)
    } catch(e:Exception) { contentResolver.delete(uri,null,null); throw e }
   } finally { if(crop!==bmp) crop.recycle() }
  } finally { if(bmp!==src) bmp.recycle(); src.recycle() }
 }
 private fun rotate(b:Bitmap,d:Float)=Bitmap.createBitmap(b,0,0,b.width,b.height,Matrix().apply { postRotate(d) },true)
 override fun onDestroy() { if(::executor.isInitialized) executor.shutdown(); super.onDestroy() }
}
