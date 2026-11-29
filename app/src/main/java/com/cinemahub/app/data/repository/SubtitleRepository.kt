package com.cinemahub.app.data.repository

import android.content.Context
import com.cinemahub.app.BuildConfig
import com.cinemahub.app.data.model.SubtitleTrack
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

object SubtitleRepository {

    private val gson = Gson()

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    // Regex untuk memvalidasi timecode subtitle standar (SRT & WebVTT)
    // Format: 00:01:20,000 --> 00:01:23,000 atau 00:01:20.000 --> 00:01:23.000
    private val TIMECODE_PATTERN = Pattern.compile(
        """\d{1,2}:\d{2}:\d{2}[,\.]\d{2,3}\s*-->\s*\d{1,2}:\d{2}:\d{2}[,\.]\d{2,3}"""
    )

    /**
     * Mengambil daftar subtitle yang tersedia untuk film yang ditentukan.
     * Menggunakan validasi ID dan filter episode ketat agar tidak salah film/episode.
     */
    suspend fun getSubtitles(
        tmdbId: String,
        imdbId: String?,
        title: String,
        year: Int?
    ): List<SubtitleTrack> = withContext(Dispatchers.IO) {
        val resolvedImdbId = if (!imdbId.isNullOrBlank()) {
            imdbId
        } else {
            resolveImdbIdFromTmdb(tmdbId)
        }

        val tracks = mutableListOf<SubtitleTrack>()

        // 1. Coba fetch dari OpenSubtitles Provider (Stremio v3 integration)
        if (!resolvedImdbId.isNullOrBlank()) {
            try {
                val url = "https://opensubtitles-v3.strem.io/subtitles/movie/$resolvedImdbId.json"
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Film-Android-Player")
                    .header("Accept", "application/json")
                    .build()

                val response = okHttpClient.newCall(request).execute()
                val body = response.body?.string() ?: ""

                if (response.isSuccessful && body.isNotBlank() && body.startsWith("{")) {
                    val dto = gson.fromJson(body, StremioSubtitleResponseDto::class.java)
                    val rawSubs = dto.subtitles ?: emptyList()

                    // Filter ketat: Pastikan untuk film (bukan episode TV show)
                    val filteredSubs = rawSubs.filter {
                        (it.season == null || it.season == 0) &&
                        (it.episode == null || it.episode == 0) &&
                        !it.url.isNullOrBlank()
                    }

                    for (item in filteredSubs) {
                        val langCode = normalizeLangCode(item.lang)
                        val displayLang = getDisplayLanguage(langCode)
                        val subUrl = item.url ?: continue
                        val format = if (item.subtitleFileName?.endsWith(".vtt", ignoreCase = true) == true || subUrl.endsWith(".vtt", ignoreCase = true)) "vtt" else "srt"

                        tracks.add(
                            SubtitleTrack(
                                id = item.id ?: "${tracks.size + 1}",
                                language = langCode,
                                displayLanguage = displayLang,
                                url = subUrl,
                                format = format,
                                fileName = item.subtitleFileName
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                // Ignore and proceed to fallback
            }
        }

        // Urutkan tracks: Bahasa Indonesia paling atas, disusul Bahasa Inggris, lalu bahasa lainnya
        tracks.sortedWith(
            compareBy<SubtitleTrack> {
                when (it.language) {
                    "id" -> 0
                    "en" -> 1
                    else -> 2
                }
            }.thenBy { it.displayLanguage }
        ).distinctBy { "${it.language}_${it.displayLanguage}" }
    }

    /**
     * Mengunduh file subtitle, memvalidasi isinya untuk memastikan BUKAN raw JSON,
     * BUKAN HTML error, dan BUKAN metadata API, kemudian menyimpannya ke cache lokal.
     */
    suspend fun downloadAndValidateSubtitle(
        context: Context,
        track: SubtitleTrack
    ): File? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(track.url)
                .header("User-Agent", "Film-Android-Player")
                .header("Accept", "*/*")
                .build()

            val response = okHttpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                return@withContext null
            }

            val rawBytes = response.body?.bytes() ?: return@withContext null
            if (rawBytes.size < 30) {
                // Terlalu pendek untuk menjadi file subtitle yang valid
                return@withContext null
            }

            // Decode string dengan UTF-8 fallback
            val content = try {
                String(rawBytes, StandardCharsets.UTF_8)
            } catch (e: Exception) {
                String(rawBytes)
            }

            // 1. Validasi Keamanan & Integritas Teks:
            // Pastikan BUKAN respons JSON, HTML, atau error API teknis
            val trimmed = content.trim()
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                // Raw JSON response terdeteksi! Ditolak agar tidak ditampilkan ke layar player.
                return@withContext null
            }

            val lower = trimmed.lowercase()
            if (lower.startsWith("<!doctype") || lower.startsWith("<html") || lower.contains("<head>") || lower.contains("<body>")) {
                // Halaman web HTML atau halaman error (404/Cloudflare) terdeteksi! Ditolak.
                return@withContext null
            }

            if (lower.startsWith("error:") || lower.startsWith("404 not found") || lower.startsWith("unauthorized")) {
                // Teks error API terdeteksi! Ditolak.
                return@withContext null
            }

            // 2. Validasi Format Subtitle:
            // Harus memiliki timecode cue valid (00:00:00,000 --> 00:00:00,000) atau header WEBVTT
            val hasValidTimecode = TIMECODE_PATTERN.matcher(content).find()
            val isWebvtt = trimmed.startsWith("WEBVTT")

            if (!hasValidTimecode && !isWebvtt) {
                // Konten tidak memiliki struktur subtitle yang sah
                return@withContext null
            }

            // Simpan ke cache internal aplikasi
            val subDir = File(context.cacheDir, "subtitles")
            if (!subDir.exists()) subDir.mkdirs()

            val cleanFileName = "sub_${track.id}_${track.language}.${track.format}"
            val destFile = File(subDir, cleanFileName)

            FileOutputStream(destFile).use { fos ->
                fos.write(content.toByteArray(StandardCharsets.UTF_8))
                fos.flush()
            }

            return@withContext destFile
        } catch (e: Exception) {
            return@withContext null
        }
    }

