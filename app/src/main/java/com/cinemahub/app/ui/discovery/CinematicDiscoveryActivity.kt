package com.cinemahub.app.ui.discovery

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.data.repository.MovieRepository
import com.cinemahub.app.data.repository.StreamRepository
import com.cinemahub.app.databinding.ActivityCinematicDiscoveryBinding
import com.cinemahub.app.ui.detail.MovieDetailFloatingDialog
import com.cinemahub.app.ui.player.PlayerActivity
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/**
 * Cinematic Discovery Mode: eksplorasi satu film per layar dengan artwork penuh,
 * staged reveal, dukungan swipe, tombol navigasi, dan pintasan keyboard.
 */
class CinematicDiscoveryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCinematicDiscoveryBinding
    private var catalog: List<Movie> = emptyList()
    private var currentIndex: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCinematicDiscoveryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupListeners()
        setupSwipeGesture()
        loadCatalog()
    }

    private fun setupListeners() {
        CinemaAnimations.attachPressEffect(binding.btnBackToCatalog, 0.95f)
        CinemaAnimations.attachPressEffect(binding.btnDiscoveryPlay, 0.96f)
        CinemaAnimations.attachPressEffect(binding.btnDiscoveryDetail, 0.96f)
        CinemaAnimations.attachPressEffect(binding.btnDiscoveryPrev, 0.92f)
        CinemaAnimations.attachPressEffect(binding.btnDiscoveryNext, 0.92f)

        binding.btnBackToCatalog.setOnClickListener {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.fragment_enter, R.anim.fragment_exit)
        }

        binding.btnDiscoveryPrev.setOnClickListener { showPrevious() }
        binding.btnDiscoveryNext.setOnClickListener { showNext() }

        binding.btnDiscoveryDetail.setOnClickListener {
            val movie = catalog.getOrNull(currentIndex) ?: return@setOnClickListener
            MovieDetailFloatingDialog.show(supportFragmentManager, movie)
        }

        binding.btnDiscoveryPlay.setOnClickListener {
            val movie = catalog.getOrNull(currentIndex) ?: return@setOnClickListener
            playCurrentMovie(movie)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSwipeGesture() {
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                val startX = e1?.x ?: return false
                val diffX = e2.x - startX
                if (abs(diffX) > 90 && abs(velocityX) > 150) {
                    if (diffX < 0) showNext() else showPrevious()
                    return true
                }
                return false
            }
        })

        binding.discoveryRoot.setOnTouchListener { _, event ->
            detector.onTouchEvent(event)
            false
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_N -> {
                showNext()
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_P -> {
                showPrevious()
                true
            }
            KeyEvent.KEYCODE_ESCAPE -> {
                finish()
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    private fun loadCatalog() {
        val localPool = MovieRepository.getAllMovies()
            .filter { it.backdropUrl.isNotBlank() || it.posterUrl.isNotBlank() }

        if (localPool.isNotEmpty()) {
            catalog = localPool.take(20)
            renderCurrentMovie(direction = 0)
            return
        }

        binding.pbDiscoveryLoading.visibility = View.VISIBLE
        lifecycleScope.launch {
            val trending = MovieRepository.getTrendingMovies().getOrDefault(emptyList())
            val popular = MovieRepository.getPopularMovies().getOrDefault(emptyList())
            catalog = (trending + popular).distinctBy { it.id }.take(20)
            binding.pbDiscoveryLoading.visibility = View.GONE

            if (catalog.isNotEmpty()) {
                renderCurrentMovie(direction = 0)
            } else {
                Toast.makeText(this@CinematicDiscoveryActivity, "Katalog belum tersedia", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    private fun showNext() {
        if (catalog.isEmpty()) return
        currentIndex = (currentIndex + 1) % catalog.size
        renderCurrentMovie(direction = 1)
    }

    private fun showPrevious() {
        if (catalog.isEmpty()) return
        currentIndex = if (currentIndex - 1 < 0) catalog.size - 1 else currentIndex - 1
        renderCurrentMovie(direction = -1)
    }

    private fun renderCurrentMovie(direction: Int) {
        val movie = catalog.getOrNull(currentIndex) ?: return
        binding.tvDiscoveryCounter.text = "${currentIndex + 1} / ${catalog.size}"

        val art = movie.backdropUrl.ifBlank { movie.posterUrl }
        binding.ivDiscoveryArtwork.load(art) {
            crossfade(240)
            placeholder(R.drawable.placeholder_backdrop)
            error(R.drawable.placeholder_backdrop)
        }

        binding.tvDiscoveryTitle.text = movie.title
        binding.tvDiscoveryRating.text = String.format(Locale.US, "%.1f", movie.rating)
        val genres = movie.genres.take(3).joinToString(", ")
        binding.tvDiscoveryMeta.text = "${movie.releaseYear} • $genres • ${movie.duration}"
        binding.tvDiscoveryOverview.text = movie.overview

        // Staged reveal tanpa animasi berlebihan
        if (!CinemaAnimations.isReducedMotionEnabled(this)) {
            val offsetX = when {
                direction > 0 -> 24f
                direction < 0 -> -24f
                else -> 0f
            }
            binding.layoutDiscoveryContent.alpha = 0f
            binding.layoutDiscoveryContent.translationX = offsetX
            binding.layoutDiscoveryContent.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(CinemaAnimations.DURATION_COMPONENT)
                .start()
        }
    }

    private fun playCurrentMovie(movie: Movie) {
        if (movie.detailPath.isBlank()) {
            MovieDetailFloatingDialog.show(supportFragmentManager, movie)
            return
        }
        val se = if (movie.isSeries) 1 else 0
        val ep = if (movie.isSeries) 1 else 0

        binding.pbDiscoveryLoading.visibility = View.VISIBLE
        binding.btnDiscoveryPlay.isEnabled = false

        lifecycleScope.launch {
            val res = StreamRepository.getOmegaStream(
                title = movie.title,
                subjectId = movie.id,
                detailPath = movie.detailPath,
                season = se,
                episode = ep
            )
            binding.pbDiscoveryLoading.visibility = View.GONE
            binding.btnDiscoveryPlay.isEnabled = true

            if (res.hasPlayableStream()) {
                val intent = Intent(this@CinematicDiscoveryActivity, PlayerActivity::class.java).apply {
                    putExtra(PlayerActivity.EXTRA_MOVIE_TITLE, movie.title)
                    putExtra(PlayerActivity.EXTRA_STREAM_RESPONSE, res)
                    putExtra(PlayerActivity.EXTRA_TMDB_ID, movie.id)
                    putExtra(PlayerActivity.EXTRA_DETAIL_PATH, movie.detailPath)
                    putExtra(PlayerActivity.EXTRA_SEASON, se)
                    putExtra(PlayerActivity.EXTRA_EPISODE, ep)
                    putExtra(PlayerActivity.EXTRA_POSTER_URL, movie.posterUrl)
                    putExtra(PlayerActivity.EXTRA_BACKDROP_URL, movie.backdropUrl)
                }
                startActivity(intent)
                @Suppress("DEPRECATION")
                overridePendingTransition(R.anim.fragment_enter, R.anim.fragment_exit)
            } else {
                Toast.makeText(
                    this@CinematicDiscoveryActivity,
                    res.message ?: "Stream belum tersedia untuk judul ini.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
}
