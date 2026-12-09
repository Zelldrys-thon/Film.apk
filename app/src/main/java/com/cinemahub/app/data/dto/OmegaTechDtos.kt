package com.cinemahub.app.data.dto

import com.google.gson.annotations.SerializedName

// ==========================================
// 1. DOWNLOAD & STREAM RESPONSE (action=download)
// ==========================================

data class OmegaDownloadResponseDto(
    @SerializedName("statusCode") val statusCode: Int = 0,
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("source") val source: String? = null,
    @SerializedName("error") val error: String? = null,
    @SerializedName("message") val message: String? = null,
    @SerializedName("subjectId") val subjectId: String? = null,
    @SerializedName("detailPath") val detailPath: String? = null,
    @SerializedName("season") val season: Int = 0,
    @SerializedName("episode") val episode: Int = 0,
    @SerializedName("isMovie") val isMovie: Boolean = true,
    @SerializedName("qualities") val qualities: List<OmegaQualityDto>? = null,
    @SerializedName("availableStreams") val availableStreams: List<OmegaQualityDto>? = null,
    @SerializedName("bestQuality") val bestQuality: OmegaQualityDto? = null,
    @SerializedName("bestQualityUrl") val bestQualityUrl: String? = null,
    @SerializedName("subtitles") val subtitles: List<OmegaSubtitleDto>? = null,
    @SerializedName("subtitleCount") val subtitleCount: Int = 0,
    @SerializedName("audioTracks") val audioTracks: List<Any>? = null
)

data class OmegaQualityDto(
    @SerializedName("quality") val quality: String? = null,
    // API mbx-core-gateway-v2 mengembalikan resolution sebagai String ("1080p", "2160p"),
    // sedangkan gateway lama mengembalikan Int (1080). String? aman untuk keduanya di Gson.
    @SerializedName("resolution") val resolution: String? = null,
    @SerializedName("format") val format: String? = null,
    @SerializedName("size") val size: String? = null,
    @SerializedName("streamUrl") val streamUrl: String? = null,
    @SerializedName("downloadUrl") val downloadUrl: String? = null,
    @SerializedName("directUrl") val directUrl: String? = null,
    @SerializedName("url") val url: String? = null
)

data class OmegaSubtitleDto(
    @SerializedName("id") val id: String? = null,
    @SerializedName("lang") val lang: String? = null,
    @SerializedName("language") val language: String? = null,
    @SerializedName("langName") val langName: String? = null,
    @SerializedName("label") val label: String? = null,
    @SerializedName("url") val url: String? = null,
    @SerializedName("size") val size: String? = null
)

// ==========================================
// 2. CATALOG: HOME, TRENDING, SEARCH, RECOMMEND
// ==========================================

data class OmegaHomeResponseDto(
    @SerializedName("statusCode") val statusCode: Int = 0,
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("error") val error: String? = null,
    @SerializedName("data") val data: OmegaHomeDataDto? = null
)

data class OmegaHomeDataDto(
    @SerializedName("operatingList") val operatingList: List<OmegaOperatingSectionDto>? = null
)

data class OmegaOperatingSectionDto(
    @SerializedName("type") val type: String? = null,
    @SerializedName("title") val title: String? = null,
    @SerializedName("subjects") val subjects: List<OmegaSubjectDto>? = null,
    @SerializedName("banner") val banner: OmegaBannerContainerDto? = null
)

data class OmegaBannerContainerDto(
    @SerializedName("items") val items: List<OmegaBannerItemDto>? = null
)

data class OmegaBannerItemDto(
    @SerializedName("subjectId") val subjectId: String? = null,
    @SerializedName("subjectType") val subjectType: Int = 1,
    @SerializedName("title") val title: String? = null,
    @SerializedName("detailPath") val detailPath: String? = null,
    @SerializedName("image") val image: OmegaImageDto? = null,
    @SerializedName("subject") val subject: OmegaSubjectDto? = null
)

data class OmegaTrendingResponseDto(
    @SerializedName("statusCode") val statusCode: Int = 0,
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("error") val error: String? = null,
    @SerializedName("data") val data: OmegaTrendingDataDto? = null
)

data class OmegaTrendingDataDto(
    @SerializedName("subjectList") val subjectList: List<OmegaSubjectDto>? = null
)

