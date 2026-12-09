package com.cinemahub.app.ui.detail

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.core.download.VideoDownloadManager
import com.cinemahub.app.core.premium.PremiumManager
import com.cinemahub.app.core.progress.WatchProgressManager
import com.cinemahub.app.core.ui.AmbientColorHelper
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.core.ui.CinemaCarouselHelper
import com.cinemahub.app.core.wishlist.WishlistManager
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.data.model.StreamResponse
import com.cinemahub.app.data.model.VideoQualityStream
import com.cinemahub.app.data.repository.StreamRepository
import com.cinemahub.app.databinding.ActivityMovieDetailBinding
import com.cinemahub.app.ui.adapter.CastAdapter
import com.cinemahub.app.ui.adapter.MovieCardAdapter
import com.cinemahub.app.ui.player.PlayerActivity
import com.cinemahub.app.ui.premium.PremiumBottomSheetFragment
import com.cinemahub.app.ui.viewmodel.DetailViewModel
import kotlinx.coroutines.launch
import java.util.Locale

class MovieDetailActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MOVIE_ID = "extra_movie_id"
        const val EXTRA_DETAIL_PATH = "extra_detail_path"
        const val EXTRA_MOVIE_TITLE = "extra_movie_title"
        const val EXTRA_START_POSITION_MS = "extra_start_position_ms"
        const val EXTRA_SEASON = "extra_season"
        const val EXTRA_EPISODE = "extra_episode"
    }

    private lateinit var binding: ActivityMovieDetailBinding
    private val viewModel: DetailViewModel by viewModels()

    private var currentMovieId: String? = null
    private var initialDetailPath: String? = null
    private var initialTitleHint: String? = null
    private var currentTrailerKey: String? = null
    private var currentTrailerUrl: String? = null
    private var currentMovie: Movie? = null
    private var startPositionMs: Long = 0L

    // State Season & Episode (0/0 untuk Film; >= 1 untuk Serial TV)
    private var selectedSeason: Int = 0
    private var selectedEpisode: Int = 0

    private var similarAdapter: MovieCardAdapter? = null
    private val wishlistManager by lazy { WishlistManager.getInstance(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMovieDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        currentMovieId = intent.getStringExtra(EXTRA_MOVIE_ID)
        initialDetailPath = intent.getStringExtra(EXTRA_DETAIL_PATH)
        initialTitleHint = intent.getStringExtra(EXTRA_MOVIE_TITLE)
        selectedSeason = intent.getIntExtra(EXTRA_SEASON, 0)
        selectedEpisode = intent.getIntExtra(EXTRA_EPISODE, 0)

        if (currentMovieId.isNullOrEmpty()) {
            Toast.makeText(this, "Film tidak ditemukan", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        startPositionMs = intent.getLongExtra(EXTRA_START_POSITION_MS, 0L)
        val savedProgress = WatchProgressManager.getProgress(this, currentMovieId ?: "")
        if (savedProgress != null) {
            if (startPositionMs == 0L) startPositionMs = savedProgress.positionMs
            if (initialDetailPath.isNullOrBlank() && savedProgress.detailPath.isNotBlank()) {
                initialDetailPath = savedProgress.detailPath
            }
            if (selectedSeason == 0 && savedProgress.season > 0) selectedSeason = savedProgress.season
            if (selectedEpisode == 0 && savedProgress.episode > 0) selectedEpisode = savedProgress.episode
        }

        setupListeners()
        observeViewModel()
        updateWatchButtonLabel()
        CinemaAnimations.animatePageReveal(binding.root, 260L)

        currentMovieId?.let {
            viewModel.loadMovie(it, initialDetailPath, initialTitleHint)
        }
    }

    override fun onResume() {
        super.onResume()
        updateWatchButtonLabel()
    }

    private fun updateWatchButtonLabel() {
        val id = currentMovie?.id ?: currentMovieId ?: return
        val progress = WatchProgressManager.getProgress(this, id)
        val movie = currentMovie
        val epPrefix = if (movie?.isSeries == true && selectedSeason > 0 && selectedEpisode > 0) {
            "S${selectedSeason}E${selectedEpisode} • "
        } else {
            ""
        }

        if (progress != null && progress.positionMs > 2000 &&
            progress.season == selectedSeason && progress.episode == selectedEpisode
        ) {
            startPositionMs = progress.positionMs
            val remainMin = progress.remainingMinutes
            binding.btnWatchMovie.text = if (remainMin > 0) {
                "${epPrefix}Lanjutkan (${remainMin}m)"
            } else {
                "${epPrefix}Lanjutkan Menonton"
            }
        } else {
            startPositionMs = 0L
            binding.btnWatchMovie.text = if (epPrefix.isNotEmpty()) {
                "Tonton S${selectedSeason}E${selectedEpisode}"
            } else {
                getString(R.string.btn_watch)
            }
        }
    }

    private fun setupListeners() {
        CinemaAnimations.attachPressEffect(binding.btnBack, 0.92f)
        CinemaAnimations.attachPressEffect(binding.btnWishlist, 0.92f)
        CinemaAnimations.attachPressEffect(binding.btnWatchMovie, 0.97f)
        CinemaAnimations.attachPressEffect(binding.btnDownloadMovie, 0.97f)
        CinemaAnimations.attachPressEffect(binding.btnWatchTrailer, 0.97f)

        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnWishlist.setOnClickListener {
            val movie = currentMovie
            if (movie != null) {
                when (wishlistManager.toggleWishlistWithStatus(movie)) {
                    WishlistManager.ToggleResult.ADDED -> {
                        updateWishlistIcon(true)
                        Toast.makeText(this, "Ditambahkan ke Wishlist Profil", Toast.LENGTH_SHORT).show()
                    }
                    WishlistManager.ToggleResult.REMOVED -> {
                        updateWishlistIcon(false)
                        Toast.makeText(this, "Dihapus dari Wishlist Profil", Toast.LENGTH_SHORT).show()
                    }
                    WishlistManager.ToggleResult.LIMIT_REACHED -> {
                        AlertDialog.Builder(this)
                            .setTitle("Batas Watchlist Tercapai")
                            .setMessage("Pengguna gratis dibatasi maksimal 30 film di Wishlist.\n\nUpgrade ke CinemaHub VIP (mulai Rp 5.000) untuk menikmati Watchlist, Unduh Offline, dan Streaming 1080p tanpa batas.")
                            .setPositiveButton("Lihat Paket VIP") { _, _ ->
                                PremiumBottomSheetFragment.newInstance()
                                    .show(supportFragmentManager, PremiumBottomSheetFragment.TAG)
                            }
                            .setNegativeButton("Nanti", null)
                            .show()
                    }
                }
            }
        }

        binding.btnRetryDetail.setOnClickListener {
            currentMovieId?.let { viewModel.loadMovie(it, initialDetailPath, initialTitleHint) }
        }

        binding.btnSelectSeason.setOnClickListener {
            showSeasonPickerDialog()
        }

        binding.btnSelectEpisode.setOnClickListener {
            showEpisodePickerDialog()
        }

        binding.btnWatchMovie.setOnClickListener {
            val movie = currentMovie ?: return@setOnClickListener
            fetchStreamAndExecute(movie, forDownload = false)
        }

        binding.btnDownloadMovie.setOnClickListener {
            val movie = currentMovie ?: return@setOnClickListener
            if (!PremiumManager.isPremium(this)) {
                showVipDownloadRequiredDialog {
                    fetchStreamAndExecute(movie, forDownload = true)
                }
                return@setOnClickListener
            }
            fetchStreamAndExecute(movie, forDownload = true)
        }

        binding.btnWatchTrailer.setOnClickListener {
            val directTrailer = currentTrailerUrl
            val ytKey = currentTrailerKey
            val movie = currentMovie
            when {
                !directTrailer.isNullOrBlank() && movie != null -> {
                    val trailerStream = StreamResponse(
                        success = true,
                        statusCode = 200,
                        source = "OmegaTech Trailer",
                        subjectId = movie.id,
                        detailPath = movie.detailPath,
                        title = "${movie.title} (Trailer)",
                        primaryStreamUrl = directTrailer,
                        primaryStreamType = "mp4",
                        bestQualityUrl = directTrailer,
                        qualities = listOf(
                            VideoQualityStream(
                                quality = "Trailer",
                                resolution = 480,
                                format = "mp4",
                                streamUrl = directTrailer,
                                downloadUrl = directTrailer
                            )
                        )
                    )
                    launchPlayer(movie, trailerStream, isTrailer = true)
                }
                !ytKey.isNullOrBlank() -> {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$ytKey")))
                }
                else -> {
                    Toast.makeText(this, "Trailer tidak tersedia untuk tayangan ini", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun fetchStreamAndExecute(movie: Movie, forDownload: Boolean) {
        val se = if (movie.isSeries) selectedSeason.coerceAtLeast(1) else 0
        val ep = if (movie.isSeries) selectedEpisode.coerceAtLeast(1) else 0

        if (movie.detailPath.isBlank() && movie.title.isBlank()) {
            Toast.makeText(this, "Data film belum lengkap. Silakan buka ulang dari katalog.", Toast.LENGTH_LONG).show()
            return
        }

        val cached = StreamRepository.getCachedStream(movie.id, movie.detailPath, se, ep, movie.title)
        if (cached != null && cached.hasPlayableStream()) {
            if (forDownload) {
                showDownloadQualityDialog(movie, cached, se, ep)
            } else {
                launchPlayer(movie, cached)
            }
            return
        }

        setActionButtonsBusy(true, if (forDownload) "Memuat Opsi Unduhan..." else "Menyiapkan Video...")

        lifecycleScope.launch {
            try {
                val streamResponse = StreamRepository.getStreamForMedia(
                    subjectId = movie.id,
                    detailPath = movie.detailPath,
                    season = se,
                    episode = ep,
                    title = movie.title,
                    year = movie.releaseYear
                )

                setActionButtonsBusy(false)

                if (streamResponse.hasPlayableStream()) {
                    if (forDownload) {
                        showDownloadQualityDialog(movie, streamResponse, se, ep)
                    } else {
                        launchPlayer(movie, streamResponse)
                    }
                } else {
                    showStreamUnavailableDialog(
                        streamResponse.message ?: "Sumber video belum tersedia untuk tayangan ini."
                    )
                }
            } catch (e: Exception) {
                setActionButtonsBusy(false)
                showStreamUnavailableDialog(
                    "Gagal menghubungi server streaming: ${e.localizedMessage ?: "Periksa koneksi internet Anda."}"
                )
            }
        }
    }

    private fun setActionButtonsBusy(busy: Boolean, label: String = "") {
        binding.pbDetailLoading.visibility = if (busy) View.VISIBLE else View.GONE
        binding.btnWatchMovie.isEnabled = !busy
        binding.btnDownloadMovie.isEnabled = !busy
        if (busy && label.isNotBlank()) {
            binding.btnWatchMovie.text = label
        } else {
            updateWatchButtonLabel()
        }
    }

    private fun showStreamUnavailableDialog(message: String) {
        AlertDialog.Builder(this)
            .setTitle("Stream Tidak Tersedia")
            .setMessage(message)
            .setPositiveButton("Mengerti", null)
            .show()
    }

    private fun showVipDownloadRequiredDialog(onUnlocked: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle("Fitur Unduh Eksklusif VIP")
            .setMessage("Unduh film & serial MP4 untuk ditonton offline khusus untuk member CinemaHub VIP.\n\nTersedia pilihan paket 1 Bulan, 12 Bulan, hingga Selamanya mulai Rp 5.000.")
            .setPositiveButton("Upgrade VIP") { _, _ ->
                PremiumBottomSheetFragment.newInstance {
                    onUnlocked()
                }.show(supportFragmentManager, PremiumBottomSheetFragment.TAG)
            }
            .setNegativeButton("Nanti", null)
            .show()
    }

    private fun showDownloadQualityDialog(
        movie: Movie,
        streamResponse: StreamResponse,
        season: Int,
        episode: Int
    ) {
        if (!PremiumManager.isPremium(this)) {
            showVipDownloadRequiredDialog {
                showDownloadQualityDialog(movie, streamResponse, season, episode)
            }
            return
        }

        val qualities = streamResponse.qualities
        if (qualities.isEmpty()) {
            showStreamUnavailableDialog("Tidak ada pilihan kualitas unduhan untuk tayangan ini.")
            return
        }

        val labels = qualities.map { q -> "⬇ ${q.displayLabel()}" }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Pilih Kualitas Unduhan MP4 (VIP)")
            .setItems(labels) { _, which ->
                val chosen = qualities[which]
                val result = VideoDownloadManager.enqueueDownload(
                    context = this,
                    title = movie.title,
                    qualityStream = chosen,
                    season = season,
                    episode = episode
                )
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showSeasonPickerDialog() {
        val seasons = currentMovie?.seasons.orEmpty()
        if (seasons.isEmpty()) return

        val labels = seasons.map { "Season ${it.seasonNumber} (${it.episodeCount} Episode)" }.toTypedArray()
        val checked = seasons.indexOfFirst { it.seasonNumber == selectedSeason }.coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("Pilih Season")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val chosen = seasons[which]
                selectedSeason = chosen.seasonNumber
                selectedEpisode = 1
                updateSeriesSelectorUI()
                updateWatchButtonLabel()
                prefetchCurrentSelection()
                dialog.dismiss()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showEpisodePickerDialog() {
        val seasonObj = currentMovie?.seasons?.firstOrNull { it.seasonNumber == selectedSeason } ?: return
        val epCount = seasonObj.episodeCount.coerceAtLeast(1)
        val labels = (1..epCount).map { "Episode $it" }.toTypedArray()
        val checked = (selectedEpisode - 1).coerceIn(0, epCount - 1)

        AlertDialog.Builder(this)
            .setTitle("Pilih Episode (Season $selectedSeason)")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                selectedEpisode = which + 1
                updateSeriesSelectorUI()
                updateWatchButtonLabel()
                prefetchCurrentSelection()
                dialog.dismiss()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun updateSeriesSelectorUI() {
        val movie = currentMovie
        if (movie != null && movie.isSeries && movie.seasons.isNotEmpty()) {
            if (selectedSeason <= 0 || movie.seasons.none { it.seasonNumber == selectedSeason }) {
                selectedSeason = movie.seasons.first().seasonNumber
            }
            val currentSeasonObj = movie.seasons.first { it.seasonNumber == selectedSeason }
            if (selectedEpisode <= 0 || selectedEpisode > currentSeasonObj.episodeCount) {
                selectedEpisode = 1
            }

            binding.layoutSeriesSelector.visibility = View.VISIBLE
            binding.tvSelectedEpisodeInfo.text =
                "Serial TV • Season $selectedSeason • Episode $selectedEpisode dari ${currentSeasonObj.episodeCount}"
            binding.btnSelectSeason.text = "Season $selectedSeason ▾"
            binding.btnSelectEpisode.text = "Episode $selectedEpisode ▾"
        } else {
            selectedSeason = 0
            selectedEpisode = 0
            binding.layoutSeriesSelector.visibility = View.GONE
        }
    }

    private fun prefetchCurrentSelection() {
        val movie = currentMovie ?: return
        if (movie.detailPath.isBlank() && movie.title.isBlank()) return
        val se = if (movie.isSeries) selectedSeason.coerceAtLeast(1) else 0
        val ep = if (movie.isSeries) selectedEpisode.coerceAtLeast(1) else 0
        StreamRepository.prefetchStream(
            title = movie.title,
            subjectId = movie.id,
            detailPath = movie.detailPath,
            season = se,
            episode = ep,
            year = movie.releaseYear
        )
    }

    private fun observeViewModel() {
        viewModel.isLoading.observe(this) { isLoading ->
            binding.pbDetailLoading.visibility = if (isLoading) View.VISIBLE else View.GONE
        }

        viewModel.errorMessage.observe(this) { error ->
            if (!error.isNullOrEmpty()) {
                binding.layoutDetailError.visibility = View.VISIBLE
                binding.tvDetailErrorMessage.text = error
            } else {
                binding.layoutDetailError.visibility = View.GONE
            }
        }

        viewModel.movieDetail.observe(this) { movie ->
            if (movie != null) {
                bindMovieDetails(movie)
            }
        }

        viewModel.similarMovies.observe(this) { list ->
            if (list.isNotEmpty()) {
                binding.layoutSimilarMovies.visibility = View.VISIBLE
                if (similarAdapter == null) {
                    similarAdapter = MovieCardAdapter(list) { similarMovie ->
                        val intent = Intent(this@MovieDetailActivity, MovieDetailActivity::class.java).apply {
                            putExtra(EXTRA_MOVIE_ID, similarMovie.id)
                            putExtra(EXTRA_DETAIL_PATH, similarMovie.detailPath)
                            putExtra(EXTRA_MOVIE_TITLE, similarMovie.title)
                        }
                        startActivity(intent)
                        @Suppress("DEPRECATION")
                        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                    }
                    binding.rvSimilarMovies.layoutManager = LinearLayoutManager(
                        this@MovieDetailActivity,
                        LinearLayoutManager.HORIZONTAL,
                        false
                    )
                    binding.rvSimilarMovies.setHasFixedSize(true)
                    binding.rvSimilarMovies.adapter = similarAdapter
                    CinemaCarouselHelper.attach(binding.rvSimilarMovies)
                } else {
                    similarAdapter?.updateData(list)
                }
            } else {
                binding.layoutSimilarMovies.visibility = View.GONE
            }
        }
    }

    private fun launchPlayer(movie: Movie, streamResponse: StreamResponse, isTrailer: Boolean = false) {
        val displayTitle = if (!isTrailer && movie.isSeries && selectedSeason > 0 && selectedEpisode > 0) {
            "${movie.title} • S${selectedSeason}E${selectedEpisode}"
        } else if (isTrailer) {
            "${movie.title} (Trailer)"
        } else {
            movie.title
        }

        val intent = Intent(this@MovieDetailActivity, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_MOVIE_TITLE, displayTitle)
            putExtra(PlayerActivity.EXTRA_STREAM_RESPONSE, streamResponse)
            putExtra(PlayerActivity.EXTRA_TMDB_ID, movie.id)
            putExtra(PlayerActivity.EXTRA_DETAIL_PATH, movie.detailPath)
            putExtra(PlayerActivity.EXTRA_SEASON, if (isTrailer) 0 else selectedSeason)
            putExtra(PlayerActivity.EXTRA_EPISODE, if (isTrailer) 0 else selectedEpisode)
            putExtra(PlayerActivity.EXTRA_IMDB_ID, movie.imdbId)
            putExtra(PlayerActivity.EXTRA_MOVIE_YEAR, movie.releaseYear)
            putExtra(PlayerActivity.EXTRA_POSTER_URL, movie.posterUrl)
            putExtra(PlayerActivity.EXTRA_BACKDROP_URL, movie.backdropUrl)
            putExtra(PlayerActivity.EXTRA_START_POSITION_MS, if (isTrailer) 0L else startPositionMs)
        }
        startActivity(intent)
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun bindMovieDetails(movie: Movie) {
        currentMovie = movie
        currentTrailerKey = movie.trailerKey
        currentTrailerUrl = movie.trailerUrl

        updateSeriesSelectorUI()
        updateWatchButtonLabel()
        prefetchCurrentSelection()

        val isSaved = wishlistManager.isWishlisted(movie.id)
        updateWishlistIcon(isSaved)

        binding.ivDetailBackdrop.load(movie.backdropUrl.ifEmpty { movie.posterUrl }) {
            crossfade(true)
            placeholder(R.drawable.placeholder_backdrop)
            error(R.drawable.placeholder_backdrop)
            target(
                onSuccess = { drawable ->
                    binding.ivDetailBackdrop.setImageDrawable(drawable)
                    AmbientColorHelper.animateAmbientBackdrop(binding.viewDetailAmbient, drawable)
                }
            )
        }

        binding.ivDetailPoster.load(movie.posterUrl) {
            crossfade(true)
            placeholder(R.drawable.placeholder_poster)
            error(R.drawable.placeholder_poster)
        }

        binding.tvDetailTitle.text = movie.title
        binding.tvDetailRating.text = String.format(Locale.US, "%.1f", movie.rating)
        binding.tvDetailRatingCount.text = "(${movie.ratingCount})"
        binding.tvDetailYear.text = movie.releaseYear.toString()
        binding.tvDetailAgeRating.text = movie.ageRating
        binding.tvDetailDuration.text = movie.duration

        binding.layoutGenres.removeAllViews()
        for (genre in movie.genres) {
            val genreBadge = TextView(this).apply {
                text = genre
                textSize = 11f
                setTextColor(ContextCompat.getColor(this@MovieDetailActivity, R.color.text_primary))
                setBackgroundResource(R.drawable.bg_chip_genre)
                val padH = (10 * resources.displayMetrics.density).toInt()
                val padV = (5 * resources.displayMetrics.density).toInt()
                setPadding(padH, padV, padH, padV)
                val params = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (8 * resources.displayMetrics.density).toInt()
                }
                layoutParams = params
            }
            binding.layoutGenres.addView(genreBadge)
        }

        if (!movie.trailerUrl.isNullOrBlank() || !movie.trailerKey.isNullOrBlank()) {
            binding.btnWatchTrailer.visibility = View.VISIBLE
        } else {
            binding.btnWatchTrailer.visibility = View.GONE
        }

        binding.tvDetailOverview.text = movie.overview

        if (movie.cast.isNotEmpty()) {
            binding.rvCast.layoutManager = LinearLayoutManager(
                this,
                LinearLayoutManager.HORIZONTAL,
                false
            )
            binding.rvCast.adapter = CastAdapter(movie.cast)
            CinemaCarouselHelper.attach(binding.rvCast, enableScaleDepth = false)
        }

        binding.tvDetailDirector.text = movie.director
        binding.tvDetailGenreText.text = movie.genres.joinToString(", ")
    }

    private fun updateWishlistIcon(isWishlisted: Boolean) {
        if (isWishlisted) {
            binding.btnWishlist.setImageResource(R.drawable.ic_bookmark_filled)
            binding.btnWishlist.contentDescription = "Hapus dari Wishlist"
        } else {
            binding.btnWishlist.setImageResource(R.drawable.ic_bookmark)
            binding.btnWishlist.contentDescription = "Simpan ke Wishlist"
        }
    }
}
