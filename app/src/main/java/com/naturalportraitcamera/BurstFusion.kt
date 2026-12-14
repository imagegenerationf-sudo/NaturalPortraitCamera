package com.naturalportraitcamera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * Conservative JPEG burst fusion.
 * Aligns small previews using integer translation, then averages only pixels
 * that agree with the reference. Moving/occluded pixels keep the reference,
 * reducing ghosting. Output dimensions remain those of the camera JPEG.
 */
internal object BurstFusion {
    fun fuse(jpegs: List<ByteArray>): ByteArray? {
        if (jpegs.size < 2) return null
        val baseOptions = BitmapFactory.Options().apply { inMutable = true }
        val base = BitmapFactory.decodeByteArray(jpegs[0], 0, jpegs[0].size, baseOptions) ?: return null
        try {
            for (index in 1 until jpegs.size) {
                val frame = BitmapFactory.decodeByteArray(jpegs[index], 0, jpegs[index].size) ?: continue
                try {
                    if (frame.width != base.width || frame.height != base.height) continue
                    val shift = findShift(base, frame)
                    fuseFrame(base, frame, shift.first, shift.second)
                } finally {
                    frame.recycle()
                }
            }
            return ByteArrayOutputStream().use { stream ->
                if (!base.compress(Bitmap.CompressFormat.JPEG, 98, stream)) null else stream.toByteArray()
            }
        } finally {
            base.recycle()
        }
    }

    private fun findShift(reference: Bitmap, frame: Bitmap): Pair<Int, Int> {
        val scale = 8
        val rw = (reference.width / scale).coerceAtLeast(1)
        val rh = (reference.height / scale).coerceAtLeast(1)
        val a = Bitmap.createScaledBitmap(reference, rw, rh, true)
        val b = Bitmap.createScaledBitmap(frame, rw, rh, true)
        try {
            val ap = IntArray(rw * rh)
            val bp = IntArray(rw * rh)
            a.getPixels(ap, 0, rw, 0, 0, rw, rh)
            b.getPixels(bp, 0, rw, 0, 0, rw, rh)
            var bestX = 0
            var bestY = 0
            var bestError = Long.MAX_VALUE
            val step = 7
            for (dy in -3..3) for (dx in -3..3) {
                var error = 0L
                var count = 0
                var y = 5
                while (y < rh - 5) {
                    var x = 5
                    while (x < rw - 5) {
                        val p = ap[y * rw + x]
                        val q = bp[(y + dy) * rw + x + dx]
                        val lp = (((p shr 16) and 255) * 3 + ((p shr 8) and 255) * 6 + (p and 255)) / 10
                        val lq = (((q shr 16) and 255) * 3 + ((q shr 8) and 255) * 6 + (q and 255)) / 10
                        error += abs(lp - lq)
                        count++
                        x += step
                    }
                    y += step
                }
                if (count > 0 && error / count < bestError) {
                    bestError = error / count
                    bestX = dx
                    bestY = dy
                }
            }
            return Pair(bestX * scale, bestY * scale)
        } finally {
            a.recycle()
            b.recycle()
        }
    }

    private fun fuseFrame(base: Bitmap, frame: Bitmap, shiftX: Int, shiftY: Int) {
        val width = base.width
        val height = base.height
        val refRow = IntArray(width)
        val frameRow = IntArray(width)
        val outRow = IntArray(width)
        for (y in 0 until height) {
            base.getPixels(refRow, 0, width, 0, y, width, 1)
            val fy = (y + shiftY).coerceIn(0, height - 1)
            frame.getPixels(frameRow, 0, width, 0, fy, width, 1)
            for (x in 0 until width) {
                val fx = (x + shiftX).coerceIn(0, width - 1)
                val p = refRow[x]
                val q = frameRow[fx]
                val pr = (p shr 16) and 255; val pg = (p shr 8) and 255; val pb = p and 255
                val qr = (q shr 16) and 255; val qg = (q shr 8) and 255; val qb = q and 255
                val lumP = (pr * 3 + pg * 6 + pb) / 10
                val lumQ = (qr * 3 + qg * 6 + qb) / 10
                if (abs(lumP - lumQ) <= 34) {
                    outRow[x] = (0xFF shl 24) or
                        (((pr + qr) / 2) shl 16) or
                        (((pg + qg) / 2) shl 8) or
                        ((pb + qb) / 2)
                } else outRow[x] = p
            }
            base.setPixels(outRow, 0, width, 0, y, width, 1)
        }
    }
}