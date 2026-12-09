package com.cinemahub.app.data.repository

import com.cinemahub.app.core.analytics.AnalyticsManager
import com.cinemahub.app.data.api.OmegaTechClient
import com.cinemahub.app.data.api.OmegaTechConfig
import com.cinemahub.app.data.api.StreamApiService
import com.cinemahub.app.data.mapper.OmegaTechParser
import com.cinemahub.app.data.model.StreamResponse
import com.cinemahub.app.data.model.VideoQualityStream
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * StreamRepository dengan strategi Waterfall + Cooldown multi-API:
 * 1. API Utama (OmegaTech MovieBox-pro: action=download -> action=sources, termasuk resolusi judul otomatis).
 * 2. API Cadangan 1 (MovieBox H5 Direct Endpoint: play/download).
 * 3. API Cadangan 2 (Endpoint agregator /api/stream berbasis title, year, tmdb_id).
 * Pesan ke pengguna dijaga netral tanpa menyebut nama provider/backend.
 */
object StreamRepository {

    private const val CACHE_TTL_MS = 20 * 60 * 1000L // 20 menit
    private const val COOLDOWN_MS = 3 * 60 * 1000L // 3 menit saat 403/429

    private data class CachedStream(
        val response: StreamResponse,
        val expiresAt: Long
    )

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val streamCache = ConcurrentHashMap<String, CachedStream>()
    private val inFlightRequests = ConcurrentHashMap<String, Deferred<StreamResponse>>()

    @Volatile
    private var primaryCooldownUntilMs: Long = 0L

    private val fastFallbackHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    private fun isPrimaryInCooldown(): Boolean = System.currentTimeMillis() < primaryCooldownUntilMs

    private fun buildCacheKey(
        subjectId: String,
        detailPath: String,
        season: Int,
        episode: Int,
        title: String?
    ): String {
        val idPart = subjectId.ifBlank { title.orEmpty().lowercase() }
        val pathPart = detailPath.ifBlank { OmegaTechParser.toSlug(title.orEmpty()) }
        return "${idPart}_${pathPart}_s${season}_e${episode}"
    }

    fun getCachedStream(
        subjectId: String,
        detailPath: String,
        season: Int = 0,
        episode: Int = 0,
        title: String? = null
    ): StreamResponse? {
        if (subjectId.isBlank() && title.isNullOrBlank()) return null
        val key = buildCacheKey(subjectId, detailPath, season, episode, title)
        val cached = streamCache[key] ?: return null
        if (System.currentTimeMillis() > cached.expiresAt) {
            streamCache.remove(key)
            return null
        }
        return cached.response
    }

    /**
     * Prefetch stream & daftar resolusi MP4/HLS secara non-blocking di background saat halaman detail dibuka.
     */
    fun prefetchStream(
        subjectId: String,
        detailPath: String,
        season: Int = 0,
        episode: Int = 0,
        title: String? = null,
        year: Int? = null
    ) {
        if (subjectId.isBlank() && title.isNullOrBlank()) return
        if (getCachedStream(subjectId, detailPath, season, episode, title) != null) return

        val key = buildCacheKey(subjectId, detailPath, season, episode, title)
        inFlightRequests.computeIfAbsent(key) {
            repoScope.async {
                try {
                    resolveStreamWaterfall(key, subjectId, detailPath, season, episode, title, year)
                } finally {
                    inFlightRequests.remove(key)
                }
            }
        }
    }

    suspend fun getStreamForMedia(
        subjectId: String,
        detailPath: String,
        season: Int = 0,
        episode: Int = 0,
        title: String? = null,
        year: Int? = null
    ): StreamResponse = withContext(Dispatchers.IO) {
        val cleanId = subjectId.trim()
        val cleanPath = detailPath.trim()
        val cleanTitle = title?.trim().orEmpty()

        if (cleanId.isBlank() && cleanTitle.isBlank()) {
            return@withContext StreamResponse(
                success = false,
                statusCode = 400,
                message = "Data film belum lengkap untuk memutar video."
            )
        }

        getCachedStream(cleanId, cleanPath, season, episode, cleanTitle)?.let { return@withContext it }

        val key = buildCacheKey(cleanId, cleanPath, season, episode, cleanTitle)
        val deferred = inFlightRequests.computeIfAbsent(key) {
            repoScope.async {
                try {
                    resolveStreamWaterfall(key, cleanId, cleanPath, season, episode, cleanTitle, year)
                } finally {
                    inFlightRequests.remove(key)
                }
            }
        }
        deferred.await()
    }

