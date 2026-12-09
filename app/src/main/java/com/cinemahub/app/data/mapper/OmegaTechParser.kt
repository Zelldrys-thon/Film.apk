package com.cinemahub.app.data.mapper

import com.cinemahub.app.data.api.OmegaTechConfig
import com.cinemahub.app.data.dto.OmegaDetailDataDto
import com.cinemahub.app.data.dto.OmegaDownloadResponseDto
import com.cinemahub.app.data.dto.OmegaQualityDto
import com.cinemahub.app.data.dto.OmegaSubjectDto
import com.cinemahub.app.data.model.CastMember
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.data.model.OmegaSubtitleItem
import com.cinemahub.app.data.model.SeasonInfo
import com.cinemahub.app.data.model.StreamResponse
import com.cinemahub.app.data.model.StreamServer
import com.cinemahub.app.data.model.VideoQualityStream
import java.util.Locale

/**
 * Pure Kotlin mapper/parser untuk respons OmegaTech MovieBox-pro.
 * Mudah diuji secara unit test tanpa dependensi Android.
 */
object OmegaTechParser {

    fun parseDownloadResponse(
        dto: OmegaDownloadResponseDto?,
        title: String? = null,
        year: Int? = null
    ): StreamResponse {
        if (dto == null) {
            return StreamResponse(
                success = false,
                statusCode = 0,
                message = "Respons server OmegaTech kosong."
            )
        }

        if (!dto.success || dto.statusCode != 200) {
            val errMsg = dto.error?.takeIf { it.isNotBlank() }
                ?: dto.message?.takeIf { it.isNotBlank() }
                ?: "Server mengembalikan status ${dto.statusCode}."
            return StreamResponse(
                success = false,
                statusCode = dto.statusCode,
                source = dto.source,
                message = errMsg
            )
        }

        val rawList = when {
            !dto.qualities.isNullOrEmpty() -> dto.qualities
            !dto.availableStreams.isNullOrEmpty() -> dto.availableStreams
            dto.bestQuality != null -> listOf(dto.bestQuality)
            else -> emptyList()
        }

        val parsedQualities = rawList
            .mapNotNull { mapQualityDto(it) }
            .sortedWith(
                compareByDescending<VideoQualityStream> { it.resolution }
                    .thenByDescending { !it.directUrl.isNullOrBlank() }
                    .thenByDescending { it.sizeBytes }
            )
            .distinctBy { it.resolution }
            .toMutableList()

        // Fallback ke bestQuality / bestQualityUrl dari respons yang sama jika list qualities kosong
        if (parsedQualities.isEmpty()) {
            val bestMapped = dto.bestQuality?.let { mapQualityDto(it) }
            if (bestMapped != null) {
                parsedQualities.add(bestMapped)
            } else if (!dto.bestQualityUrl.isNullOrBlank()) {
                parsedQualities.add(
                    VideoQualityStream(
                        quality = "Auto",
                        resolution = 720,
                        format = "mp4",
                        sizeBytes = 0L,
                        readableSize = "",
                        streamUrl = dto.bestQualityUrl.trim(),
                        downloadUrl = dto.bestQualityUrl.trim()
                    )
                )
            }
        }

        if (parsedQualities.isEmpty()) {
            return StreamResponse(
                success = false,
                statusCode = dto.statusCode,
                source = dto.source ?: "proxy.omegatech.app",
                subjectId = dto.subjectId.orEmpty(),
                detailPath = dto.detailPath.orEmpty(),
                season = dto.season,
                episode = dto.episode,
                isMovie = dto.isMovie,
                message = "Stream video belum tersedia untuk judul/episode ini."
            )
        }

        val parsedSubtitles = dto.subtitles.orEmpty().mapNotNull { sub ->
            val subUrl = sub.url?.trim().orEmpty()
            if (subUrl.isBlank()) return@mapNotNull null
            val langCode = (sub.lang ?: sub.language ?: "en").trim().lowercase(Locale.US)
            val display = (sub.langName ?: sub.label ?: langCode.uppercase(Locale.US)).trim()
            OmegaSubtitleItem(
                id = sub.id?.takeIf { it.isNotBlank() } ?: "${langCode}_${subUrl.hashCode()}",
                language = langCode,
                displayLanguage = display,
                url = subUrl
            )
        }

        val primary = parsedQualities.first()
        val bestUrl = dto.bestQualityUrl?.takeIf { it.isNotBlank() } ?: primary.streamUrl

        val legacyServers = parsedQualities.map { q ->
            StreamServer(
                name = "OmegaTech ${q.displayLabel()}",
                url = q.streamUrl,
                type = q.format
            )
        }

        return StreamResponse(
            success = true,
            statusCode = dto.statusCode,
            source = dto.source ?: "proxy.omegatech.app",
            subjectId = dto.subjectId.orEmpty(),
            detailPath = dto.detailPath.orEmpty(),
            season = dto.season,
            episode = dto.episode,
            isMovie = dto.isMovie,
            title = title,
            year = year?.toString(),
            primaryStreamUrl = primary.streamUrl,
            primaryStreamType = primary.format,
            bestQualityUrl = bestUrl,
            qualities = parsedQualities,
            subtitles = parsedSubtitles,
            servers = legacyServers,
            message = null
        )
    }

