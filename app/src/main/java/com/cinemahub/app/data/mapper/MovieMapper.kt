package com.cinemahub.app.data.mapper

import com.cinemahub.app.data.dto.TmdbCastDto
import com.cinemahub.app.data.dto.TmdbMovieDetailDto
import com.cinemahub.app.data.dto.TmdbMovieDto
import com.cinemahub.app.data.model.CastMember
import com.cinemahub.app.data.model.Movie
import java.util.Locale

object MovieMapper {

    private const val POSTER_BASE_URL = "https://image.tmdb.org/t/p/w500"
    private const val BACKDROP_BASE_URL = "https://image.tmdb.org/t/p/w1280"
    private const val PROFILE_BASE_URL = "https://image.tmdb.org/t/p/w185"

    private val genreMap = mapOf(
        28 to "Aksi",
        12 to "Petualangan",
        16 to "Animasi",
        35 to "Komedi",
        80 to "Kriminal",
        99 to "Dokumenter",
        18 to "Drama",
        10751 to "Keluarga",
        14 to "Fantasi",
        36 to "Sejarah",
        27 to "Horor",
        10402 to "Musik",
        9648 to "Misteri",
        10749 to "Romantis",
        878 to "Sci-Fi",
        10770 to "Film TV",
        53 to "Thriller",
        10752 to "Perang",
        37 to "Western"
    )

    fun fromDto(dto: TmdbMovieDto): Movie {
        val posterUrl = if (!dto.posterPath.isNullOrEmpty()) {
            POSTER_BASE_URL + dto.posterPath
        } else {
            ""
        }

        val backdropUrl = if (!dto.backdropPath.isNullOrEmpty()) {
            BACKDROP_BASE_URL + dto.backdropPath
        } else if (!dto.posterPath.isNullOrEmpty()) {
            POSTER_BASE_URL + dto.posterPath
        } else {
            ""
        }

        val year = dto.releaseDate?.take(4)?.toIntOrNull() ?: 2024
        val genres = dto.genreIds?.mapNotNull { genreMap[it] }?.take(3)
            ?: listOf("Bioskop", "Film")

        val voteAvg = dto.voteAverage ?: 0.0
        val rating = String.format(Locale.US, "%.1f", voteAvg).toDoubleOrNull() ?: voteAvg

        val voteCountStr = when {
            dto.voteCount == null || dto.voteCount == 0 -> "Baru"
            dto.voteCount >= 1000 -> "${dto.voteCount / 1000}K"
            else -> "${dto.voteCount}"
        }

        return Movie(
            id = dto.id.toString(),
            title = dto.title ?: dto.originalTitle ?: "Film Bioskop",
            originalTitle = dto.originalTitle ?: dto.title ?: "",
            overview = if (dto.overview.isNullOrBlank()) "Belum ada sinopsis untuk film ini." else dto.overview,
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            rating = rating,
            ratingCount = voteCountStr,
            releaseYear = year,
            duration = "2j",
            genres = if (genres.isNotEmpty()) genres else listOf("Bioskop"),
            director = "Bioskop",
            ageRating = "13+"
        )
    }

    fun fromDetailDto(dto: TmdbMovieDetailDto): Movie {
        val posterUrl = if (!dto.posterPath.isNullOrEmpty()) {
            POSTER_BASE_URL + dto.posterPath
        } else {
            ""
        }

        val backdropUrl = if (!dto.backdropPath.isNullOrEmpty()) {
            BACKDROP_BASE_URL + dto.backdropPath
        } else if (!dto.posterPath.isNullOrEmpty()) {
            POSTER_BASE_URL + dto.posterPath
        } else {
            ""
        }

        val year = dto.releaseDate?.take(4)?.toIntOrNull() ?: 2024
        val genres = dto.genres?.map { it.name }?.ifEmpty { listOf("Bioskop") }
            ?: listOf("Bioskop")

        val voteAvg = dto.voteAverage ?: 0.0
        val rating = String.format(Locale.US, "%.1f", voteAvg).toDoubleOrNull() ?: voteAvg

        val voteCountStr = when {
            dto.voteCount == null || dto.voteCount == 0 -> "Baru"
            dto.voteCount >= 1000 -> "${dto.voteCount / 1000}K"
            else -> "${dto.voteCount}"
        }

        val durationFormatted = if (dto.runtime != null && dto.runtime > 0) {
            val hours = dto.runtime / 60
            val minutes = dto.runtime % 60
            if (hours > 0) "${hours}j ${minutes}m" else "${minutes}m"
        } else {
            "2j"
        }

        val director = dto.credits?.crew
            ?.firstOrNull { it.job.equals("Director", ignoreCase = true) }
            ?.name ?: "Sutradara"

        val cast = dto.credits?.cast?.take(10)?.map { castDto ->
            CastMember(
                name = castDto.name,
                role = castDto.character ?: "Pemeran",
                avatarUrl = if (!castDto.profilePath.isNullOrEmpty()) PROFILE_BASE_URL + castDto.profilePath else ""
            )
        } ?: emptyList()

        // Find YouTube trailer
        val trailerKey = dto.videos?.results
            ?.firstOrNull { video ->
                video.site.equals("YouTube", ignoreCase = true) &&
                (video.type.equals("Trailer", ignoreCase = true) || video.type.equals("Teaser", ignoreCase = true))
            }?.key ?: dto.videos?.results?.firstOrNull { it.site.equals("YouTube", ignoreCase = true) }?.key

        return Movie(
            id = dto.id.toString(),
            title = dto.title ?: dto.originalTitle ?: "Film Bioskop",
            originalTitle = dto.originalTitle ?: dto.title ?: "",
            overview = if (dto.overview.isNullOrBlank()) "Belum ada sinopsis untuk film ini." else dto.overview,
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            rating = rating,
            ratingCount = voteCountStr,
            releaseYear = year,
            duration = durationFormatted,
            genres = genres,
            director = director,
            ageRating = "13+",
            cast = cast,
            trailerKey = trailerKey,
            tagline = dto.tagline,
            imdbId = dto.imdbId
        )
    }
}
