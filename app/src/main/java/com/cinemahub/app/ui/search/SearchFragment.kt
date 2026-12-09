package com.cinemahub.app.ui.search

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.LinearLayoutManager
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.FragmentSearchBinding
import com.cinemahub.app.ui.adapter.MovieSearchAdapter
import com.cinemahub.app.ui.detail.MovieDetailActivity
import com.cinemahub.app.ui.viewmodel.SearchViewModel

class SearchFragment : Fragment() {

    private var _binding: FragmentSearchBinding? = null
    private val binding get() = _binding!!

    private val viewModel: SearchViewModel by viewModels()
    private lateinit var searchAdapter: MovieSearchAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSearchBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupRecyclerView()
        setupSearchInput()
        setupListeners()
        observeViewModel()
    }

    private fun setupRecyclerView() {
        searchAdapter = MovieSearchAdapter(emptyList()) { movie ->
            openDetail(movie)
        }
        binding.rvSearchResults.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSearchResults.adapter = searchAdapter
    }

    private fun setupSearchInput() {
        binding.etSearchQuery.doAfterTextChanged { text ->
            val query = text?.toString().orEmpty()
            binding.btnClearSearch.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
            viewModel.onQueryChanged(query)
        }

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchQuery.text?.clear()
        }

        binding.etSearchQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
    }

    private fun setupListeners() {
        binding.btnRetrySearch.setOnClickListener {
            viewModel.retry()
        }
    }

    private fun observeViewModel() {
        viewModel.isSearching.observe(viewLifecycleOwner) { isSearching ->
            binding.pbSearchInline.visibility = if (isSearching) View.VISIBLE else View.GONE
        }

        viewModel.errorMessage.observe(viewLifecycleOwner) { error ->
            if (!error.isNullOrEmpty()) {
                binding.layoutSearchError.visibility = View.VISIBLE
                binding.tvSearchErrorDesc.text = error
                binding.rvSearchResults.visibility = View.GONE
                binding.layoutEmptyState.visibility = View.GONE
            } else {
                binding.layoutSearchError.visibility = View.GONE
            }
        }

        viewModel.searchResults.observe(viewLifecycleOwner) { results ->
            if (viewModel.errorMessage.value.isNullOrEmpty()) {
                searchAdapter.updateData(results)

                val query = binding.etSearchQuery.text?.toString().orEmpty()
                if (results.isEmpty() && query.isNotEmpty()) {
                    binding.rvSearchResults.visibility = View.GONE
                    binding.layoutEmptyState.visibility = View.VISIBLE
                    binding.tvResultCount.text = "Tidak ada hasil untuk \"$query\""
                } else {
                    binding.rvSearchResults.visibility = View.VISIBLE
                    binding.layoutEmptyState.visibility = View.GONE
                    if (query.isEmpty()) {
                        binding.tvResultCount.text = "Rekomendasi Bioskop (${results.size} film)"
                    } else {
                        binding.tvResultCount.text = "Ditemukan ${results.size} film dari API"
                    }
                }
            }
        }
    }

    private fun openDetail(movie: Movie) {
        val intent = Intent(requireContext(), MovieDetailActivity::class.java).apply {
            putExtra(MovieDetailActivity.EXTRA_MOVIE_ID, movie.id)
            putExtra(MovieDetailActivity.EXTRA_DETAIL_PATH, movie.detailPath)
            putExtra(MovieDetailActivity.EXTRA_MOVIE_TITLE, movie.title)
        }
        startActivity(intent)
    }

    private fun hideKeyboard() {
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.etSearchQuery.windowToken, 0)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
