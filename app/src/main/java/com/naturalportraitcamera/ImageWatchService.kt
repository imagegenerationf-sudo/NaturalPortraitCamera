package com.naturalportraitcamera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream

class ImageWatchService : Service() {
    companion object {
        const val EXTRA_START_MILLIS = "capture_start_millis"
        private const val ACTION_SAVE_34 = "com.naturalportraitcamera.ACTION_SAVE_34"
        private const val EXTRA_PHOTO_URI = "photo_uri"
        private const val SAVE_CHANNEL_ID = "portrait_photo_save"
        private const val CHANNEL_ID = "portrait_photo_watch"
        private const val NOTIFICATION_ID = 3401
        private const val PREFS = "photo_watch_state"
        private const val KEY_START = "start_millis"
        private const val KEY_LAST_URI = "last_processed_uri"
        private const val MAX_WATCH_MS = 10 * 60 * 1000L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var startMillis = 0L
    private var lastProcessedUri: String? = null
    private var candidateUri: Uri? = null
    private var candidateSize = -1L
    private var stableChecks = 0
    private var checks = 0
    private var processing = false
    private val pendingUris = mutableSetOf<String>()

    private val checkRunnable = object : Runnable {
        override fun run() = checkForPhoto()
    }

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            if (!processing && startMillis > 0L) {
                handler.removeCallbacks(checkRunnable)
                handler.postDelayed(checkRunnable, 350)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        startMillis = prefs.getLong(KEY_START, 0L)
        lastProcessedUri = prefs.getString(KEY_LAST_URI, null)
        contentResolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }

        if (intent?.action == ACTION_SAVE_34) {
            val uriText = intent.getStringExtra(EXTRA_PHOTO_URI)
            if (!uriText.isNullOrBlank()) saveFromNotification(Uri.parse(uriText))
            return START_STICKY
        }

        val requestedStart = intent?.getLongExtra(EXTRA_START_MILLIS, 0L) ?: 0L
        if (requestedStart > 0L) {
            startMillis = requestedStart
            checks = 0
            candidateUri = null
            candidateSize = -1L
            stableChecks = 0
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putLong(KEY_START, startMillis).apply()
        } else if (startMillis == 0L) {
            startMillis = System.currentTimeMillis()
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putLong(KEY_START, startMillis).apply()
        }

        handler.removeCallbacks(checkRunnable)
        handler.post(checkRunnable)
        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            val serviceChannel = NotificationChannel(
                CHANNEL_ID, "Portrait photo monitor", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the photo watcher running."
                setShowBadge(false)
            }
            val saveChannel = NotificationChannel(
                SAVE_CHANNEL_ID, "3:4 photo save button", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Shows a Save button after a new camera photo is detected."
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(serviceChannel)
            manager.createNotificationChannel(saveChannel)
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Natural Portrait Camera")
            .setContentText("নতুন ছবি তুললে নোটিফিকেশনে 3:4 Save বাটন আসবে")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun checkForPhoto() {
        if (startMillis <= 0L || processing) return
        checks++
        val found = try { findLatestPhoto(startMillis) } catch (_: SecurityException) { null }

        if (found != null && found.first.toString() != lastProcessedUri) {
            val (uri, size) = found
            if (candidateUri == uri && candidateSize == size && size > 0L) {
                stableChecks++
            } else {
                candidateUri = uri
                candidateSize = size
                stableChecks = 1
            }

            if (stableChecks >= 3) {
                if (pendingUris.add(uri.toString())) showSaveNotification(uri)
                candidateUri = null
                candidateSize = -1L
                stableChecks = 0
            }
        } else {
            candidateUri = null
            candidateSize = -1L
            stableChecks = 0
        }

        if (System.currentTimeMillis() - startMillis >= MAX_WATCH_MS || checks >= 600) {
            stopSelf()
            return
        }
        handler.removeCallbacks(checkRunnable)
        handler.postDelayed(checkRunnable, 1000)
    }

    private fun showSaveNotification(uri: Uri) {
        val notificationId = 5000 + (uri.toString().hashCode() and 0x3fffffff)
        val actionIntent = Intent(this, ImageWatchService::class.java).apply {
            action = ACTION_SAVE_34
            putExtra(EXTRA_PHOTO_URI, uri.toString())
        }
        val pendingIntent = PendingIntent.getForegroundService(
            this, notificationId, actionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, SAVE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("ছবি তোলা হয়েছে")
            .setContentText("ছবিটি ৩:৪ অনুপাতে সেভ করতে নিচের বাটনে চাপ দিন")
            .addAction(android.R.drawable.ic_menu_save, "3:4 Save", pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(notificationId, notification)
    }

    private fun saveFromNotification(uri: Uri) {
        if (processing) {
            handler.postDelayed({ saveFromNotification(uri) }, 500)
            return
        }
        processing = true
        Thread {
            try {
                saveCroppedPhoto(uri)
                lastProcessedUri = uri.toString()
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_LAST_URI, lastProcessedUri).apply()
                pendingUris.remove(uri.toString())
                val id = 5000 + (uri.toString().hashCode() and 0x3fffffff)
                getSystemService(NotificationManager::class.java).cancel(id)
                handler.post {
                    Toast.makeText(
                        this, "৩:৪ ছবি Pictures/NaturalPortraitCamera-তে সেভ হয়েছে",
                        Toast.LENGTH_LONG
                    ).show()
                    processing = false
                    handler.removeCallbacks(checkRunnable)
                    handler.post(checkRunnable)
                }
            } catch (e: Exception) {
                handler.post {
                    Toast.makeText(
                        this, "ছবি ৩:৪ সেভ করা যায়নি: ${e.localizedMessage}",
                        Toast.LENGTH_LONG
                    ).show()
                    processing = false
                    handler.postDelayed(checkRunnable, 500)
                }
            }
        }.start()
    }

    private fun findLatestPhoto(start: Long): Pair<Uri, Long>? {
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.RELATIVE_PATH
        )
        val startSeconds = (start - 2000L).coerceAtLeast(0L) / 1000L
        val selection = "(${MediaStore.Images.Media.DATE_TAKEN} >= ? OR ${MediaStore.Images.Media.DATE_ADDED} >= ?) AND ${MediaStore.Images.Media.SIZE} > 0 AND (${MediaStore.Images.Media.RELATIVE_PATH} IS NULL OR ${MediaStore.Images.Media.RELATIVE_PATH} NOT LIKE ?)"
        val args = arrayOf(
            (start - 2000L).toString(), startSeconds.toString(),
            "Pictures/NaturalPortraitCamera/%"
        )
        contentResolver.query(
            collection, projection, selection, args,
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
                val size = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE))
                return Uri.withAppendedPath(collection, id.toString()) to size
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
        val orientation = exif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )
        val decoded = BitmapFactory.decodeFile(
            source.absolutePath,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        ) ?: error("ছবি পড়া যায়নি")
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
            val cropped = Bitmap.createBitmap(
                rotated, (rotated.width - cropWidth) / 2,
                (rotated.height - cropHeight) / 2, cropWidth, cropHeight
            )
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "NaturalPortrait_${System.currentTimeMillis()}.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NaturalPortraitCamera")
                    if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val outputUri = contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
                ) ?: error("Gallery entry তৈরি হয়নি")
                try {
                    contentResolver.openOutputStream(outputUri)?.use { out ->
                        if (!cropped.compress(Bitmap.CompressFormat.JPEG, 100, out)) {
                            error("JPEG লেখা যায়নি")
                        }
                    } ?: error("ফাইল খোলা যায়নি")
                    if (Build.VERSION.SDK_INT >= 29) {
                        val done = ContentValues().apply {
                            put(MediaStore.Images.Media.IS_PENDING, 0)
                        }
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
        Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height,
            Matrix().apply { postRotate(degrees) }, true
        )

    private fun flip(bitmap: Bitmap, horizontal: Boolean, vertical: Boolean): Bitmap =
        Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height,
            Matrix().apply {
                postScale(if (horizontal) -1f else 1f, if (vertical) -1f else 1f)
            }, true
        )

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        contentResolver.unregisterContentObserver(observer)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
