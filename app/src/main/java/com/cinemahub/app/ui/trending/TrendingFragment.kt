package com.cinemahub.app.ui.trending

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.GridLayoutManager
import com.cinemahub.app.R
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.FragmentTrendingBinding
import com.cinemahub.app.ui.adapter.MovieSearchAdapter
import com.cinemahub.app.ui.detail.MovieDetailActivity
import com.cinemahub.app.ui.search.SearchActivity
import com.cinemahub.app.ui.settings.SettingsActivity
import com.cinemahub.app.ui.viewmodel.HomeViewModel

class TrendingFragment : Fragment() {

    private var _binding: FragmentTrendingBinding? = null
    private val binding get() = _binding!!

    private val viewModel: HomeViewModel by viewModels()
    private lateinit var trendingAdapter: MovieSearchAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentTrendingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupTopBar()
        setupRecyclerView()
        setupListeners()
        observeViewModel()
    }

    private fun setupTopBar() {
        binding.btnTrendingSearch.setOnClickListener {
            startActivity(Intent(requireContext(), SearchActivity::class.java))
        }

        binding.btnTrendingSettings.setOnClickListener {
            startActivity(Intent(requireContext(), SettingsActivity::class.java))
        }
    }

    private fun setupRecyclerView() {
        trendingAdapter = MovieSearchAdapter(emptyList()) { movie ->
            openDetail(movie)
        }
        val spanCount = resources.getInteger(R.integer.trending_span_count)
        binding.rvTrendingList.layoutManager = GridLayoutManager(requireContext(), spanCount)
        binding.rvTrendingList.setHasFixedSize(true)
        binding.rvTrendingList.adapter = trendingAdapter
        CinemaAnimations.animatePageReveal(binding.rvTrendingList, 240L)
    }

    private fun setupListeners() {
        binding.btnRetryTrending.setOnClickListener {
            viewModel.loadHomeData()
        }
    }

    private fun observeViewModel() {
        viewModel.isLoading.observe(viewLifecycleOwner) { isLoading ->
            binding.pbTrendingLoading.visibility = if (isLoading) View.VISIBLE else View.GONE
        }

        viewModel.errorMessage.observe(viewLifecycleOwner) { error ->
            if (!error.isNullOrEmpty()) {
                binding.layoutTrendingError.visibility = View.VISIBLE
                binding.tvTrendingErrorDesc.text = error
            } else {
                binding.layoutTrendingError.visibility = View.GONE
            }
        }

        viewModel.trendingMovies.observe(viewLifecycleOwner) { list ->
            trendingAdapter.updateData(list)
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
