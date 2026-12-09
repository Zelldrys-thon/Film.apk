package com.cinemahub.app.data.model

import com.cinemahub.app.data.api.OmegaTechConfig
import com.google.gson.annotations.SerializedName
import java.io.Serializable

/**
 * Representasi satu kualitas stream & unduhan MP4 dari OmegaTech MovieBox-pro.
 */
data class VideoQualityStream(
    val quality: String,
    val resolution: Int,
    val format: String = "mp4",
    val sizeBytes: Long = 0L,
    val readableSize: String = "",
    val streamUrl: String,
    val downloadUrl: String,
    val directUrl: String? = null
) : Serializable {

    fun displayLabel(): String {
        return if (readableSize.isNotBlank()) {
            "$quality • ${format.uppercase()} ($readableSize)"
        } else {
            "$quality • ${format.uppercase()}"
        }
    }

    /**
     * Urutan kandidat URL pemutaran untuk kualitas ini:
     * 1. directUrl CDN (lebih cepat & tahan jika tunnel proxy.omegatech.app sedang 530)
     * 2. streamUrl proxy.omegatech.app (cadangan otomatis jika directUrl kosong/kadaluarsa)
     */
    fun playbackCandidates(): List<String> {
        return listOfNotNull(
            directUrl?.trim()?.takeIf { it.isNotBlank() },
            streamUrl.trim().takeIf { it.isNotBlank() }
        ).distinct()
    }

    /**
     * URL terbaik untuk unduhan MP4 via DownloadManager.
     */
    fun preferredDownloadUrl(): String {
        return directUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: downloadUrl.trim().takeIf { it.isNotBlank() }
            ?: streamUrl.trim()
    }
}

/**
 * Subtitle bawaan dari respons action=download OmegaTech.
 */
data class OmegaSubtitleItem(
    val id: String,
    val language: String,
    val displayLanguage: String,
    val url: String
) : Serializable

/**
 * Respons stream & unduhan terstruktur berbasis OmegaTech MovieBox-pro.
 */
data class StreamResponse(
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("statusCode") val statusCode: Int = 0,
    @SerializedName("source") val source: String? = null,
    @SerializedName("subjectId") val subjectId: String = "",
    @SerializedName("detailPath") val detailPath: String = "",
    @SerializedName("season") val season: Int = 0,
    @SerializedName("episode") val episode: Int = 0,
    @SerializedName("isMovie") val isMovie: Boolean = true,
    @SerializedName("title") val title: String? = null,
    @SerializedName("year") val year: String? = null,
    @SerializedName("primaryStreamUrl") val primaryStreamUrl: String? = null,
    @SerializedName("primaryStreamType") val primaryStreamType: String? = "mp4",
    @SerializedName("bestQualityUrl") val bestQualityUrl: String? = null,
    @SerializedName("qualities") val qualities: List<VideoQualityStream> = emptyList(),
    @SerializedName("subtitles") val subtitles: List<OmegaSubtitleItem> = emptyList(),
    @SerializedName("servers") val servers: List<StreamServer> = emptyList(),
    @SerializedName("message") val message: String? = null
) : Serializable {

    /**
     * Memilih kualitas video sesuai preferensi pengguna dan batas resolusi (misal 720p untuk Free, 1080p untuk VIP),
     * dengan fallback otomatis ke kualitas tertinggi yang tersedia atau bestQualityUrl.
     */
    fun pickPreferredQuality(
        preferredResolution: Int? = null,
        maxAllowedResolution: Int = Int.MAX_VALUE
    ): VideoQualityStream? {
        if (qualities.isEmpty()) {
            val fallbackUrl = bestQualityUrl?.takeIf { it.isNotBlank() }
                ?: primaryStreamUrl?.takeIf { it.isNotBlank() }
                ?: return null
            return VideoQualityStream(
                quality = "Auto",
                resolution = 720,
                format = "mp4",
                sizeBytes = 0L,
                readableSize = "",
                streamUrl = fallbackUrl,
                downloadUrl = fallbackUrl
            )
        }

        val sorted = qualities.sortedByDescending { it.resolution }
        val allowed = sorted.filter { it.resolution <= maxAllowedResolution }.ifEmpty { listOf(sorted.last()) }

        if (preferredResolution != null) {
            allowed.firstOrNull { it.resolution == preferredResolution }?.let { return it }
            allowed.firstOrNull { it.resolution <= preferredResolution }?.let { return it }
        }

        return allowed.firstOrNull() ?: sorted.firstOrNull()
    }

    fun hasPlayableStream(): Boolean {
        return success && (qualities.isNotEmpty() || !bestQualityUrl.isNullOrBlank() || !primaryStreamUrl.isNullOrBlank())
    }

    companion object {
        fun formatSize(rawSize: String?): String = OmegaTechConfig.formatByteSize(rawSize)
    }
}

data class StreamServer(
    @SerializedName("name") val name: String = "",
    @SerializedName("url") val url: String = "",
    @SerializedName("type") val type: String = "mp4"
) : Serializable
