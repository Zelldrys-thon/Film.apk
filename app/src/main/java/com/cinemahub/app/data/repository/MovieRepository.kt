package com.cinemahub.app.data.repository

import com.cinemahub.app.data.api.ApiClient
import com.cinemahub.app.data.mapper.MovieMapper
import com.cinemahub.app.data.model.CastMember
import com.cinemahub.app.data.model.Movie
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object MovieRepository {

    // Offline / fallback dataset so the app always functions even with no internet
    private val fallbackMovies = listOf(
        Movie(
            id = "693134",
            title = "Dune: Part Two",
            originalTitle = "Dune: Part Two",
            overview = "Paul Atreides bersatu dengan Chani dan Fremen untuk membalas dendam terhadap para konspirator yang telah menghancurkan keluarganya. Menghadapi pilihan antara cinta dalam hidupnya dan nasib alam semesta, ia berusaha mencegah masa depan mengerikan.",
            posterUrl = "https://image.tmdb.org/t/p/w500/1pdfLvkbY9ohJlCjQH2CZjjYVvJ.jpg",
            backdropUrl = "https://image.tmdb.org/t/p/w1280/xOMo8BRK7PfcJv9JCnx7s5200bm.jpg",
            rating = 8.6,
            ratingCount = "450K",
            releaseYear = 2024,
            duration = "2j 46m",
            genres = listOf("Sci-Fi", "Petualangan", "Aksi"),
            director = "Denis Villeneuve",
            ageRating = "13+",
            cast = listOf(
                CastMember("Timothée Chalamet", "Paul Atreides"),
                CastMember("Zendaya", "Chani"),
                CastMember("Rebecca Ferguson", "Lady Jessica"),
                CastMember("Javier Bardem", "Stilgar"),
                CastMember("Austin Butler", "Feyd-Rautha"),
                CastMember("Florence Pugh", "Princess Irulan")
            ),
            isFeatured = true,
            isPopular = true,
            isLatest = true,
            trailerKey = "Way9Dexny3w",
            imdbId = "tt15239678"
        ),
        Movie(
            id = "872585",
            title = "Oppenheimer",
            originalTitle = "Oppenheimer",
            overview = "Kisah ilmuwan fisika teoretis Amerika Serikat, J. Robert Oppenheimer, yang memimpin Proyek Manhattan di Los Alamos untuk mengembangkan senjata nuklir pertama di dunia.",
            posterUrl = "https://image.tmdb.org/t/p/w500/8Gxv8gSFCU0XGDykEGv7zR1n2ua.jpg",
            backdropUrl = "https://image.tmdb.org/t/p/w1280/rLb2cwF3Pazuxaj0sRXQ037tGI1.jpg",
            rating = 8.9,
            ratingCount = "720K",
            releaseYear = 2023,
            duration = "3j 00m",
            genres = listOf("Biografi", "Drama", "Sejarah"),
            director = "Christopher Nolan",
            ageRating = "17+",
            cast = listOf(
                CastMember("Cillian Murphy", "J. Robert Oppenheimer"),
                CastMember("Emily Blunt", "Katherine Oppenheimer"),
                CastMember("Matt Damon", "Leslie Groves"),
                CastMember("Robert Downey Jr.", "Lewis Strauss")
            ),
            isFeatured = false,
            isPopular = true,
            isLatest = false,
            trailerKey = "uYPbbksJxIg",
            imdbId = "tt15398776"
        ),
        Movie(
            id = "569094",
            title = "Spider-Man: Across the Spider-Verse",
            originalTitle = "Spider-Man: Across the Spider-Verse",
            overview = "Miles Morales terlempar melintasi Multiverse, di mana ia bertemu dengan Spider-Society yang bertugas melindungi keberadaan alam semesta.",
            posterUrl = "https://image.tmdb.org/t/p/w500/8Vt6mWEReuy4Of61Lnj5Xj704m8.jpg",
            backdropUrl = "https://image.tmdb.org/t/p/w1280/4HodYYKEIsGOdinkGi2Ucz6X9i0.jpg",
            rating = 8.7,
            ratingCount = "390K",
            releaseYear = 2023,
            duration = "2j 20m",
            genres = listOf("Animasi", "Aksi", "Sci-Fi"),
            director = "Joaquim Dos Santos",
            ageRating = "SU",
            cast = listOf(
                CastMember("Shameik Moore", "Miles Morales (voice)"),
                CastMember("Hailee Steinfeld", "Gwen Stacy (voice)"),
                CastMember("Oscar Isaac", "Miguel O'Hara (voice)")
            ),
            isFeatured = false,
            isPopular = true,
            isLatest = false,
            trailerKey = "cqGjhVJWtEg",
            imdbId = "tt9362722"
        ),
        Movie(
            id = "157336",
            title = "Interstellar",
            originalTitle = "Interstellar",
            overview = "Ketika masa depan Bumi terancam oleh krisis pangan dan badai debu, sekelompok penjelajah luar angkasa melakukan perjalanan melewati lubang cacing untuk mencari rumah baru.",
            posterUrl = "https://image.tmdb.org/t/p/w500/gEU2QniE6E77NI6lCU6MxlNBvIx.jpg",
            backdropUrl = "https://image.tmdb.org/t/p/w1280/xJHokMbljvjADYdit5fK5VQsXEG.jpg",
            rating = 8.7,
            ratingCount = "1.8M",
            releaseYear = 2014,
            duration = "2j 49m",
            genres = listOf("Petualangan", "Drama", "Sci-Fi"),
            director = "Christopher Nolan",
            ageRating = "13+",
            cast = listOf(
                CastMember("Matthew McConaughey", "Joseph Cooper"),
                CastMember("Anne Hathaway", "Dr. Amelia Brand"),
                CastMember("Jessica Chastain", "Murphy Cooper")
            ),
            isFeatured = false,
            isPopular = true,
            isLatest = false,
            trailerKey = "zSWdZVtXT7E",
            imdbId = "tt0816692"
        ),
        Movie(
            id = "533535",
            title = "Deadpool & Wolverine",
            originalTitle = "Deadpool & Wolverine",
            overview = "Wade Wilson yang lesu harus kembali mengenakan kostum Deadpool ketika TVA menariknya ke misi baru yang mengancam semestanya bersama Wolverine.",
            posterUrl = "https://image.tmdb.org/t/p/w500/8cdWjvZQUExUUTzyp4t6EDMubfO.jpg",
            backdropUrl = "https://image.tmdb.org/t/p/w1280/yDHYTfA3R0jFYba16jBB1ef8oIt.jpg",
            rating = 8.0,
            ratingCount = "290K",
            releaseYear = 2024,
            duration = "2j 08m",
            genres = listOf("Aksi", "Komedi", "Sci-Fi"),
            director = "Shawn Levy",
            ageRating = "17+",
            cast = listOf(
                CastMember("Ryan Reynolds", "Wade Wilson / Deadpool"),
                CastMember("Hugh Jackman", "Logan / Wolverine")
            ),
            isFeatured = false,
            isPopular = true,
            isLatest = true,
            trailerKey = "73_1biulkYk"
        ),
        Movie(
            id = "823464",
            title = "Godzilla x Kong: The New Empire",
            originalTitle = "Godzilla x Kong: The New Empire",
            overview = "Pertarungan dahsyat kembali terjadi ketika Kong dan Godzilla harus bersatu melawan ancaman raksasa tak dikenal yang bersembunyi di dalam Hollow Earth.",
            posterUrl = "https://image.tmdb.org/t/p/w500/bQ2ywkchCe02AcE2dUQI71x2Xq9.jpg",
            backdropUrl = "https://image.tmdb.org/t/p/w1280/qrGtVFxaD8c7et0j3sjYne7Ux0Z.jpg",
            rating = 7.2,
            ratingCount = "180K",
            releaseYear = 2024,
            duration = "1j 55m",
            genres = listOf("Aksi", "Sci-Fi", "Petualangan"),
            director = "Adam Wingard",
            ageRating = "13+",
            cast = listOf(
                CastMember("Rebecca Hall", "Dr. Ilene Andrews"),
                CastMember("Brian Tyree Henry", "Bernie Hayes")
            ),
            isFeatured = false,
            isPopular = false,
            isLatest = true,
            trailerKey = "lV1OOlGwExM"
        )
    )

    // Cache of fetched movies for instant ID lookups
    private val memoryCache = mutableMapOf<String, Movie>()

    init {
        fallbackMovies.forEach { memoryCache[it.id] = it }
    }

    suspend fun getPopularMovies(): Result<List<Movie>> = withContext(Dispatchers.IO) {
        try {
            val response = ApiClient.tmdbService.getPopularMovies(apiKey = ApiClient.tmdbApiKey)
            val list = response.results.map { MovieMapper.fromDto(it).copy(isPopular = true) }
            list.forEach { memoryCache[it.id] = it }
            if (list.isNotEmpty()) Result.success(list) else Result.success(fallbackMovies)
        } catch (e: Exception) {
            val fallback = fallbackMovies.filter { it.isPopular }
            Result.success(fallback)
        }
    }

    suspend fun getTrendingMovies(): Result<List<Movie>> = withContext(Dispatchers.IO) {
        try {
            val response = ApiClient.tmdbService.getTrendingMovies(apiKey = ApiClient.tmdbApiKey)
            val list = response.results.map { MovieMapper.fromDto(it).copy(isFeatured = true) }
            list.forEach { memoryCache[it.id] = it }
            if (list.isNotEmpty()) Result.success(list) else Result.success(fallbackMovies)
        } catch (e: Exception) {
            Result.success(fallbackMovies)
        }
    }

    suspend fun getNowPlayingMovies(): Result<List<Movie>> = withContext(Dispatchers.IO) {
        try {
            val response = ApiClient.tmdbService.getNowPlayingMovies(apiKey = ApiClient.tmdbApiKey)
            val list = response.results.map { MovieMapper.fromDto(it).copy(isLatest = true) }
            list.forEach { memoryCache[it.id] = it }
            if (list.isNotEmpty()) Result.success(list) else Result.success(fallbackMovies.filter { it.isLatest })
        } catch (e: Exception) {
            Result.success(fallbackMovies.filter { it.isLatest })
        }
    }

    suspend fun getMoviesByGenre(genreId: Int): Result<List<Movie>> = withContext(Dispatchers.IO) {
        try {
            val response = ApiClient.tmdbService.getMoviesByGenre(
                apiKey = ApiClient.tmdbApiKey,
                genreId = genreId
            )
            val list = response.results.map { MovieMapper.fromDto(it) }
            list.forEach { memoryCache[it.id] = it }
            if (list.isNotEmpty()) Result.success(list) else Result.success(fallbackMovies)
        } catch (e: Exception) {
            Result.success(fallbackMovies)
        }
    }

    suspend fun searchMovies(query: String): Result<List<Movie>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return@withContext Result.success(memoryCache.values.toList().ifEmpty { fallbackMovies })
        }

        try {
            val response = ApiClient.tmdbService.searchMovies(
                apiKey = ApiClient.tmdbApiKey,
                query = trimmed
            )
            val list = response.results.map { MovieMapper.fromDto(it) }
            list.forEach { memoryCache[it.id] = it }
            Result.success(list)
        } catch (e: Exception) {
            // Local fallback filter on cache
            val localResults = memoryCache.values.filter { movie ->
                movie.title.contains(trimmed, ignoreCase = true) ||
                movie.originalTitle.contains(trimmed, ignoreCase = true) ||
                movie.genres.any { it.contains(trimmed, ignoreCase = true) }
            }
            Result.success(localResults)
        }
    }

    suspend fun getMovieDetails(id: String): Result<Movie> = withContext(Dispatchers.IO) {
        val intId = id.toIntOrNull()
        if (intId != null) {
            try {
                val detailDto = ApiClient.tmdbService.getMovieDetails(
                    movieId = intId,
                    apiKey = ApiClient.tmdbApiKey
                )
                val movie = MovieMapper.fromDetailDto(detailDto)
                memoryCache[movie.id] = movie
                return@withContext Result.success(movie)
            } catch (e: Exception) {
                // Ignore and check cache/fallback
            }
        }

        val cached = memoryCache[id] ?: fallbackMovies.find { it.id == id }
        if (cached != null) {
            Result.success(cached)
        } else {
            Result.failure(Exception("Film tidak ditemukan"))
        }
    }

    suspend fun getSimilarMovies(movieId: String, currentMovie: Movie? = null): Result<List<Movie>> = withContext(Dispatchers.IO) {
        val intId = movieId.toIntOrNull()
        if (intId != null) {
            try {
                val response = ApiClient.tmdbService.getSimilarMovies(
                    movieId = intId,
                    apiKey = ApiClient.tmdbApiKey
                )
                val list = response.results.map { MovieMapper.fromDto(it) }
                list.forEach { memoryCache[it.id] = it }
                if (list.isNotEmpty()) {
                    return@withContext Result.success(list)
                }
            } catch (_: Exception) {}
        }

        // Algoritma rekomendasi cerdas berbasis kemiripan genre, dekade, dan metadata
        val targetGenres = currentMovie?.genres.orEmpty()
        val allAvailable = getAllMovies().filter { it.id != movieId }
        val sortedBySimilarity = allAvailable.sortedByDescending { other ->
            var score = 0
            score += other.genres.count { g -> targetGenres.any { tg -> tg.equals(g, ignoreCase = true) } } * 10
            if (currentMovie != null && Math.abs(other.releaseYear - currentMovie.releaseYear) <= 4) {
                score += 3
            }
            score
        }
        Result.success(sortedBySimilarity.take(8))
    }

    // Synchronous fallback helper for backward compatibility
    fun getFeaturedMovie(): Movie {
        return memoryCache.values.firstOrNull { it.isFeatured } ?: fallbackMovies.first()
    }

    fun getAllMovies(): List<Movie> {
        return memoryCache.values.toList().ifEmpty { fallbackMovies }
    }
}
