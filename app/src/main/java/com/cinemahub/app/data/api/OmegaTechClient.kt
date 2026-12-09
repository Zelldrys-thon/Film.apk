package com.cinemahub.app.data.api

import com.cinemahub.app.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Client HTTP/Retrofit terpusat untuk seluruh panggilan OmegaTech MovieBox-pro.
 */
object OmegaTechClient {

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(OmegaTechConfig.CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(OmegaTechConfig.READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(OmegaTechConfig.WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("Accept", "application/json")
                    .header("User-Agent", "CinemaHub-Android/${BuildConfig.VERSION_NAME}")
                    .build()
                chain.proceed(req)
            }
            .addInterceptor(
                HttpLoggingInterceptor().apply {
                    level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
                }
            )
            .build()
    }

    val api: OmegaTechApiService by lazy {
        Retrofit.Builder()
            .baseUrl(OmegaTechConfig.BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(OmegaTechApiService::class.java)
    }
}
