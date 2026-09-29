package com.cinemahub.app.ui.detail

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.ActivityMovieDetailBinding
import com.cinemahub.app.ui.adapter.CastAdapter
import com.cinemahub.app.ui.viewmodel.DetailViewModel
import androidx.lifecycle.lifecycleScope
import com.cinemahub.app.data.repository.StreamRepository
import com.cinemahub.app.ui.player.PlayerActivity
import kotlinx.coroutines.launch
import java.util.Locale

class MovieDetailActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MOVIE_ID = "extra_movie_id"
    }

    private lateinit var binding: ActivityMovieDetailBinding
    private val viewModel: DetailViewModel by viewModels()

    private var currentMovieId: String? = null
    private var currentTrailerKey: String? = null
    private var currentMovie: Movie? = null
    private val wishlistManager by lazy { com.cinemahub.app.core.wishlist.WishlistManager.getInstance(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMovieDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        currentMovieId = intent.getStringExtra(EXTRA_MOVIE_ID)
        if (currentMovieId.isNullOrEmpty()) {
            Toast.makeText(this, "Film tidak ditemukan", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setupListeners()
        observeViewModel()

        currentMovieId?.let { viewModel.loadMovie(it) }
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnWishlist.setOnClickListener {
            val movie = currentMovie
            if (movie != null) {
                val added = wishlistManager.toggleWishlist(movie)
                updateWishlistIcon(added)
                val msg = if (added) "Ditambahkan ke Wishlist Profil" else "Dihapus dari Wishlist Profil"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnRetryDetail.setOnClickListener {
            currentMovieId?.let { viewModel.loadMovie(it) }
        }

        binding.btnWatchMovie.setOnClickListener {
            val movie = currentMovie ?: return@setOnClickListener

            binding.btnWatchMovie.isEnabled = false
            binding.btnWatchMovie.text = "Menghubungkan Server..."
            binding.pbDetailLoading.visibility = View.VISIBLE

            lifecycleScope.launch {
                try {
                    val streamResponse = StreamRepository.getStreamServers(
                        title = movie.title,
                        year = movie.releaseYear,
                        tmdbId = movie.id
                    )

                    binding.pbDetailLoading.visibility = View.GONE
                    binding.btnWatchMovie.isEnabled = true
                    binding.btnWatchMovie.text = getString(R.string.btn_watch)

                    if (streamResponse.servers.isNotEmpty()) {
                        val intent = Intent(this@MovieDetailActivity, PlayerActivity::class.java).apply {
                            putExtra(PlayerActivity.EXTRA_MOVIE_TITLE, movie.title)
                            putExtra(PlayerActivity.EXTRA_STREAM_RESPONSE, streamResponse)
                        }
                        startActivity(intent)
                    } else {
                        Toast.makeText(
                            this@MovieDetailActivity,
                            "Server video belum tersedia untuk film ini",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                } catch (e: Exception) {
                    binding.pbDetailLoading.visibility = View.GONE
                    binding.btnWatchMovie.isEnabled = true
                    binding.btnWatchMovie.text = getString(R.string.btn_watch)
                    Toast.makeText(
                        this@MovieDetailActivity,
                        "Gagal menghubungkan ke server video",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        binding.btnWatchTrailer.setOnClickListener {
            val key = currentTrailerKey
            if (!key.isNullOrEmpty()) {
                val youtubeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$key"))
                startActivity(youtubeIntent)
            } else {
                Toast.makeText(this, "Trailer tidak tersedia untuk film ini", Toast.LENGTH_SHORT).show()
            }
        }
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
    }

    private fun bindMovieDetails(movie: Movie) {
        currentMovie = movie
        currentTrailerKey = movie.trailerKey

        val isSaved = wishlistManager.isWishlisted(movie.id)
        updateWishlistIcon(isSaved)

        // Backdrop & Poster
        binding.ivDetailBackdrop.load(movie.backdropUrl.ifEmpty { movie.posterUrl }) {
            crossfade(true)
            placeholder(R.drawable.placeholder_backdrop)
            error(R.drawable.placeholder_backdrop)
        }

        binding.ivDetailPoster.load(movie.posterUrl) {
            crossfade(true)
            placeholder(R.drawable.placeholder_poster)
            error(R.drawable.placeholder_poster)
        }

        // Title and Metadata
        binding.tvDetailTitle.text = movie.title
        binding.tvDetailRating.text = String.format(Locale.US, "%.1f", movie.rating)
        binding.tvDetailRatingCount.text = "(${movie.ratingCount})"
        binding.tvDetailYear.text = movie.releaseYear.toString()
        binding.tvDetailAgeRating.text = movie.ageRating
        binding.tvDetailDuration.text = movie.duration

        // Dynamic Genre Badges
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

        // Trailer Button Visibility
        if (!movie.trailerKey.isNullOrEmpty()) {
            binding.btnWatchTrailer.visibility = View.VISIBLE
        } else {
            binding.btnWatchTrailer.visibility = View.GONE
        }

        // Synopsis
        binding.tvDetailOverview.text = movie.overview

        // Cast List
        if (movie.cast.isNotEmpty()) {
            binding.rvCast.layoutManager = LinearLayoutManager(
                this,
                LinearLayoutManager.HORIZONTAL,
                false
            )
            binding.rvCast.adapter = CastAdapter(movie.cast)
        }

        // Additional Info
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
