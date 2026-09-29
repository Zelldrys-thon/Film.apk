package com.cinemahub.app.data.repository

import com.cinemahub.app.BuildConfig
import com.cinemahub.app.data.api.StreamApiService
import com.cinemahub.app.data.model.StreamResponse
import com.cinemahub.app.data.model.StreamServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object StreamRepository {

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor(
            HttpLoggingInterceptor().apply {
                level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
            }
        )
        .build()

    private val streamService: StreamApiService by lazy {
        val baseUrl = if (BuildConfig.BACKEND_URL.endsWith("/")) BuildConfig.BACKEND_URL else "${BuildConfig.BACKEND_URL}/"
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(StreamApiService::class.java)
    }

    suspend fun getStreamServers(
        title: String,
        year: Int?,
        tmdbId: String?
    ): StreamResponse = withContext(Dispatchers.IO) {
        try {
            val response = streamService.getStream(
                title = title,
                year = year,
                tmdbId = tmdbId
            )

            if (response.success && response.servers.isNotEmpty()) {
                return@withContext response
            }
        } catch (e: Exception) {
            // Backend offline or unreachable -> fallback gracefully to client direct stream resolver
        }

        // Graceful Client Fallback (Berdasarkan TMDB ID Film yang Dipilih Pengguna)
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

        StreamResponse(
            success = true,
            source = "Client Fallback",
            title = title,
            year = year?.toString(),
            primaryStreamUrl = fallbackServers.first().url,
            primaryStreamType = fallbackServers.first().type,
            servers = fallbackServers
        )
    }
}
