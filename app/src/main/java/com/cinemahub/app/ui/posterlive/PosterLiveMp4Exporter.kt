package com.cinemahub.app.ui.posterlive

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Mengekspor Poster Live ke file MP4 (1080x1920, 30fps, 10 detik) langsung ke Galeri Movies/CinemaHub secara gratis.
 */
object PosterLiveMp4Exporter {

    private const val TARGET_WIDTH = 1080
    private const val TARGET_HEIGHT = 1920
    private const val FALLBACK_WIDTH = 720
    private const val FALLBACK_HEIGHT = 1280
    private const val FPS = 30
    private const val DURATION_SECONDS = 10
    private const val TOTAL_FRAMES = FPS * DURATION_SECONDS // 300 frames

    data class ExportResult(
        val uri: Uri?,
        val displayName: String,
        val width: Int,
        val height: Int
    )

    suspend fun exportToGallery(
        context: Context,
        state: PosterLiveRenderer.RenderState,
        onProgress: (Int) -> Unit
    ): ExportResult = withContext(Dispatchers.Default) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "CinemaHub_PosterLive_$stamp.mp4"
        val tempFile = File(context.cacheDir, fileName)
        if (tempFile.exists()) tempFile.delete()

        val (width, height) = try {
            encodeVideo(tempFile, TARGET_WIDTH, TARGET_HEIGHT, state, onProgress)
            TARGET_WIDTH to TARGET_HEIGHT
        } catch (_: Exception) {
            if (tempFile.exists()) tempFile.delete()
            encodeVideo(tempFile, FALLBACK_WIDTH, FALLBACK_HEIGHT, state, onProgress)
            FALLBACK_WIDTH to FALLBACK_HEIGHT
        }

        val savedUri = saveTempMp4ToGallery(context, tempFile, fileName)
        tempFile.delete()
        onProgress(100)
        ExportResult(savedUri, fileName, width, height)
    }

    private fun encodeVideo(
        outFile: File,
        width: Int,
        height: Int,
        state: PosterLiveRenderer.RenderState,
        onProgress: (Int) -> Unit
    ) {
        val bitRate = if (width >= 1080) 8_000_000 else 4_500_000
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = codec.createInputSurface()
            codec.start()

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) codec.signalEndOfInputStream()
                while (true) {
                    val status = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        status == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                        }
                        status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (muxerStarted) throw IllegalStateException("Format changed twice")
                            trackIndex = muxer!!.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        status >= 0 -> {
                            val encoded = codec.getOutputBuffer(status)
                            if (encoded != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && muxerStarted) {
                                encoded.position(bufferInfo.offset)
                                encoded.limit(bufferInfo.offset + bufferInfo.size)
                                muxer!!.writeSampleData(trackIndex, encoded, bufferInfo)
                            }
                            codec.releaseOutputBuffer(status, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                break
                            }
                        }
                    }
                }
            }

            for (frame in 0 until TOTAL_FRAMES) {
                drainEncoder(false)
                val canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    inputSurface.lockHardwareCanvas()
                } else {
                    inputSurface.lockCanvas(null)
                }
                try {
                    val progress = frame.toFloat() / TOTAL_FRAMES.toFloat()
                    PosterLiveRenderer.drawFrame(canvas, width, height, state, progress)
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }
                if (frame % 6 == 0) {
                    val pct = ((frame.toFloat() / TOTAL_FRAMES.toFloat()) * 95f).toInt().coerceIn(1, 95)
                    onProgress(pct)
                }
            }

            drainEncoder(true)
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            try { codec.release() } catch (_: Exception) {}
            try { inputSurface?.release() } catch (_: Exception) {}
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    private fun saveTempMp4ToGallery(context: Context, tempFile: File, fileName: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/CinemaHub")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(tempFile).use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } else {
            val moviesDir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_MOVIES),
                "CinemaHub"
            ).apply { if (!exists()) mkdirs() }
            val dest = File(moviesDir, fileName)
            tempFile.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
            Uri.fromFile(dest)
        }
    }
}