    /**
     * Mengambil IMDb ID dari TMDB jika belum tersedia di metadata lokal
     */
    private suspend fun resolveImdbIdFromTmdb(tmdbId: String): String? {
        if (tmdbId.isBlank()) return null
        return try {
            val url = "https://api.themoviedb.org/3/movie/$tmdbId?api_key=${BuildConfig.TMDB_API_KEY}"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .build()

            val response = okHttpClient.newCall(request).execute()
            val body = response.body?.string() ?: ""
            if (response.isSuccessful && body.isNotBlank()) {
                val json = gson.fromJson(body, Map::class.java)
                json["imdb_id"] as? String
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun normalizeLangCode(rawLang: String?): String {
        return when (rawLang?.lowercase()?.trim()) {
            "ind", "id", "indonesian" -> "id"
            "eng", "en", "english" -> "en"
            "zho", "zh", "chi", "chinese" -> "zh"
            "jpn", "ja", "japanese" -> "ja"
            "kor", "ko", "korean" -> "ko"
            "spa", "es", "spanish" -> "es"
            "fra", "fr", "french" -> "fr"
            "deu", "de", "german" -> "de"
            "ara", "ar", "arabic" -> "ar"
            "rus", "ru", "russian" -> "ru"
            else -> rawLang?.take(2)?.lowercase() ?: "id"
        }
    }

    private fun getDisplayLanguage(code: String): String {
        return when (code) {
            "id" -> "Bahasa Indonesia"
            "en" -> "English"
            "zh" -> "Mandarin (中文)"
            "ja" -> "Japanese (日本語)"
            "ko" -> "Korean (한국어)"
            "es" -> "Spanish (Español)"
            "fr" -> "French (Français)"
            "de" -> "German (Deutsch)"
            "ar" -> "Arabic (العربية)"
            "ru" -> "Russian (Русский)"
            else -> "Bahasa ($code)"
        }
    }

    // DTO Internal untuk parsing respons OpenSubtitles Stremio
    private data class StremioSubtitleResponseDto(
        @SerializedName("subtitles") val subtitles: List<StremioSubItemDto>? = null
    )

    private data class StremioSubItemDto(
        @SerializedName("id") val id: String? = null,
        @SerializedName("url") val url: String? = null,
        @SerializedName("lang") val lang: String? = null,
        @SerializedName("subtitleFileName") val subtitleFileName: String? = null,
        @SerializedName("season") val season: Int? = null,
        @SerializedName("episode") val episode: Int? = null
    )
}