    private suspend fun resolveStreamWaterfall(
        cacheKey: String,
        subjectId: String,
        detailPath: String,
        season: Int,
        episode: Int,
        title: String?,
        year: Int?
    ): StreamResponse {
        var resolvedId = subjectId
        var resolvedPath = detailPath

        // Resolusi otomatis jika film berasal dari katalog TMDB (belum punya detailPath)
        if (resolvedPath.isBlank() && !title.isNullOrBlank() && !isPrimaryInCooldown()) {
            val matched = resolvePrimaryTargetByTitle(title, year)
            if (matched != null) {
                resolvedId = matched.first
                resolvedPath = matched.second
            }
        }

        // 1. API Utama (OmegaTech: action=download -> action=sources)
        var lastAttempt: StreamResponse? = null
        if (!isPrimaryInCooldown() && resolvedId.isNotBlank() && resolvedPath.isNotBlank()) {
            val primaryAttempt = fetchFromPrimaryApi(
                subjectId = resolvedId,
                detailPath = resolvedPath,
                season = season,
                episode = episode,
                title = title,
                year = year
            )
            if (primaryAttempt.hasPlayableStream()) {
                streamCache[cacheKey] = CachedStream(primaryAttempt, System.currentTimeMillis() + CACHE_TTL_MS)
                return primaryAttempt
            }
            lastAttempt = primaryAttempt
        }

        // 2. API Cadangan 1 (Direct H5 endpoint)
        if (resolvedId.isNotBlank() && resolvedPath.isNotBlank()) {
            val h5Attempt = fetchFromH5Backup(
                subjectId = resolvedId,
                detailPath = resolvedPath,
                season = season,
                episode = episode,
                title = title,
                year = year
            )
            if (h5Attempt.hasPlayableStream()) {
                streamCache[cacheKey] = CachedStream(h5Attempt, System.currentTimeMillis() + CACHE_TTL_MS)
                return h5Attempt
            }
        }

        // 3. API Cadangan 2 (Agregator /api/stream berbasis title, year, tmdb_id)
        if (!title.isNullOrBlank()) {
            val aggregatorAttempt = fetchFromStreamAggregator(
                title = title,
                year = year,
                tmdbId = subjectId,
                season = season,
                episode = episode
            )
            if (aggregatorAttempt.hasPlayableStream()) {
                streamCache[cacheKey] = CachedStream(aggregatorAttempt, System.currentTimeMillis() + CACHE_TTL_MS)
                return aggregatorAttempt
            }
        }

        return lastAttempt ?: StreamResponse(
            success = false,
            statusCode = 404,
            subjectId = resolvedId,
            detailPath = resolvedPath,
            season = season,
            episode = episode,
            message = "Video belum tersedia untuk judul ini saat ini. Coba lagi beberapa saat."
        )
    }