data class OmegaSearchResponseDto(
    @SerializedName("statusCode") val statusCode: Int = 0,
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("error") val error: String? = null,
    @SerializedName("data") val data: OmegaSearchDataDto? = null
)

data class OmegaSearchDataDto(
    @SerializedName("results") val results: List<OmegaSubjectDto>? = null,
    @SerializedName("items") val items: List<OmegaSubjectDto>? = null,
    @SerializedName("data") val nestedData: OmegaSearchInnerDataDto? = null
) {
    fun allSubjects(): List<OmegaSubjectDto> {
        return results?.takeIf { it.isNotEmpty() }
            ?: items?.takeIf { it.isNotEmpty() }
            ?: nestedData?.items?.takeIf { it.isNotEmpty() }
            ?: nestedData?.results
            ?: emptyList()
    }
}

data class OmegaSearchInnerDataDto(
    @SerializedName("results") val results: List<OmegaSubjectDto>? = null,
    @SerializedName("items") val items: List<OmegaSubjectDto>? = null
)

data class OmegaRecommendResponseDto(
    @SerializedName("statusCode") val statusCode: Int = 0,
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("error") val error: String? = null,
    @SerializedName("data") val data: OmegaRecommendDataDto? = null
)

data class OmegaRecommendDataDto(
    @SerializedName("items") val items: List<OmegaSubjectDto>? = null,
    @SerializedName("subjectList") val subjectList: List<OmegaSubjectDto>? = null
)

// ==========================================
// 3. DETAIL RESPONSE (action=detail)
// ==========================================

data class OmegaDetailResponseDto(
    @SerializedName("statusCode") val statusCode: Int = 0,
    @SerializedName("success") val success: Boolean = false,
    @SerializedName("error") val error: String? = null,
    @SerializedName("data") val data: OmegaDetailDataDto? = null
)

data class OmegaDetailDataDto(
    @SerializedName("subject") val subject: OmegaSubjectDto? = null,
    @SerializedName("stars") val stars: List<OmegaStarDto>? = null,
    @SerializedName("resource") val resource: OmegaResourceDto? = null
)

data class OmegaSubjectDto(
    @SerializedName("subjectId") val subjectId: String? = null,
    @SerializedName("subjectType") val subjectType: Int = 1,
    @SerializedName("title") val title: String? = null,
    @SerializedName("description") val description: String? = null,
    @SerializedName("releaseDate") val releaseDate: String? = null,
    @SerializedName("duration") val duration: Int = 0,
    @SerializedName("genre") val genre: String? = null,
    @SerializedName("cover") val cover: OmegaImageDto? = null,
    @SerializedName("stills") val stills: OmegaImageDto? = null,
    @SerializedName("countryName") val countryName: String? = null,
    @SerializedName("imdbRatingValue") val imdbRatingValue: String? = null,
    @SerializedName("imdbRatingCount") val imdbRatingCount: Int = 0,
    @SerializedName("detailPath") val detailPath: String? = null,
    @SerializedName("hasResource") val hasResource: Boolean = true,
    @SerializedName("isPornographic") val isPornographic: Boolean = false,
    @SerializedName("trailer") val trailer: OmegaTrailerDto? = null
)

data class OmegaImageDto(
    @SerializedName("url") val url: String? = null,
    @SerializedName("width") val width: Int = 0,
    @SerializedName("height") val height: Int = 0
)

data class OmegaTrailerDto(
    @SerializedName("videoAddress") val videoAddress: OmegaVideoAddressDto? = null
)

data class OmegaVideoAddressDto(
    @SerializedName("url") val url: String? = null
)

data class OmegaStarDto(
    @SerializedName("staffId") val staffId: String? = null,
    @SerializedName("staffType") val staffType: Int = 1,
    @SerializedName("name") val name: String? = null,
    @SerializedName("character") val character: String? = null,
    @SerializedName("avatarUrl") val avatarUrl: String? = null
)

data class OmegaResourceDto(
    @SerializedName("seasons") val seasons: List<OmegaSeasonDto>? = null
)

data class OmegaSeasonDto(
    @SerializedName("se") val se: Int = 0,
    @SerializedName("maxEp") val maxEp: Int = 0
)
