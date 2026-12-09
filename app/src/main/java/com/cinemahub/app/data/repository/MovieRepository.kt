package com.cinemahub.app.data.repository

import com.cinemahub.app.data.api.ApiClient
import com.cinemahub.app.data.api.OmegaTechClient
import com.cinemahub.app.data.mapper.MovieMapper
import com.cinemahub.app.data.mapper.OmegaTechParser
import com.cinemahub.app.data.model.Movie
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * MovieRepository berbasis katalog OmegaTech MovieBox-pro secara penuh
 * sehingga setiap film & serial TV langsung membawa subjectId dan detailPath yang 100% akurat.
 */
object MovieRepository {

    private const val FEED_CACHE_TTL_MS = 10 * 60 * 1000L // 10 menit
    private val homeMutex = Mutex()

    private val memoryCache = ConcurrentHashMap<String, Movie>()
    private val detailCache = ConcurrentHashMap<String, Movie>()

    @Volatile
    private var cachedHomeMovies: List<Movie> = emptyList()

    @Volatile
    private var cachedPopularMovies: List<Movie> = emptyList()

    @Volatile
    private var cachedLatestSeriesAndMovies: List<Movie> = emptyList()

    @Volatile
    private var cachedActionMovies: List<Movie> = emptyList()

    @Volatile
    private var homeFetchedAt: Long = 0L

    @Volatile
    private var cachedTrendingMovies: List<Movie> = emptyList()

    @Volatile
    private var trendingFetchedAt: Long = 0L

    @Volatile
    private var cachedForYouMovies: List<Movie> = emptyList()

    @Volatile
    private var forYouFetchedAt: Long = 0L

    @Volatile
    private var omegaRateLimitedUntilMs: Long = 0L

    private fun isOmegaRateLimited(): Boolean = System.currentTimeMillis() < omegaRateLimitedUntilMs

    private val blockedSectionKeywords = listOf(
        "nollywood", "africa", "football", "sport", "live", "adult", "18+"
    )

    private fun isHomeCacheValid(): Boolean {
        return cachedHomeMovies.isNotEmpty() && (System.currentTimeMillis() - homeFetchedAt) < FEED_CACHE_TTL_MS
    }

    private fun isTrendingCacheValid(): Boolean {
        return cachedTrendingMovies.isNotEmpty() && (System.currentTimeMillis() - trendingFetchedAt) < FEED_CACHE_TTL_MS
    }

    private fun isForYouCacheValid(): Boolean {
        return cachedForYouMovies.isNotEmpty() && (System.currentTimeMillis() - forYouFetchedAt) < FEED_CACHE_TTL_MS
    }

    private fun cacheMovies(list: List<Movie>) {
        for (movie in list) {
            val existing = memoryCache[movie.id]
            // Jangan timpa detail lengkap (dengan cast/seasons) dengan ringkasan list
            if (existing == null || (existing.cast.isEmpty() && existing.seasons.isEmpty())) {
                memoryCache[movie.id] = movie
            }
        }
    }