    private fun mapQualityDto(dto: OmegaQualityDto): VideoQualityStream? {
        val direct = dto.directUrl?.trim()?.takeIf { it.isNotBlank() }
        val playUrl = dto.streamUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: dto.url?.trim()?.takeIf { it.isNotBlank() }
            ?: direct
            ?: return null

        val dlUrl = dto.downloadUrl?.trim()?.takeIf { it.isNotBlank() } ?: playUrl

        val inferredRes = OmegaTechConfig.parseResolutionInt(dto.resolution, dto.quality)

        val qualityLabel = dto.quality?.trim()?.takeIf { it.isNotBlank() } ?: "${inferredRes}p"
        val formatLabel = dto.format?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: "mp4"
        val sizeBytes = dto.size?.trim()?.toLongOrNull() ?: 0L
        val readableSize = OmegaTechConfig.formatByteSize(dto.size)

        return VideoQualityStream(
            quality = qualityLabel,
            resolution = inferredRes,
            format = formatLabel,
            sizeBytes = sizeBytes,
            readableSize = readableSize,
            streamUrl = playUrl,
            downloadUrl = dlUrl,
            directUrl = direct
        )
    }

    fun mapSubjectToMovie(
        subject: OmegaSubjectDto,
        detailData: OmegaDetailDataDto? = null,
        isFeatured: Boolean = false,
        isPopular: Boolean = false,
        isLatest: Boolean = false
    ): Movie? {
        val id = subject.subjectId?.trim().orEmpty()
        val title = subject.title?.trim().orEmpty()
        if (id.isBlank() || title.isBlank() || subject.isPornographic) return null

        val posterUrl = subject.cover?.url?.trim().orEmpty()
        val backdropUrl = subject.stills?.url?.trim()?.takeIf { it.isNotBlank() } ?: posterUrl
        val rating = subject.imdbRatingValue?.trim()?.toDoubleOrNull() ?: 0.0
        val ratingCount = formatVoteCount(subject.imdbRatingCount)
        val releaseYear = subject.releaseDate?.take(4)?.toIntOrNull() ?: 2025
        val duration = formatDurationSeconds(subject.duration, subject.subjectType)
        val genres = subject.genre
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.ifEmpty { listOf(if (subject.subjectType == 2) "Series" else "Movie") }
            ?: listOf(if (subject.subjectType == 2) "Series" else "Movie")

        val stars = detailData?.stars.orEmpty()
        val director = stars.firstOrNull {
            it.staffType == 2 || it.character.equals("Director", ignoreCase = true)
        }?.name?.takeIf { it.isNotBlank() }
            ?: subject.countryName?.takeIf { it.isNotBlank() }
            ?: "Tidak diketahui"

        val cast = stars
            .filter { !it.name.isNullOrBlank() }
            .take(15)
            .map { star ->
                CastMember(
                    name = star.name.orEmpty(),
                    role = star.character?.takeIf { it.isNotBlank() } ?: "Pemeran",
                    avatarUrl = star.avatarUrl.orEmpty()
                )
            }

        val seasons = detailData?.resource?.seasons.orEmpty()
            .filter { it.se > 0 && it.maxEp > 0 }
            .map { SeasonInfo(seasonNumber = it.se, episodeCount = it.maxEp) }
            .sortedBy { it.seasonNumber }

        val overview = subject.description?.trim()?.takeIf { it.isNotBlank() }
            ?: "Tonton $title dalam kualitas HD hingga 1080p langsung di CinemaHub."

        val ageRating = if (subject.subjectType == 2) "SERIES" else "HD"

        val resolvedDetailPath = subject.detailPath?.trim()?.takeIf { it.isNotBlank() }
            ?: toSlug(title)

        return Movie(
            id = id,
            title = title,
            originalTitle = title,
            overview = overview,
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            rating = rating,
            ratingCount = ratingCount,
            releaseYear = releaseYear,
            duration = duration,
            genres = genres,
            director = director,
            ageRating = ageRating,
            cast = cast,
            isFeatured = isFeatured,
            isPopular = isPopular,
            isLatest = isLatest,
            trailerKey = null,
            tagline = subject.countryName,
            imdbId = null,
            detailPath = resolvedDetailPath,
            subjectType = subject.subjectType,
            seasons = seasons,
            trailerUrl = subject.trailer?.videoAddress?.url?.trim()?.takeIf { it.isNotBlank() }
        )
    }

    fun toSlug(title: String): String {
        return title.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
    }

    private fun formatDurationSeconds(durationSec: Int, subjectType: Int): String {
        if (durationSec <= 0) {
            return if (subjectType == 2) "Serial TV" else "Film HD"
        }
        val totalMinutes = durationSec / 60
        val hours = totalMinutes / 60
        val mins = totalMinutes % 60
        return when {
            hours > 0 && mins > 0 -> "${hours}j ${mins}m"
            hours > 0 -> "${hours}j"
            totalMinutes > 0 -> "${totalMinutes}m"
            else -> if (subjectType == 2) "Serial TV" else "Film HD"
        }
    }

    private fun formatVoteCount(count: Int): String {
        return when {
            count >= 1_000_000 -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
            count >= 1_000 -> String.format(Locale.US, "%.1fK", count / 1_000.0)
            count > 0 -> count.toString()
            else -> "IMDb"
        }
    }
}