    private suspend fun resolvePrimaryTargetByTitle(title: String, year: Int?): Pair<String, String>? {
        return try {
            val searchRes = OmegaTechClient.api.search(query = title, page = 1)
            if (searchRes.code() == 403 || searchRes.code() == 429) {
                primaryCooldownUntilMs = System.currentTimeMillis() + COOLDOWN_MS
                return null
            }
            val items = searchRes.body()?.data?.allSubjects().orEmpty()
                .filter { !it.isPornographic && !it.subjectId.isNullOrBlank() && !it.title.isNullOrBlank() }
            if (items.isEmpty()) return null

            val best = items.firstOrNull { sub ->
                val titleMatch = sub.title.equals(title, ignoreCase = true)
                val yearMatch = year == null || year <= 0 || sub.releaseDate?.startsWith(year.toString()) == true
                titleMatch && yearMatch
            } ?: items.firstOrNull { it.title.equals(title, ignoreCase = true) }
                ?: items.first()

            val sid = best.subjectId!!.trim()
            val path = best.detailPath?.trim()?.takeIf { it.isNotBlank() }
                ?: OmegaTechParser.toSlug(best.title ?: title)
            if (sid.isNotBlank() && path.isNotBlank()) sid to path else null
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun fetchFromPrimaryApi(
        subjectId: String,
        detailPath: String,
        season: Int,
        episode: Int,
        title: String?,
        year: Int?
    ): StreamResponse {
        val downloadAttempt = executeSinglePrimaryAction(
            useSourcesAction = false,
            subjectId = subjectId,
            detailPath = detailPath,
            season = season,
            episode = episode,
            title = title,
            year = year
        )
        if (downloadAttempt.hasPlayableStream()) return downloadAttempt
        if (isPrimaryInCooldown()) return downloadAttempt

        val sourcesAttempt = executeSinglePrimaryAction(
            useSourcesAction = true,
            subjectId = subjectId,
            detailPath = detailPath,
            season = season,
            episode = episode,
            title = title,
            year = year
        )
        if (sourcesAttempt.hasPlayableStream()) return sourcesAttempt
        if (isPrimaryInCooldown()) return sourcesAttempt

        val altSeason = if (season == 0 && episode == 0) 1 else if (season == 1 && episode == 1) 0 else -1
        if (altSeason >= 0) {
            val altAttempt = executeSinglePrimaryAction(
                useSourcesAction = false,
                subjectId = subjectId,
                detailPath = detailPath,
                season = altSeason,
                episode = altSeason,
                title = title,
                year = year
            )
            if (altAttempt.hasPlayableStream()) return altAttempt

            val altSourcesAttempt = executeSinglePrimaryAction(
                useSourcesAction = true,
                subjectId = subjectId,
                detailPath = detailPath,
                season = altSeason,
                episode = altSeason,
                title = title,
                year = year
            )
            if (altSourcesAttempt.hasPlayableStream()) return altSourcesAttempt
        }

        return if (!sourcesAttempt.message.isNullOrBlank()) sourcesAttempt else downloadAttempt
    }

    private suspend fun executeSinglePrimaryAction(
        useSourcesAction: Boolean,
        subjectId: String,
        detailPath: String,
        season: Int,
        episode: Int,
        title: String?,
        year: Int?
    ): StreamResponse {
        return try {
            val httpRes = if (useSourcesAction) {
                OmegaTechClient.api.getSources(
                    subjectId = subjectId,
                    detailPath = detailPath,
                    season = season,
                    episode = episode
                )
            } else {
                OmegaTechClient.api.getDownload(
                    subjectId = subjectId,
                    detailPath = detailPath,
                    season = season,
                    episode = episode
                )
            }

            if (httpRes.code() == 403 || httpRes.code() == 429) {
                primaryCooldownUntilMs = System.currentTimeMillis() + COOLDOWN_MS
                return StreamResponse(
                    success = false,
                    statusCode = httpRes.code(),
                    subjectId = subjectId,
                    detailPath = detailPath,
                    season = season,
                    episode = episode,
                    message = "Server video sedang sibuk. Mencoba jalur cadangan..."
                )
            }

            if (!httpRes.isSuccessful) {
                return StreamResponse(
                    success = false,
                    statusCode = httpRes.code(),
                    subjectId = subjectId,
                    detailPath = detailPath,
                    season = season,
                    episode = episode,
                    message = "Sumber video belum merespons (HTTP ${httpRes.code()}). Coba lagi nanti."
                )
            }

            OmegaTechParser.parseDownloadResponse(
                dto = httpRes.body(),
                title = title,
                year = year
            )
        } catch (_: SocketTimeoutException) {
            StreamResponse(
                success = false,
                statusCode = 408,
                subjectId = subjectId,
                detailPath = detailPath,
                season = season,
                episode = episode,
                message = "Koneksi ke server video timeout. Periksa jaringan Anda lalu coba lagi."
            )
        } catch (_: UnknownHostException) {
            StreamResponse(
                success = false,
                statusCode = 0,
                subjectId = subjectId,
                detailPath = detailPath,
                season = season,
                episode = episode,
                message = "Tidak dapat menjangkau server video. Pastikan internet aktif."
            )
        } catch (_: Exception) {
            StreamResponse(
                success = false,
                statusCode = 0,
                subjectId = subjectId,
                detailPath = detailPath,
                season = season,
                episode = episode,
                message = "Gagal memuat video. Silakan coba lagi."
            )
        }
    }

    private fun fetchFromH5Backup(
        subjectId: String,
        detailPath: String,
        season: Int,
        episode: Int,
        title: String?,
        year: Int?
    ): StreamResponse {
        return try {
            val url = "https://h5.aoneroom.com/wefeed-h5-bff/web/subject/play?subjectId=$subjectId&se=$season&ep=$episode&detailPath=$detailPath"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", OmegaTechConfig.PLAYER_USER_AGENT)
                .header("Referer", "https://h5.aoneroom.com/spa/videoPlayPage/movies/${detailPath}-$subjectId")
                .header("Origin", "https://h5.aoneroom.com")
                .header("Accept", "application/json")
                .build()

            fastFallbackHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return StreamResponse(success = false, statusCode = resp.code)
                }
                val bodyStr = resp.body?.string().orEmpty()
                if (bodyStr.isBlank()) return StreamResponse(success = false, statusCode = 204)

                val root = JsonParser.parseString(bodyStr).asJsonObject
                val data = root.getAsJsonObject("data") ?: return StreamResponse(success = false)
                val streamsArr = data.getAsJsonArray("streams") ?: data.getAsJsonArray("hls")
                    ?: return StreamResponse(success = false)

                val parsedQualities = mutableListOf<VideoQualityStream>()
                for (el in streamsArr) {
                    val obj = el.asJsonObject
                    val streamUrl = obj.get("url")?.asString?.trim().orEmpty()
                    if (streamUrl.isBlank()) continue
                    val resStr = obj.get("resolutions")?.asString
                        ?: obj.get("resolution")?.asString
                        ?: "720p"
                    val resInt = OmegaTechConfig.parseResolutionInt(resStr)
                    val format = if (streamUrl.contains(".m3u8", ignoreCase = true)) "hls" else "mp4"
                    parsedQualities.add(
                        VideoQualityStream(
                            quality = "${resInt}p",
                            resolution = resInt,
                            format = format,
                            streamUrl = streamUrl,
                            downloadUrl = streamUrl,
                            directUrl = streamUrl
                        )
                    )
                }

                if (parsedQualities.isEmpty()) return StreamResponse(success = false)
                val sorted = parsedQualities.sortedByDescending { it.resolution }
                val best = sorted.first()
                StreamResponse(
                    success = true,
                    statusCode = 200,
                    subjectId = subjectId,
                    detailPath = detailPath,
                    season = season,
                    episode = episode,
                    isMovie = season == 0 && episode == 0,
                    title = title,
                    year = year?.toString(),
                    primaryStreamUrl = best.streamUrl,
                    primaryStreamType = best.format,
                    bestQualityUrl = best.streamUrl,
                    qualities = sorted
                )
            }
        } catch (_: Exception) {
            StreamResponse(success = false)
        }
    }

