package com.cinemahub.app.core.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.cinemahub.app.data.api.OmegaTechConfig
import com.cinemahub.app.data.model.VideoQualityStream

/**
 * Pengelola unduhan video MP4 resmi menggunakan Android DownloadManager.
 * Menyimpan file ke folder Downloads/CinemaHub dengan notifikasi progres bawaan sistem.
 */
object VideoDownloadManager {

    data class EnqueueResult(
        val success: Boolean,
        val downloadId: Long = -1L,
        val fileName: String = "",
        val message: String = ""
    )

    fun enqueueDownload(
        context: Context,
        title: String,
        qualityStream: VideoQualityStream,
        season: Int = 0,
        episode: Int = 0
    ): EnqueueResult {
        val targetUrl = qualityStream.preferredDownloadUrl()
        if (targetUrl.isBlank()) {
            return EnqueueResult(false, message = "Tautan unduhan tidak tersedia.")
        }

        return try {
            val sanitizedTitle = title
                .replace(Regex("[^a-zA-Z0-9\\s._-]"), "")
                .trim()
                .replace(Regex("\\s+"), "_")
                .take(48)
                .ifBlank { "CinemaHub_Video" }

            val episodeSuffix = if (season > 0 && episode > 0) {
                String.format("_S%02dE%02d", season, episode)
            } else {
                ""
            }
            val ext = qualityStream.format.lowercase().ifBlank { "mp4" }
            val fileName = "${sanitizedTitle}${episodeSuffix}_${qualityStream.quality}.$ext"

            val displayTitle = if (season > 0 && episode > 0) {
                "$title S${season}E${episode} (${qualityStream.quality})"
            } else {
                "$title (${qualityStream.quality})"
            }

            val sizeNote = qualityStream.readableSize.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""
            val request = DownloadManager.Request(Uri.parse(targetUrl)).apply {
                setTitle(displayTitle)
                setDescription("Mengunduh video MP4$sizeNote")
                setMimeType("video/mp4")
                addRequestHeader("Referer", OmegaTechConfig.CDN_REFERER)
                addRequestHeader("Origin", OmegaTechConfig.CDN_ORIGIN)
                addRequestHeader("User-Agent", OmegaTechConfig.PLAYER_USER_AGENT)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(false)
                setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    "CinemaHub/$fileName"
                )
            }

            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val id = dm.enqueue(request)
            EnqueueResult(
                success = true,
                downloadId = id,
                fileName = fileName,
                message = "Unduhan dimulai: $displayTitle (cek panel notifikasi)"
            )
        } catch (e: Exception) {
            EnqueueResult(
                success = false,
                message = "Gagal memulai unduhan: ${e.localizedMessage ?: "Izin/penyimpanan tidak tersedia"}"
            )
        }
    }
}