    private suspend fun ensureHomeLoaded() = homeMutex.withLock {
        if (isHomeCacheValid()) return@withLock

        val response = OmegaTechClient.api.getHome()
        if (!response.isSuccessful) {
            throw Exception("Server katalog mengembalikan HTTP ${response.code()}")
        }
        val body = response.body()
        if (body == null || !body.success || body.statusCode != 200) {
            throw Exception(body?.error ?: "Gagal memuat beranda MovieBox-pro")
        }

        val sections = body.data?.operatingList.orEmpty()
            .filter { sec ->
                val titleLower = sec.title.orEmpty().lowercase()
                blockedSectionKeywords.none { titleLower.contains(it) }
            }

        val popularList = mutableListOf<Movie>()
        val seriesAndLatestList = mutableListOf<Movie>()
        val actionList = mutableListOf<Movie>()
        val allList = mutableListOf<Movie>()

        for (section in sections) {
            val secTitle = section.title.orEmpty().lowercase()
            val mapped = section.subjects.orEmpty()
                .filter { it.hasResource && !it.isPornographic }
                .mapNotNull { sub ->
                    OmegaTechParser.mapSubjectToMovie(
                        subject = sub,
                        isPopular = secTitle.contains("popular"),
                        isLatest = secTitle.contains("new") || secTitle.contains("2025") || secTitle.contains("2026")
                    )
                }

            if (mapped.isEmpty()) continue
            allList.addAll(mapped)

            when {
                secTitle.contains("popular movie") || secTitle.contains("hot") || secTitle.contains("top") -> {
                    popularList.addAll(mapped)
                }
                secTitle.contains("series") || secTitle.contains("christmas") || secTitle.contains("latest") -> {
                    seriesAndLatestList.addAll(mapped)
                }
                secTitle.contains("action") || secTitle.contains("fantasy") || secTitle.contains("superhero") || secTitle.contains("sci") -> {
                    actionList.addAll(mapped)
                }
            }
        }

        val dedupAll = allList.distinctBy { it.id }
        val dedupPopular = popularList.distinctBy { it.id }.ifEmpty {
            dedupAll.filter { it.subjectType == 1 }.take(18)
        }
        val dedupLatest = seriesAndLatestList.distinctBy { it.id }.ifEmpty {
            dedupAll.sortedByDescending { it.releaseYear }.take(18)
        }
        val dedupAction = actionList.distinctBy { it.id }.ifEmpty {
            dedupAll.filter { m ->
                m.genres.any { g ->
                    g.contains("Action", true) || g.contains("Adventure", true) || g.contains("Fantasy", true) || g.contains("Sci-Fi", true)
                }
            }.ifEmpty { dedupAll.take(16) }
        }

        cachedHomeMovies = dedupAll
        cachedPopularMovies = dedupPopular
        cachedLatestSeriesAndMovies = dedupLatest
        cachedActionMovies = dedupAction
        homeFetchedAt = System.currentTimeMillis()

        cacheMovies(dedupAll)
    }

    /** Katalog yang sudah dimuat (trending + beranda), tanpa duplikat, untuk carousel jendela detail. */
    fun getCachedCatalog(): List<Movie> =
        (cachedTrendingMovies + cachedHomeMovies).distinctBy { it.id }

    suspend fun getTrendingMovies(): Result<List<Movie>> = withContext(Dispatchers.IO) {
        try {
            if (isTrendingCacheValid()) {
                return@withContext Result.success(cachedTrendingMovies)
            }
            val response = OmegaTechClient.api.getTrending()
            if (!response.isSuccessful) {
                throw Exception("HTTP ${response.code()}")
            }
            val body = response.body()
            if (body == null || !body.success || body.statusCode != 200) {
                throw Exception(body?.error ?: "Gagal memuat trending")
            }

            val movies = body.data?.subjectList.orEmpty()
                .filter { it.hasResource && !it.isPornographic }
                .mapIndexedNotNull { index, sub ->
                    OmegaTechParser.mapSubjectToMovie(
                        subject = sub,
                        isFeatured = index == 0,
                        isPopular = true
                    )
                }
                .distinctBy { it.id }

            cachedTrendingMovies = movies
            trendingFetchedAt = System.currentTimeMillis()
            cacheMovies(movies)
            Result.success(movies)
        } catch (e: Exception) {
            if (cachedTrendingMovies.isNotEmpty()) {
                return@withContext Result.success(cachedTrendingMovies)
            }
            // Fallback ke TMDB API agar beranda tetap tampil penuh meski OmegaTech sedang limit
            runCatching {
                val tmdb = ApiClient.tmdbService.getTrendingMovies(ApiClient.tmdbApiKey)
                val mapped = tmdb.results.map { MovieMapper.fromDto(it) }.filter { it.posterUrl.isNotBlank() }
                if (mapped.isNotEmpty()) {
                    cachedTrendingMovies = mapped
                    trendingFetchedAt = System.currentTimeMillis()
                    cacheMovies(mapped)
                }
                mapped
            }.fold(
                onSuccess = { if (it.isNotEmpty()) Result.success(it) else Result.failure(e) },
                onFailure = { Result.failure(e) }
            )
        }
    }

    suspend fun getPopularMovies(): Result<List<Movie>> = withContext(Dispatchers.IO) {
        try {
            ensureHomeLoaded()
            Result.success(cachedPopularMovies)
        } catch (e: Exception) {
            if (cachedPopularMovies.isNotEmpty()) return@withContext Result.success(cachedPopularMovies)
            runCatching {
                val tmdb = ApiClient.tmdbService.getPopularMovies(ApiClient.tmdbApiKey)
                val mapped = tmdb.results.map { MovieMapper.fromDto(it) }.filter { it.posterUrl.isNotBlank() }
                if (mapped.isNotEmpty()) {
                    cachedPopularMovies = mapped
                    cacheMovies(mapped)
                }
                mapped
            }.fold(
                onSuccess = { if (it.isNotEmpty()) Result.success(it) else Result.failure(e) },
                onFailure = { Result.failure(e) }
            )
        }
    }

