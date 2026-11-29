package com.cinemahub.app.data.repository

import com.cinemahub.app.BuildConfig
import com.cinemahub.app.core.analytics.AnalyticsManager
import com.cinemahub.app.data.api.StreamApiService
import com.cinemahub.app.data.model.StreamResponse
import com.cinemahub.app.data.model.StreamServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object StreamRepository {

    private const val CACHE_TTL_MS = 20 * 60 * 1000L // 20 menit

    private data class CachedStream(
        val response: StreamResponse,
        val expiresAt: Long
    )

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val streamCache = ConcurrentHashMap<String, CachedStream>()
    private val inFlightRequests = ConcurrentHashMap<String, Deferred<StreamResponse>>()

    // Fast-fail timeout: jika backend lokal/cloud tidak terjangkau, segera beralih ke fallback tanpa lag 12 detik
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(3500, TimeUnit.MILLISECONDS)
        .writeTimeout(2500, TimeUnit.MILLISECONDS)
        .addInterceptor(
            HttpLoggingInterceptor().apply {
                level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
            }
        )
        .build()

    @Volatile
    private var cachedBaseUrl: String? = null

    @Volatile
    private var cachedService: StreamApiService? = null

    private fun getStreamService(): StreamApiService {
        val activeUrl = AnalyticsManager.getActiveBaseUrl().trim()
        val resolvedBase = (if (activeUrl.isNotBlank()) activeUrl else BuildConfig.BACKEND_URL).let {
            if (it.endsWith("/")) it else "$it/"
        }

        val currentService = cachedService
        if (currentService != null && cachedBaseUrl == resolvedBase) {
            return currentService
        }

        return synchronized(this) {
            val recheck = cachedService
            if (recheck != null && cachedBaseUrl == resolvedBase) {
                recheck
            } else {
                val created = Retrofit.Builder()
                    .baseUrl(resolvedBase)
                    .client(okHttpClient)
                    .addConverterFactory(GsonConverterFactory.create())
                    .build()
                    .create(StreamApiService::class.java)
                cachedBaseUrl = resolvedBase
                cachedService = created
                created
            }
        }
    }

    private fun buildCacheKey(tmdbId: String?, title: String): String {
        return if (!tmdbId.isNullOrBlank()) "tmdb_$tmdbId" else "title_${title.lowercase()}"
    }

    /**
     * Ambil stream dari cache memori secara instan (0 ms) jika masih berlaku.
     */
    fun getCachedStreamServers(tmdbId: String?, title: String = ""): StreamResponse? {
        val key = buildCacheKey(tmdbId, title)
        val cached = streamCache[key] ?: return null
        if (System.currentTimeMillis() > cached.expiresAt) {
            streamCache.remove(key)
            return null
        }
        return cached.response
    }

    /**
     * Prefetch daftar server stream di latar belakang (non-blocking) saat halaman detail film dibuka.
     * Ketika pengguna menekan tombol "Tonton Film", server sudah siap secara instan!
     */
    fun prefetchStreamServers(title: String, year: Int?, tmdbId: String?) {
        if (getCachedStreamServers(tmdbId, title) != null) return
        val key = buildCacheKey(tmdbId, title)
        inFlightRequests.computeIfAbsent(key) {
            repoScope.async {
                try {
                    fetchAndCacheInternal(key, title, year, tmdbId)
                } finally {
                    inFlightRequests.remove(key)
                }
            }
        }
    }

    /**
     * Mengambil server stream secara asinkron dengan deduplikasi request & caching.
     */
    suspend fun getStreamServers(
        title: String,
        year: Int?,
        tmdbId: String?
    ): StreamResponse = withContext(Dispatchers.IO) {
        getCachedStreamServers(tmdbId, title)?.let { return@withContext it }

        val key = buildCacheKey(tmdbId, title)
        val deferred = inFlightRequests.computeIfAbsent(key) {
            repoScope.async {
                try {
                    fetchAndCacheInternal(key, title, year, tmdbId)
                } finally {
                    inFlightRequests.remove(key)
                }
            }
        }
        deferred.await()
    }

    private suspend fun fetchAndCacheInternal(
        cacheKey: String,
        title: String,
        year: Int?,
        tmdbId: String?
    ): StreamResponse {
        try {
            val response = getStreamService().getStream(
                title = title,
                year = year,
                tmdbId = tmdbId
            )

            if (response.success && response.servers.isNotEmpty()) {
                streamCache[cacheKey] = CachedStream(response, System.currentTimeMillis() + CACHE_TTL_MS)
                return response
            }
        } catch (_: Exception) {
            // Backend offline / timeout cepat -> langsung gunakan client stream resolver tanpa hang
        }

        val fallback = buildFallbackResponse(title, year, tmdbId)
        if (fallback.servers.isNotEmpty()) {
            streamCache[cacheKey] = CachedStream(fallback, System.currentTimeMillis() + CACHE_TTL_MS)
        }
        return fallback
    }

    private fun buildFallbackResponse(
        title: String,
        year: Int?,
        tmdbId: String?
    ): StreamResponse {
        val fallbackServers = mutableListOf<StreamServer>()

        if (!tmdbId.isNullOrEmpty()) {
            fallbackServers.add(
                StreamServer(
                    name = "Server 1 (VidSrc VIP Server)",
                    url = "https://vidsrc.pm/embed/movie/$tmdbId",
                    type = "embed"
                )
            )
            fallbackServers.add(
                StreamServer(
                    name = "Server 2 (AutoEmbed Fast Stream)",
                    url = "https://autoembed.co/movie/tmdb/$tmdbId",
                    type = "embed"
                )
            )
            fallbackServers.add(
                StreamServer(
                    name = "Server 3 (VidLink Pro HD)",
                    url = "https://vidlink.pro/movie/$tmdbId",
                    type = "embed"
                )
            )
            fallbackServers.add(
                StreamServer(
                    name = "Server 4 (MultiEmbed Cinema)",
                    url = "https://multiembed.mov/?video_id=$tmdbId&tmdb=1",
                    type = "embed"
                )
            )
            fallbackServers.add(
                StreamServer(
                    name = "Server 5 (2Embed VIP)",
                    url = "https://www.2embed.cc/embed/$tmdbId",
                    type = "embed"
                )
            )
        }

        return StreamResponse(
            success = fallbackServers.isNotEmpty(),
            source = "Client Fallback",
            title = title,
            year = year?.toString(),
            primaryStreamUrl = fallbackServers.firstOrNull()?.url ?: "",
            primaryStreamType = fallbackServers.firstOrNull()?.type ?: "embed",
            servers = fallbackServers
        )
    }
}
