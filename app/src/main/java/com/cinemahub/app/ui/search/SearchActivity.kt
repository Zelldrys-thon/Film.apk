package com.cinemahub.app.ui.search

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import com.cinemahub.app.R
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.ActivitySearchBinding
import com.cinemahub.app.ui.adapter.MovieSearchAdapter
import com.cinemahub.app.ui.detail.MovieDetailFloatingDialog
import com.cinemahub.app.ui.viewmodel.SearchViewModel

class SearchActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySearchBinding
    private val viewModel: SearchViewModel by viewModels()
    private lateinit var searchAdapter: MovieSearchAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySearchBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupRecyclerView()
        setupSearchInput()
        setupListeners()
        observeViewModel()
        CinemaAnimations.animatePageReveal(binding.root, CinemaAnimations.DURATION_FLOATING)
    }

    private fun setupRecyclerView() {
        searchAdapter = MovieSearchAdapter(emptyList()) { movie ->
            openDetail(movie)
        }
        binding.rvSearchResults.layoutManager = LinearLayoutManager(this)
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

        // Focus search box immediately
        binding.etSearchQuery.requestFocus()
    }

    private fun setupListeners() {
        CinemaAnimations.attachPressEffect(binding.btnSearchBack, 0.92f)
        CinemaAnimations.attachPressEffect(binding.btnClearSearch, 0.92f)
        binding.btnSearchBack.setOnClickListener {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.fragment_enter, R.anim.fragment_exit)
        }

        binding.btnRetrySearch.setOnClickListener {
            viewModel.retry()
        }
    }

    private fun observeViewModel() {
        viewModel.isSearching.observe(this) { isSearching ->
            binding.pbSearchInline.visibility = if (isSearching) View.VISIBLE else View.GONE
            binding.pbSearchInlineSpinner.visibility = if (isSearching) View.VISIBLE else View.GONE
            binding.layoutSearchLoading.visibility = if (isSearching) View.VISIBLE else View.GONE
            if (isSearching) {
                binding.rvSearchResults.visibility = View.GONE
                binding.layoutEmptyState.visibility = View.GONE
                binding.layoutSearchError.visibility = View.GONE
            }
        }

        viewModel.errorMessage.observe(this) { error ->
            if (!error.isNullOrEmpty()) {
                binding.layoutSearchError.visibility = View.VISIBLE
                binding.tvSearchErrorDesc.text = error
                binding.rvSearchResults.visibility = View.GONE
                binding.layoutEmptyState.visibility = View.GONE
            } else {
                binding.layoutSearchError.visibility = View.GONE
            }
        }

        viewModel.searchResults.observe(this) { results ->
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
                        binding.tvResultCount.text = "Rekomendasi Bioskop (${results.size} tayangan)"
                    } else {
                        binding.tvResultCount.text = "Ditemukan ${results.size} hasil"
                    }
                }
            }
        }
    }

    private fun openDetail(movie: Movie) {
        MovieDetailFloatingDialog.show(supportFragmentManager, movie)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.etSearchQuery.windowToken, 0)
    }
}