    /**
     * Bagian "Untukmu" di Beranda:
     * Berisi film kartun & superhero terkenal seperti Spider-Man, Frozen, Marvel,
     * Avengers, Kung Fu Panda, Toy Story, Zootopia, Minions, dll.
     * Mengambil dari TMDB agar cepat dan tidak memicu rate-limit OmegaTech saat startup.
     */
    suspend fun getForYouMovies(): Result<List<Movie>> = withContext(Dispatchers.IO) {
        try {
            if (isForYouCacheValid()) {
                return@withContext Result.success(cachedForYouMovies)
            }

            val featuredQueries = listOf(
                "Spider-Man",
                "Frozen",
                "Avengers",
                "Kung Fu Panda",
                "Toy Story",
                "Minions",
                "Zootopia",
                "Marvel"
            )

            val perQueryLists: List<List<Movie>> = coroutineScope {
                featuredQueries.map { query ->
                    async {
                        runCatching {
                            val resp = ApiClient.tmdbService.searchMovies(
                                apiKey = ApiClient.tmdbApiKey,
                                query = query,
                                page = 1
                            )
                            resp.results
                                .map { MovieMapper.fromDto(it) }
                                .filter { it.posterUrl.isNotBlank() }
                                .take(3)
                        }.getOrDefault(emptyList())
                    }
                }.awaitAll()
            }

            // Interleave round-robin agar variasi judul langsung terlihat di urutan awal
            val interleaved = mutableListOf<Movie>()
            val maxPerBucket = perQueryLists.maxOfOrNull { it.size } ?: 0
            for (rank in 0 until maxPerBucket) {
                for (bucket in perQueryLists) {
                    bucket.getOrNull(rank)?.let { interleaved.add(it) }
                }
            }

            var curated = interleaved.distinctBy { it.id }.take(24)

            if (curated.isEmpty()) {
                val keywords = listOf("spider", "frozen", "marvel", "avenger", "kung fu panda", "toy story", "minion", "zootopia", "moana")
                curated = (cachedHomeMovies + cachedTrendingMovies)
                    .distinctBy { it.id }
                    .filter { m ->
                        val titleLower = m.title.lowercase()
                        keywords.any { titleLower.contains(it) } ||
                            m.genres.any { g ->
                                g.contains("Animation", true) || g.contains("Animasi", true) || g.contains("Family", true) || g.contains("Cartoon", true)
                            }
                    }
                    .take(24)
            }

            if (curated.isNotEmpty()) {
                cachedForYouMovies = curated
                forYouFetchedAt = System.currentTimeMillis()
                cacheMovies(curated)
            }
            Result.success(curated)
        } catch (e: Exception) {
            if (cachedForYouMovies.isNotEmpty()) Result.success(cachedForYouMovies) else Result.failure(e)
        }
    }

    suspend fun getNowPlayingMovies(): Result<List<Movie>> = withContext(Dispatchers.IO) {
        try {
            ensureHomeLoaded()
            Result.success(cachedLatestSeriesAndMovies)
        } catch (e: Exception) {
            if (cachedLatestSeriesAndMovies.isNotEmpty()) return@withContext Result.success(cachedLatestSeriesAndMovies)
            runCatching {
                val tmdb = ApiClient.tmdbService.getNowPlayingMovies(ApiClient.tmdbApiKey)
                val mapped = tmdb.results.map { MovieMapper.fromDto(it) }.filter { it.posterUrl.isNotBlank() }
                if (mapped.isNotEmpty()) {
                    cachedLatestSeriesAndMovies = mapped
                    cacheMovies(mapped)
                }
                mapped
            }.fold(
                onSuccess = { if (it.isNotEmpty()) Result.success(it) else Result.failure(e) },
                onFailure = { Result.failure(e) }
            )
        }
    }

