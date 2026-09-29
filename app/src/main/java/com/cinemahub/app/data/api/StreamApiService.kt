package com.cinemahub.app.data.api

import com.cinemahub.app.data.model.StreamResponse
import retrofit2.http.GET
import retrofit2.http.Query

interface StreamApiService {

    @GET("api/stream")
    suspend fun getStream(
        @Query("title") title: String,
        @Query("year") year: Int? = null,
        @Query("tmdb_id") tmdbId: String? = null
    ): StreamResponse
}
