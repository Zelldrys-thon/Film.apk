package com.cinemahub.app.data.model

import java.io.Serializable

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
    val imdbId: String? = null
) : Serializable