    suspend fun getMoviesByGenre(genreId: Int): Result<List<Movie>> = withContext(Dispatchers.IO) {
        try {
            ensureHomeLoaded()
            Result.success(cachedActionMovies)
        } catch (e: Exception) {
            if (cachedActionMovies.isNotEmpty()) return@withContext Result.success(cachedActionMovies)
            runCatching {
                val tmdb = ApiClient.tmdbService.getMoviesByGenre(ApiClient.tmdbApiKey, genreId)
                val mapped = tmdb.results.map { MovieMapper.fromDto(it) }.filter { it.posterUrl.isNotBlank() }
                if (mapped.isNotEmpty()) {
                    cachedActionMovies = mapped
                    cacheMovies(mapped)
                }
                mapped
            }.fold(
                onSuccess = { if (it.isNotEmpty()) Result.success(it) else Result.failure(e) },
                onFailure = { Result.failure(e) }
            )
        }
    }

    suspend fun searchMovies(query: String): Result<List<Movie>> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        try {
            if (cleanQuery.isBlank()) {
                val forYou = getForYouMovies().getOrDefault(emptyList())
                val trending = getTrendingMovies().getOrDefault(emptyList())
                val combined = (forYou + trending).distinctBy { it.id }
                if (combined.isNotEmpty()) return@withContext Result.success(combined)
                ensureHomeLoaded()
                return@withContext Result.success(cachedPopularMovies)
            }

            if (!isOmegaRateLimited()) {
                val response = OmegaTechClient.api.search(query = cleanQuery, page = 1)
                if (response.code() == 403 || response.code() == 429) {
                    omegaRateLimitedUntilMs = System.currentTimeMillis() + 3 * 60 * 1000L
                    throw Exception("OmegaTech rate limited HTTP ${response.code()}")
                }
                if (!response.isSuccessful) {
                    throw Exception("HTTP ${response.code()}")
                }
                val body = response.body()
                if (body == null || !body.success || body.statusCode != 200) {
                    throw Exception(body?.error ?: "Pencarian gagal")
                }

                val rawItems = body.data?.allSubjects().orEmpty()
                val movies = rawItems
                    .filter { it.hasResource && !it.isPornographic }
                    .mapNotNull { OmegaTechParser.mapSubjectToMovie(it) }
                    .distinctBy { it.id }

                if (movies.isNotEmpty()) {
                    cacheMovies(movies)
                    return@withContext Result.success(movies)
                }
            }
            throw Exception("OmegaTech empty or cooldown")
        } catch (e: Exception) {
            android.util.Log.d("MovieRepository", "searchMovies('$cleanQuery') fallback TMDB: ${e.message}")
            if (cleanQuery.isNotBlank()) {
                runCatching {
                    val tmdb = ApiClient.tmdbService.searchMovies(ApiClient.tmdbApiKey, cleanQuery)
                    val mapped = tmdb.results.map { MovieMapper.fromDto(it) }.filter { it.posterUrl.isNotBlank() }
                    android.util.Log.d("MovieRepository", "TMDB searchMovies('$cleanQuery') -> ${mapped.size} items")
                    if (mapped.isNotEmpty()) {
                        cacheMovies(mapped)
                        mapped
                    } else {
                        memoryCache.values.filter { it.title.contains(cleanQuery, ignoreCase = true) }.toList()
                    }
                }.fold(
                    onSuccess = { Result.success(it) },
                    onFailure = { err ->
                        android.util.Log.e("MovieRepository", "TMDB searchMovies('$cleanQuery') failed: ${err.message}", err)
                        val local = memoryCache.values.filter { it.title.contains(cleanQuery, ignoreCase = true) }.toList()
                        if (local.isNotEmpty()) Result.success(local) else Result.failure(e)
                    }
                )
            } else {
                Result.failure(e)
            }
        }
    }

    /**
     * Memuat detail lengkap (sinopsis, cast, director, seasons, trailer) dari OmegaTech action=detail.
     */
    suspend fun getMovieDetails(
        movieId: String,
        detailPathHint: String? = null,
        titleHint: String? = null
    ): Result<Movie> = withContext(Dispatchers.IO) {
        detailCache[movieId]?.let { return@withContext Result.success(it) }

        val cachedSummary = memoryCache[movieId]
        var resolvedSubjectId = movieId
        var resolvedDetailPath = detailPathHint?.takeIf { it.isNotBlank() }
            ?: cachedSummary?.detailPath?.takeIf { it.isNotBlank() }
            ?: ""

        // Migrasi halus untuk item lama (Watchlist / Continue Watching dari versi sebelumnya) yang belum menyimpan detailPath
        if (resolvedDetailPath.isBlank() && !titleHint.isNullOrBlank()) {
            val searchResult = searchMovies(titleHint).getOrDefault(emptyList())
            val matched = searchResult.firstOrNull { it.id == movieId }
                ?: searchResult.firstOrNull { it.title.equals(titleHint, ignoreCase = true) }
                ?: searchResult.firstOrNull()
            if (matched != null && matched.detailPath.isNotBlank()) {
                resolvedSubjectId = matched.id
                resolvedDetailPath = matched.detailPath
            }
        }

        if (resolvedDetailPath.isBlank()) {
            val tmdbId = movieId.toIntOrNull()
            if (tmdbId != null) {
                val tmdbDetail = runCatching {
                    MovieMapper.fromDetailDto(ApiClient.tmdbService.getMovieDetails(tmdbId, ApiClient.tmdbApiKey))
                }.getOrNull()
                if (tmdbDetail != null) {
                    detailCache[movieId] = tmdbDetail
                    return@withContext Result.success(tmdbDetail)
                }
            }
            return@withContext if (cachedSummary != null) {
                Result.success(cachedSummary)
            } else {
                Result.failure(Exception("Detail film tidak ditemukan di katalog MovieBox-pro. Silakan cari judul film ini lewat pencarian."))
            }
        }

        try {
            val response = OmegaTechClient.api.getDetail(
                subjectId = resolvedSubjectId,
                detailPath = resolvedDetailPath
            )
            if (!response.isSuccessful) {
                return@withContext if (cachedSummary != null) {
                    Result.success(cachedSummary)
                } else {
                    Result.failure(Exception("Gagal memuat detail (HTTP ${response.code()})"))
                }
            }

            val body = response.body()
            val subject = body?.data?.subject
            if (body == null || !body.success || body.statusCode != 200 || subject == null) {
                return@withContext if (cachedSummary != null) {
                    Result.success(cachedSummary)
                } else {
                    Result.failure(Exception(body?.error ?: "Detail film tidak tersedia"))
                }
            }

            val mapped = OmegaTechParser.mapSubjectToMovie(
                subject = subject,
                detailData = body.data
            ) ?: return@withContext Result.failure(Exception("Format detail film tidak valid"))

            val finalMovie = if (mapped.detailPath.isBlank()) {
                mapped.copy(detailPath = resolvedDetailPath)
            } else {
                mapped
            }

            detailCache[finalMovie.id] = finalMovie
            memoryCache[finalMovie.id] = finalMovie
            Result.success(finalMovie)
        } catch (e: Exception) {
            if (cachedSummary != null) {
                Result.success(cachedSummary)
            } else {
                Result.failure(e)
            }
        }
    }

    /**
     * Memuat daftar Film Serupa langsung dari endpoint OmegaTech action=recommend.
     */
    suspend fun getSimilarMovies(movieId: String, currentMovie: Movie? = null): Result<List<Movie>> = withContext(Dispatchers.IO) {
        try {
            val targetId = currentMovie?.id?.takeIf { it.isNotBlank() } ?: movieId
            val response = OmegaTechClient.api.getRecommend(subjectId = targetId)
            if (response.isSuccessful) {
                val body = response.body()
                if (body != null && body.success && body.statusCode == 200) {
                    val raw = body.data?.items ?: body.data?.subjectList ?: emptyList()
                    val recommended = raw
                        .filter { it.hasResource && !it.isPornographic && it.subjectId != targetId }
                        .mapNotNull { OmegaTechParser.mapSubjectToMovie(it) }
                        .distinctBy { it.id }
                        .take(12)
                    if (recommended.isNotEmpty()) {
                        cacheMovies(recommended)
                        return@withContext Result.success(recommended)
                    }
                }
            }
        } catch (_: Exception) {
            // Fallback ke kemiripan genre dari katalog cache MovieBox-pro
        }

        val target = currentMovie ?: memoryCache[movieId]
        val pool = memoryCache.values.filter { it.id != movieId }
        val localSimilar = if (target != null && target.genres.isNotEmpty()) {
            val targetGenres = target.genres.map { it.lowercase() }.toSet()
            pool.sortedByDescending { candidate ->
                candidate.genres.count { targetGenres.contains(it.lowercase()) }
            }.take(10)
        } else {
            pool.take(10)
        }
        Result.success(localSimilar)
    }

    fun getFeaturedMovie(): Movie? {
        return cachedTrendingMovies.firstOrNull()
            ?: cachedPopularMovies.firstOrNull()
            ?: memoryCache.values.firstOrNull()
    }

    fun getAllMovies(): List<Movie> {
        return memoryCache.values.toList()
    }
}
