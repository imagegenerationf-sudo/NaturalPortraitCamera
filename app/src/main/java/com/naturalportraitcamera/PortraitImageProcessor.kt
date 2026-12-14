package com.naturalportraitcamera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.util.concurrent.TimeUnit
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Optional on-device person segmentation and natural background blur.
 * If the model fails for any reason, the original camera image is returned unchanged.
 */
class PortraitImageProcessor {
    private val segmenter: Segmenter by lazy {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
        Segmentation.getClient(options)
    }

    fun applyPortraitBlur(source: Bitmap): Bitmap {
        val mask = Tasks.await(
            segmenter.process(InputImage.fromBitmap(source, 0)),
            25,
            TimeUnit.SECONDS
        )
        val maskBuffer = mask.buffer.duplicate().order(ByteOrder.nativeOrder())
        val maskWidth = mask.width
        val maskHeight = mask.height
        if (maskWidth <= 0 || maskHeight <= 0) return source

        // A reduced-resolution copy gives a soft, low-cost optical-style background blur.
        val smallW = max(1, source.width / 12)
        val smallH = max(1, source.height / 12)
        val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        val blurred = Bitmap.createScaledBitmap(small, source.width, source.height, true)
        if (small !== source) small.recycle()

        val originalPixels = IntArray(source.width * source.height)
        val blurredPixels = IntArray(source.width * source.height)
        source.getPixels(originalPixels, 0, source.width, 0, 0, source.width, source.height)
        blurred.getPixels(blurredPixels, 0, source.width, 0, 0, source.width, source.height)

        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val result = IntArray(originalPixels.size)
        val scaleX = maskWidth.toFloat() / source.width
        val scaleY = maskHeight.toFloat() / source.height
        for (y in 0 until source.height) {
            val my = min(maskHeight - 1, (y * scaleY).toInt())
            for (x in 0 until source.width) {
                val mx = min(maskWidth - 1, (x * scaleX).toInt())
                val index = y * source.width + x
                val maskIndex = my * maskWidth + mx
                val confidence = if (maskIndex * 4 + 4 <= maskBuffer.limit()) maskBuffer.getFloat(maskIndex * 4).coerceIn(0f, 1f) else 0f
                val t = ((confidence - 0.22f) / 0.55f).coerceIn(0f, 1f)
                val foreground = t * t * (3f - 2f * t)
                val bg = blurredPixels[index]
                val fg = originalPixels[index]
                val inv = 1f - foreground
                val a = (((fg ushr 24) and 255) * foreground + ((bg ushr 24) and 255) * inv).toInt()
                val r = (((fg ushr 16) and 255) * foreground + ((bg ushr 16) and 255) * inv).toInt()
                val g = (((fg ushr 8) and 255) * foreground + ((bg ushr 8) and 255) * inv).toInt()
                val b = ((fg and 255) * foreground + (bg and 255) * inv).toInt()
                result[index] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        output.setPixels(result, 0, source.width, 0, 0, source.width, source.height)
        blurred.recycle()
        return output
    }

    fun close() {
        if (this::class.java.isInstance(this)) {
            try { segmenter.close() } catch (_: Exception) { }
        }
    }
}
