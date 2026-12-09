package com.cinemahub.app.data.api

import android.net.Uri
import java.util.Locale

/**
 * Konfigurasi terpusat untuk endpoint OmegaTech MovieBox-pro.
 * Semua parameter query, timeout, dan helper format ukuran dikelola di satu tempat.
 */
object OmegaTechConfig {

    const val BASE_URL = "https://api.omegatech.app/"
    const val ENDPOINT_PATH = "api/movie/MovieBox-pro"
    const val FULL_ENDPOINT_URL = "${BASE_URL}${ENDPOINT_PATH}"

    const val CONNECT_TIMEOUT_SEC = 15L
    const val READ_TIMEOUT_SEC = 25L
    const val WRITE_TIMEOUT_SEC = 15L

    const val ACTION_HOME = "home"
    const val ACTION_TRENDING = "trending"
    const val ACTION_SEARCH = "search"
    const val ACTION_DETAIL = "detail"
    const val ACTION_RECOMMEND = "recommend"
    const val ACTION_DOWNLOAD = "download"
    const val ACTION_SOURCES = "sources"

    // Header resmi untuk CDN directUrl yang dikembalikan OmegaTech MovieBox-pro
    const val CDN_REFERER = "https://movieboxapp.in/"
    const val CDN_ORIGIN = "https://movieboxapp.in"
    const val PLAYER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36"

    /**
     * Mem-parsing nilai resolusi baik berbentuk angka ("1080") maupun string berakhiran p ("1080p", "2160p").
     */
    fun parseResolutionInt(rawResolution: String?, rawQuality: String? = null): Int {
        val fromRes = Regex("(\\d{3,4})")
            .find(rawResolution.orEmpty())
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
        if (fromRes != null && fromRes > 0) return fromRes

        val fromQuality = Regex("(\\d{3,4})")
            .find(rawQuality.orEmpty())
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
        if (fromQuality != null && fromQuality > 0) return fromQuality

        return 720
    }

    /**
     * Membangun URL query action=download secara dinamis tanpa hardcode subjectId/detailPath.
     */
    fun buildDownloadQueryUrl(
        subjectId: String,
        detailPath: String,
        season: Int = 0,
        episode: Int = 0
    ): String {
        return Uri.parse(FULL_ENDPOINT_URL).buildUpon()
            .appendQueryParameter("action", ACTION_DOWNLOAD)
            .appendQueryParameter("subjectId", subjectId)
            .appendQueryParameter("detailPath", detailPath)
            .appendQueryParameter("se", season.toString())
            .appendQueryParameter("ep", episode.toString())
            .build()
            .toString()
    }

    /**
     * Mengubah string byte size (contoh: "990699827") menjadi label terbaca ("944.8 MB" / "2.83 GB").
     */
    fun formatByteSize(rawSize: String?): String {
        val bytes = rawSize?.trim()?.toLongOrNull() ?: return ""
        if (bytes <= 0L) return ""

        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0

        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            else -> String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
        }
    }
}
