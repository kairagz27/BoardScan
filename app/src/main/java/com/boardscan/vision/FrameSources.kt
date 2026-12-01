package com.boardscan.vision

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.camera.core.ImageProxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/** Use the CameraX ViewPort crop and rotate it to the same upright coordinates as PreviewView. */
fun ImageProxy.toGrayFrame(maxEdge: Int = 960): GrayFrame {
    require(maxEdge >= 2)
    val crop = cropRect
    val ratio = minOf(1f, maxEdge.toFloat() / max(crop.width(), crop.height()))
    val w = (crop.width() * ratio).roundToInt().coerceAtLeast(2)
    val h = (crop.height() * ratio).roundToInt().coerceAtLeast(2)
    val rotation = imageInfo.rotationDegrees
    val outWidth = if (rotation == 90 || rotation == 270) h else w
    val outHeight = if (rotation == 90 || rotation == 270) w else h
    val luma = planes[0]
    val source = luma.buffer.duplicate()
    val base = source.position()
    val destination = ByteArray(outWidth * outHeight)
    val sampleX = IntArray(w) { (crop.left + it * crop.width() / w) * luma.pixelStride }
    for (y in 0 until h) {
        val row = base + (crop.top + y * crop.height() / h) * luma.rowStride
        for (x in 0 until w) {
            val index = when (rotation) {
                90 -> x * h + h - 1 - y
                180 -> (h - 1 - y) * w + w - 1 - x
                270 -> (w - 1 - x) * h + y
                else -> y * w + x
            }
            destination[index] = source[row + sampleX[x]]
        }
    }
    return GrayFrame(outWidth, outHeight, destination, imageInfo.timestamp / 1_000_000)
}

fun Bitmap.toGrayFrame(timestampMs: Long, maxEdge: Int = 960): GrayFrame {
    require(maxEdge >= 2)
    val ratio = minOf(1f, maxEdge.toFloat() / max(width, height))
    val w = (width * ratio).roundToInt().coerceAtLeast(2)
    val h = (height * ratio).roundToInt().coerceAtLeast(2)
    val source = if (w != width || h != height) Bitmap.createScaledBitmap(this, w, h, true) else this
    try {
        val argb = IntArray(w * h)
        source.getPixels(argb, 0, w, 0, 0, w, h)
        val data = ByteArray(argb.size) { index ->
            val pixel = argb[index]
            val r = (pixel shr 16) and 255
            val g = (pixel shr 8) and 255
            val b = pixel and 255
            ((77 * r + 150 * g + 29 * b + 128) shr 8).toByte()
        }
        return GrayFrame(w, h, data, timestampMs)
    } finally {
        if (source !== this) source.recycle()
    }
}

object VideoFrames {
    /** Replay sampled frames through the same analyzer as CameraX, stopping if the callback returns false. */
    suspend fun read(
        context: Context,
        uri: Uri,
        intervalMs: Long = 250,
        onFrame: suspend (GrayFrame) -> Boolean,
    ): Unit = withContext(Dispatchers.IO) {
        require(intervalMs > 0)
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(context, uri)
            val duration = requireNotNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()) {
                "Cannot determine the duration of the selected video."
            }
            val rawWidth = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 960
            val rawHeight = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 540
            val rotation = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val swap = rotation == 90 || rotation == 270
            val (width, height) = if (swap) rawHeight to rawWidth else rawWidth to rawHeight
            val ratio = minOf(1f, 960f / max(width, height))
            val outputWidth = (width * ratio).roundToInt().coerceAtLeast(2)
            val outputHeight = (height * ratio).roundToInt().coerceAtLeast(2)
            var timestamp = 0L
            var framesDecoded = 0
            while (timestamp < duration) {
                ensureActive()
                val micros = timestamp * 1000
                val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    reader.getScaledFrameAtTime(micros, MediaMetadataRetriever.OPTION_CLOSEST, outputWidth, outputHeight)
                } else {
                    reader.getFrameAtTime(micros, MediaMetadataRetriever.OPTION_CLOSEST)
                }
                if (bitmap != null) {
                    val frame = try {
                        bitmap.toGrayFrame(timestamp)
                    } finally {
                        bitmap.recycle()
                    }
                    framesDecoded++
                    if (!onFrame(frame)) return@withContext Unit
                }
                timestamp += intervalMs
            }
            check(framesDecoded > 0) { "The selected video contains no readable frames." }
        } finally {
            reader.release()
        }
    }
}
