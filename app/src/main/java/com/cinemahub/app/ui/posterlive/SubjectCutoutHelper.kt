package com.cinemahub.app.ui.posterlive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Helper dekode foto ter-orientasi + hapus background otomatis menggunakan ML Kit Selfie Segmentation.
 */
object SubjectCutoutHelper {

    suspend fun decodeScaledBitmap(context: Context, uri: Uri, maxDim: Int = 1280): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val source = ImageDecoder.createSource(context.contentResolver, uri)
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val w = info.size.width
                        val h = info.size.height
                        val longest = max(w, h)
                        if (longest > maxDim) {
                            val scale = maxDim.toFloat() / longest.toFloat()
                            decoder.setTargetSize(
                                (w * scale).roundToInt().coerceAtLeast(1),
                                (h * scale).roundToInt().coerceAtLeast(1)
                            )
                        }
                    }
                } else {
                    val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    } ?: return@withContext null
                    scaleDownIfNeeded(raw, maxDim)
                }
            } catch (_: Exception) {
                null
            }
        }

    private fun scaleDownIfNeeded(src: Bitmap, maxDim: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxDim) return src.copy(Bitmap.Config.ARGB_8888, false)
        val scale = maxDim.toFloat() / longest.toFloat()
        val w = (src.width * scale).roundToInt().coerceAtLeast(1)
        val h = (src.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    /**
     * Menghapus background di sekitar subjek/karakter. Jika subjek tidak terdeteksi (< 2.5% area),
     * mengembalikan foto asli agar tidak menghasilkan gambar kosong.
     */
    suspend fun removeBackground(source: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        val soft = if (source.config != Bitmap.Config.ARGB_8888 || !source.isMutable) {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            source
        }

        val maskData = runCatching { segmentMask(soft) }.getOrNull() ?: return@withContext soft
        val (maskWidth, maskHeight, confidences) = maskData
        if (maskWidth <= 0 || maskHeight <= 0 || confidences.size < maskWidth * maskHeight) {
            return@withContext soft
        }

        var fgCount = 0
        for (c in confidences) {
            if (c >= 0.45f) fgCount++
        }
        val fgRatio = fgCount.toFloat() / confidences.size.toFloat()
        if (fgRatio < 0.025f) {
            return@withContext soft
        }

        val w = soft.width
        val h = soft.height
        val pixels = IntArray(w * h)
        soft.getPixels(pixels, 0, w, 0, 0, w, h)

        val sx = maskWidth.toFloat() / w.toFloat()
        val sy = maskHeight.toFloat() / h.toFloat()

        for (y in 0 until h) {
            val my = (y * sy).toInt().coerceIn(0, maskHeight - 1)
            val maskRow = my * maskWidth
            val pixelRow = y * w
            for (x in 0 until w) {
                val mx = (x * sx).toInt().coerceIn(0, maskWidth - 1)
                val conf = confidences[maskRow + mx]
                val alphaRatio = ((conf - 0.30f) / 0.45f).coerceIn(0f, 1f)
                val idx = pixelRow + x
                val c = pixels[idx]
                val newAlpha = ((Color.alpha(c) * alphaRatio).roundToInt()).coerceIn(0, 255)
                pixels[idx] = (newAlpha shl 24) or (c and 0x00FFFFFF)
            }
        }

        Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private data class MaskResult(val width: Int, val height: Int, val buffer: FloatArray)

    private suspend fun segmentMask(bitmap: Bitmap): MaskResult? =
        suspendCancellableCoroutine { cont ->
            val options = SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .enableRawSizeMask()
                .build()
            val segmenter = Segmentation.getClient(options)
            val input = InputImage.fromBitmap(bitmap, 0)

            segmenter.process(input)
                .addOnSuccessListener { mask ->
                    val buf = mask.buffer
                    val w = mask.width
                    val h = mask.height
                    val arr = FloatArray(w * h)
                    var i = 0
                    while (buf.hasRemaining() && i < arr.size) {
                        arr[i++] = buf.float
                    }
                    segmenter.close()
                    if (cont.isActive) cont.resume(MaskResult(w, h, arr))
                }
                .addOnFailureListener {
                    segmenter.close()
                    if (cont.isActive) cont.resume(null)
                }
        }
}
