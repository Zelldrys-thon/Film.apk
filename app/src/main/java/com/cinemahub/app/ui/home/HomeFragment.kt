package com.cinemahub.app.ui.home

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.core.updater.GitHubConfigDialog
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.FragmentHomeBinding
import com.cinemahub.app.ui.MainActivity
import com.cinemahub.app.ui.adapter.MovieCardAdapter
import com.cinemahub.app.ui.detail.MovieDetailActivity
import com.cinemahub.app.ui.search.SearchActivity
import com.cinemahub.app.ui.settings.SettingsActivity
import com.cinemahub.app.ui.viewmodel.HomeViewModel
import java.util.Locale
import kotlin.random.Random

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val viewModel: HomeViewModel by viewModels()

    private lateinit var popularAdapter: MovieCardAdapter
    private lateinit var trendingAdapter: MovieCardAdapter
    private lateinit var latestAdapter: MovieCardAdapter
    private lateinit var actionAdapter: MovieCardAdapter

    private var currentFeaturedMovie: Movie? = null
    private var allMoviesPool: MutableList<Movie> = mutableListOf()
    private var rawPopular: List<Movie> = emptyList()
    private var rawTrending: List<Movie> = emptyList()
    private var rawLatest: List<Movie> = emptyList()
    private var rawAction: List<Movie> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupTopBarButtons()
        setupGenreFilterChips()
        setupRecyclerViews()
        setupListeners()
        observeViewModel()
    }

    private fun setupTopBarButtons() {
        // GitHub Update Dialog
        binding.btnGithubUpdate.setOnClickListener {
            val mainActivity = activity as? MainActivity ?: return@setOnClickListener
            GitHubConfigDialog.show(
                activity = mainActivity,
                preferences = mainActivity.updatePreferences,
                updateManager = mainActivity.appUpdateManager,
                coroutineScope = viewLifecycleOwner.lifecycleScope
            )
        }

        // Quick Search Button (Pojok Kanan Atas)
        binding.btnQuickSearch.setOnClickListener {
            startActivity(Intent(requireContext(), SearchActivity::class.java))
        }

        // Settings Button (Pojok Kanan Atas)
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(requireContext(), SettingsActivity::class.java))
        }
    }

    private fun setupGenreFilterChips() {
        binding.chipGroupGenre.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: R.id.chipAll
            val filterKeyword = when (checkedId) {
                R.id.chipAction -> "Action"
                R.id.chipComedy -> "Comedy"
                R.id.chipHorror -> "Horror"
                R.id.chipScifi -> "Sci-Fi"
                R.id.chipDrama -> "Drama"
                R.id.chipAnimation -> "Animation"
                R.id.chipRomance -> "Romance"
                else -> null
            }

            applyGenreFilter(filterKeyword)
        }
    }

    private fun applyGenreFilter(keyword: String?) {
        if (keyword == null) {
            popularAdapter.updateData(rawPopular)
            trendingAdapter.updateData(rawTrending)
            latestAdapter.updateData(rawLatest)
            actionAdapter.updateData(rawAction)
        } else {
            val filter: (Movie) -> Boolean = { m ->
                m.genres.any { g -> g.contains(keyword, ignoreCase = true) }
            }
            popularAdapter.updateData(rawPopular.filter(filter))
            trendingAdapter.updateData(rawTrending.filter(filter))
            latestAdapter.updateData(rawLatest.filter(filter))
            actionAdapter.updateData(rawAction.filter(filter))
        }
    }

    private fun setupRecyclerViews() {
        popularAdapter = MovieCardAdapter(emptyList()) { openDetail(it) }
        binding.rvPopularMovies.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvPopularMovies.adapter = popularAdapter

        trendingAdapter = MovieCardAdapter(emptyList()) { openDetail(it) }
        binding.rvTrendingMovies.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvTrendingMovies.adapter = trendingAdapter

        latestAdapter = MovieCardAdapter(emptyList()) { openDetail(it) }
        binding.rvLatestMovies.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvLatestMovies.adapter = latestAdapter

        actionAdapter = MovieCardAdapter(emptyList()) { openDetail(it) }
        binding.rvActionMovies.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvActionMovies.adapter = actionAdapter
    }

    private fun setupListeners() {
        binding.btnRetryHome.setOnClickListener {
            viewModel.loadHomeData()
        }

        binding.cardFeatured.setOnClickListener {
            currentFeaturedMovie?.let { openDetail(it) }
        }

        binding.btnFeaturedDetail.setOnClickListener {
            currentFeaturedMovie?.let { openDetail(it) }
        }

        binding.btnFeaturedWatch.setOnClickListener {
            currentFeaturedMovie?.let { openDetail(it) }
        }

        // Randomize Movie Button
        binding.btnRandomMovie.setOnClickListener {
            randomizeFeaturedMovie()
        }
    }

    private fun randomizeFeaturedMovie() {
        if (allMoviesPool.isNotEmpty()) {
            val randomIndex = Random.nextInt(allMoviesPool.size)
            val selected = allMoviesPool[randomIndex]
            currentFeaturedMovie = selected
            displayFeaturedMovie(selected)
            Toast.makeText(requireContext(), "Film diacak: ${selected.title}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun observeViewModel() {
        viewModel.isLoading.observe(viewLifecycleOwner) { isLoading ->
            binding.pbHomeLoading.visibility = if (isLoading) View.VISIBLE else View.GONE
        }

        viewModel.errorMessage.observe(viewLifecycleOwner) { error ->
            if (!error.isNullOrEmpty()) {
                binding.layoutHomeError.visibility = View.VISIBLE
                binding.tvHomeErrorMessage.text = error
            } else {
                binding.layoutHomeError.visibility = View.GONE
            }
        }

        viewModel.featuredMovie.observe(viewLifecycleOwner) { movie ->
            if (movie != null) {
                currentFeaturedMovie = movie
                displayFeaturedMovie(movie)
            }
        }

        viewModel.popularMovies.observe(viewLifecycleOwner) { list ->
            rawPopular = list
            updatePool(list)
            popularAdapter.updateData(list)
        }

        viewModel.trendingMovies.observe(viewLifecycleOwner) { list ->
            rawTrending = list
            updatePool(list)
            trendingAdapter.updateData(list)
        }

        viewModel.latestMovies.observe(viewLifecycleOwner) { list ->
            rawLatest = list
            updatePool(list)
            latestAdapter.updateData(list)
        }

        viewModel.genreActionMovies.observe(viewLifecycleOwner) { list ->
            rawAction = list
            updatePool(list)
            actionAdapter.updateData(list)
        }
    }

    private fun updatePool(list: List<Movie>) {
        for (m in list) {
            if (allMoviesPool.none { it.id == m.id }) {
                allMoviesPool.add(m)
            }
        }
    }

    private fun displayFeaturedMovie(movie: Movie) {
        binding.tvFeaturedTitle.text = movie.title
        binding.tvFeaturedRating.text = String.format(Locale.US, "%.1f", movie.rating)
        binding.tvFeaturedYear.text = movie.releaseYear.toString()
        binding.tvFeaturedGenre.text = movie.genres.joinToString(", ")

        binding.ivFeaturedBG.load(movie.backdropUrl.ifEmpty { movie.posterUrl }) {
            crossfade(true)
            placeholder(R.drawable.placeholder_backdrop)
            error(R.drawable.placeholder_backdrop)
        }
    }

    private fun openDetail(movie: Movie) {
        val intent = Intent(requireContext(), MovieDetailActivity::class.java).apply {
            putExtra(MovieDetailActivity.EXTRA_MOVIE_ID, movie.id)
        }
        startActivity(intent)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
