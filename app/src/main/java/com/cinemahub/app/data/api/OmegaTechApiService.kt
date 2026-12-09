package com.cinemahub.app.data.api

import com.cinemahub.app.data.dto.OmegaDetailResponseDto
import com.cinemahub.app.data.dto.OmegaDownloadResponseDto
import com.cinemahub.app.data.dto.OmegaHomeResponseDto
import com.cinemahub.app.data.dto.OmegaRecommendResponseDto
import com.cinemahub.app.data.dto.OmegaSearchResponseDto
import com.cinemahub.app.data.dto.OmegaTrendingResponseDto
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * Retrofit API Service khusus untuk endpoint OmegaTech MovieBox-pro.
 */
interface OmegaTechApiService {

    @GET(OmegaTechConfig.ENDPOINT_PATH)
    suspend fun getHome(
        @Query("action") action: String = OmegaTechConfig.ACTION_HOME
    ): Response<OmegaHomeResponseDto>

    @GET(OmegaTechConfig.ENDPOINT_PATH)
    suspend fun getTrending(
        @Query("action") action: String = OmegaTechConfig.ACTION_TRENDING
    ): Response<OmegaTrendingResponseDto>

    @GET(OmegaTechConfig.ENDPOINT_PATH)
    suspend fun search(
        @Query("action") action: String = OmegaTechConfig.ACTION_SEARCH,
        @Query("query") query: String,
        @Query("page") page: Int = 1
    ): Response<OmegaSearchResponseDto>

    @GET(OmegaTechConfig.ENDPOINT_PATH)
    suspend fun getDetail(
        @Query("action") action: String = OmegaTechConfig.ACTION_DETAIL,
        @Query("subjectId") subjectId: String,
        @Query("detailPath") detailPath: String
    ): Response<OmegaDetailResponseDto>

    @GET(OmegaTechConfig.ENDPOINT_PATH)
    suspend fun getRecommend(
        @Query("action") action: String = OmegaTechConfig.ACTION_RECOMMEND,
        @Query("subjectId") subjectId: String
    ): Response<OmegaRecommendResponseDto>

    @GET(OmegaTechConfig.ENDPOINT_PATH)
    suspend fun getDownload(
        @Query("action") action: String = OmegaTechConfig.ACTION_DOWNLOAD,
        @Query("subjectId") subjectId: String,
        @Query("detailPath") detailPath: String,
        @Query("se") season: Int = 0,
        @Query("ep") episode: Int = 0
    ): Response<OmegaDownloadResponseDto>

    @GET(OmegaTechConfig.ENDPOINT_PATH)
    suspend fun getSources(
        @Query("action") action: String = OmegaTechConfig.ACTION_SOURCES,
        @Query("subjectId") subjectId: String,
        @Query("detailPath") detailPath: String,
        @Query("se") season: Int = 0,
        @Query("ep") episode: Int = 0
    ): Response<OmegaDownloadResponseDto>
}