    private suspend fun fetchFromStreamAggregator(
        title: String,
        year: Int?,
        tmdbId: String?,
        season: Int,
        episode: Int
    ): StreamResponse {
        return try {
            val baseUrl = AnalyticsManager.getActiveBaseUrl().trimEnd('/') + "/"
            val api = Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(fastFallbackHttp)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(StreamApiService::class.java)

            val res = api.getStream(title = title, year = year, tmdbId = tmdbId)
            if (res.hasPlayableStream()) {
                res.copy(season = season, episode = episode)
            } else {
                StreamResponse(success = false)
            }
        } catch (_: Exception) {
            StreamResponse(success = false)
        }
    }

    suspend fun getOmegaStream(
        title: String,
        subjectId: String,
        detailPath: String,
        season: Int = 0,
        episode: Int = 0,
        forceRefresh: Boolean = false
    ): StreamResponse {
        if (forceRefresh && (subjectId.isNotBlank() || title.isNotBlank())) {
            streamCache.remove(buildCacheKey(subjectId.trim(), detailPath.trim(), season, episode, title))
        }
        return getStreamForMedia(
            subjectId = subjectId,
            detailPath = detailPath,
            season = season,
            episode = episode,
            title = title
        )
    }

    fun parseDownloadResponse(
        dto: com.cinemahub.app.data.dto.OmegaDownloadResponseDto?,
        fallbackTitle: String = ""
    ): StreamResponse = OmegaTechParser.parseDownloadResponse(dto = dto, title = fallbackTitle)

    fun clearCache() {
        streamCache.clear()
    }
}
