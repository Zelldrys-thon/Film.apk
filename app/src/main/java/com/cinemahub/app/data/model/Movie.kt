package com.cinemahub.app.data.model

import java.io.Serializable

data class SeasonInfo(
    val seasonNumber: Int,
    val episodeCount: Int
) : Serializable

data class Movie(
    val id: String,
    val title: String,
    val originalTitle: String,
    val overview: String,
    val posterUrl: String,
    val backdropUrl: String,
    val rating: Double,
    val ratingCount: String,
    val releaseYear: Int,
    val duration: String,
    val genres: List<String>,
    val director: String,
    val ageRating: String = "13+",
    val cast: List<CastMember> = emptyList(),
    val isFeatured: Boolean = false,
    val isPopular: Boolean = false,
    val isLatest: Boolean = false,
    val trailerKey: String? = null,
    val tagline: String? = null,
    val imdbId: String? = null,
    val detailPath: String = "",
    val subjectType: Int = 1, // 1 = Film, 2 = Serial TV
    val seasons: List<SeasonInfo> = emptyList(),
    val trailerUrl: String? = null
) : Serializable {
    val isSeries: Boolean
        get() = subjectType == 2 || seasons.any { it.seasonNumber > 0 && it.episodeCount > 0 }
}
