package com.cinemahub.app.ui.home

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.FragmentHomeBinding
import androidx.lifecycle.lifecycleScope
import com.cinemahub.app.core.updater.GitHubConfigDialog
import com.cinemahub.app.ui.MainActivity
import com.cinemahub.app.ui.adapter.MovieCardAdapter
import com.cinemahub.app.ui.detail.MovieDetailActivity
import com.cinemahub.app.ui.viewmodel.HomeViewModel
import java.util.Locale

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val viewModel: HomeViewModel by viewModels()

    private lateinit var popularAdapter: MovieCardAdapter
    private lateinit var trendingAdapter: MovieCardAdapter
    private lateinit var latestAdapter: MovieCardAdapter
    private lateinit var actionAdapter: MovieCardAdapter

    private var currentFeaturedMovie: Movie? = null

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

        setupGithubUpdate()
        setupQuickSearch()
        setupRecyclerViews()
        setupListeners()
        observeViewModel()
    }

    private fun setupGithubUpdate() {
        binding.btnGithubUpdate.setOnClickListener {
            val mainActivity = activity as? MainActivity ?: return@setOnClickListener
            GitHubConfigDialog.show(
                activity = mainActivity,
                preferences = mainActivity.updatePreferences,
                updateManager = mainActivity.appUpdateManager,
                coroutineScope = viewLifecycleOwner.lifecycleScope
            )
        }
    }

    private fun setupQuickSearch() {
        binding.btnQuickSearch.setOnClickListener {
            (activity as? MainActivity)?.navigateToSearch()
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
            Toast.makeText(
                requireContext(),
                getString(R.string.watch_coming_soon),
                Toast.LENGTH_SHORT
            ).show()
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
            popularAdapter.updateData(list)
        }

        viewModel.trendingMovies.observe(viewLifecycleOwner) { list ->
            trendingAdapter.updateData(list)
        }

        viewModel.latestMovies.observe(viewLifecycleOwner) { list ->
            latestAdapter.updateData(list)
        }

        viewModel.genreActionMovies.observe(viewLifecycleOwner) { list ->
            actionAdapter.updateData(list)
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
